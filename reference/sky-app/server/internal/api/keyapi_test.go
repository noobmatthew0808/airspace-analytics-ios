package api

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/monitor"
	"github.com/ap-andersson/sky-app/server/internal/store"
)

const (
	keyA = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
	keyB = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
)

func newKeyServer(t *testing.T, limits KeyLimits) (http.Handler, *store.Store) {
	t.Helper()
	st, err := store.Open(filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	mon := monitor.New(monitor.Config{Poll: time.Second, MaxSeen: time.Minute}, st)
	return (&Server{Store: st, Monitor: mon, Limits: limits}).Handler(), st
}

type call struct {
	method, path, body string
	proxied            bool
	ip                 string
}

func kdo(t *testing.T, h http.Handler, c call) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(c.method, c.path, strings.NewReader(c.body))
	if c.body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	if c.proxied {
		req.Header.Set("X-Forwarded-For", "203.0.113.9, "+orDefault(c.ip, "198.51.100.7"))
	} else if c.ip != "" {
		req.RemoteAddr = c.ip + ":1234"
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func orDefault(s, d string) string {
	if s == "" {
		return d
	}
	return s
}

const ruleJSON = `{"name":"Military","match":{"op":"all","items":[{"field":"military","cmp":"is"}]},"notify":{"priority":4}}`

func TestKeyRulesAreIsolated(t *testing.T) {
	h, _ := newKeyServer(t, KeyLimits{})
	rec := kdo(t, h, call{"POST", "/api/v1/k/" + keyA + "/rules", ruleJSON, true, ""})
	if rec.Code != 201 {
		t.Fatalf("create: %d %s", rec.Code, rec.Body)
	}
	var created struct{ ID string }
	json.Unmarshal(rec.Body.Bytes(), &created)
	if !strings.HasPrefix(created.ID, "k-") || strings.Contains(rec.Body.String(), "owner") {
		t.Errorf("created %s", rec.Body)
	}

	if got := kdo(t, h, call{"GET", "/api/v1/k/" + keyA + "/rules", "", true, ""}).Body.String(); !strings.Contains(got, created.ID) {
		t.Errorf("own list misses the rule: %s", got)
	}
	if got := kdo(t, h, call{"GET", "/api/v1/k/" + keyB + "/rules", "", true, ""}).Body.String(); strings.TrimSpace(got) != "[]" {
		t.Errorf("other key sees: %s", got)
	}
	// Another key can neither replace nor delete it, nor create a rule with its id.
	if c := kdo(t, h, call{"PUT", "/api/v1/k/" + keyB + "/rules/" + created.ID, ruleJSON, true, ""}).Code; c != 404 {
		t.Errorf("foreign update: %d", c)
	}
	if c := kdo(t, h, call{"DELETE", "/api/v1/k/" + keyB + "/rules/" + created.ID, "", true, ""}).Code; c != 404 {
		t.Errorf("foreign delete: %d", c)
	}
	if c := kdo(t, h, call{"PUT", "/api/v1/k/" + keyA + "/rules/" + created.ID, strings.Replace(ruleJSON, "Military", "Mil", 1), true, ""}).Code; c != 200 {
		t.Errorf("own update: %d", c)
	}
	if c := kdo(t, h, call{"DELETE", "/api/v1/k/" + keyA + "/rules/" + created.ID, "", true, ""}).Code; c != 204 {
		t.Errorf("own delete: %d", c)
	}
}

func TestAdminIsNotServedThroughTheProxy(t *testing.T) {
	h, _ := newKeyServer(t, KeyLimits{})
	for _, p := range []string{"/api/status", "/"} {
		if c := kdo(t, h, call{"GET", p, "", true, ""}).Code; c != 404 {
			t.Errorf("proxied %s: %d, want 404", p, c)
		}
		if c := kdo(t, h, call{"GET", p, "", false, ""}).Code; c != 200 {
			t.Errorf("LAN %s: %d", p, c)
		}
	}
	if c := kdo(t, h, call{"GET", "/api/v1/info", "", true, ""}).Code; c != 200 {
		t.Errorf("proxied /api/v1/info: %d", c)
	}
}

func TestKeyValidationAndRules(t *testing.T) {
	h, _ := newKeyServer(t, KeyLimits{})
	if c := kdo(t, h, call{"GET", "/api/v1/k/short/rules", "", true, ""}).Code; c != 400 {
		t.Errorf("short key: %d", c)
	}
	bad := `{"name":"x","match":{"op":"all","items":[{"field":"nope","cmp":"is"}]},"notify":{}}`
	if rec := kdo(t, h, call{"POST", "/api/v1/k/" + keyA + "/rules", bad, true, ""}); rec.Code != 400 {
		t.Errorf("unknown field in a key rule: %d %s", rec.Code, rec.Body)
	}
}

func TestKeyLimits(t *testing.T) {
	h, _ := newKeyServer(t, KeyLimits{RulesPerKey: 2, DevicesPerKey: 1, NewKeysPerIPHour: 2, RequestsPerMin: 1000})
	for i, want := range []int{201, 201, 409} {
		if c := kdo(t, h, call{"POST", "/api/v1/k/" + keyA + "/rules", ruleJSON, true, ""}).Code; c != want {
			t.Errorf("rule %d: %d, want %d", i, c, want)
		}
	}
	dev := func(endpoint string) string {
		return `{"name":"Pixel","endpoint":"` + endpoint + `","p256dh":"BNcR","auth":"tBHI"}`
	}
	if c := kdo(t, h, call{"PUT", "/api/v1/k/" + keyA + "/devices", dev("https://ntfy.example/upA"), true, ""}).Code; c != 200 {
		t.Errorf("device: %d", c)
	}
	// The same endpoint again updates the device instead of adding one.
	if c := kdo(t, h, call{"PUT", "/api/v1/k/" + keyA + "/devices", dev("https://ntfy.example/upA"), true, ""}).Code; c != 200 {
		t.Errorf("same device again: %d", c)
	}
	if c := kdo(t, h, call{"PUT", "/api/v1/k/" + keyA + "/devices", dev("https://ntfy.example/upB"), true, ""}).Code; c != 409 {
		t.Errorf("second device: %d", c)
	}
	if c := kdo(t, h, call{"PUT", "/api/v1/k/" + keyA + "/devices", dev("http://ntfy.example/upC"), true, ""}).Code; c != 400 {
		t.Errorf("http endpoint: %d", c)
	}
	// keyA was the first new key from this address; one more is allowed, then no more.
	if c := kdo(t, h, call{"POST", "/api/v1/k/" + keyB + "/rules", ruleJSON, true, ""}).Code; c != 201 {
		t.Errorf("second key: %d", c)
	}
	if c := kdo(t, h, call{"POST", "/api/v1/k/CCCCCCCCCCCCCCCCCCCCCCCCCCCC/rules", ruleJSON, true, ""}).Code; c != 429 {
		t.Errorf("third key from the same IP: %d", c)
	}
	if c := kdo(t, h, call{"POST", "/api/v1/k/CCCCCCCCCCCCCCCCCCCCCCCCCCCC/rules", ruleJSON, true, "192.0.2.50"}).Code; c != 201 {
		t.Errorf("third key from another IP: %d", c)
	}
	// Reading an unknown key doesn't create it.
	if c := kdo(t, h, call{"GET", "/api/v1/k/DDDDDDDDDDDDDDDDDDDDDDDDDDDD/rules", "", true, "192.0.2.50"}).Code; c != 200 {
		t.Errorf("read unknown key: %d", c)
	}
}

func TestRequestRateLimit(t *testing.T) {
	h, _ := newKeyServer(t, KeyLimits{RequestsPerMin: 3})
	for i, want := range []int{200, 200, 200, 429} {
		if c := kdo(t, h, call{"GET", "/api/v1/info", "", true, ""}).Code; c != want {
			t.Errorf("request %d: %d, want %d", i, c, want)
		}
	}
}

func TestKeyRuleWithRegion(t *testing.T) {
	h, _ := newKeyServer(t, KeyLimits{})
	// As sky-app sends it: a polygon drawn in its area editor.
	body := `{"name":"Over Linköping","match":{"op":"all","items":[{"field":"military","cmp":"is"}]},"notify":{"priority":4},` +
		`"region":{"type":"polygon","points":[[58.5,15.4],[58.5,15.8],[58.3,15.8],[58.3,15.4]]}}`
	rec := kdo(t, h, call{"POST", "/api/v1/k/" + keyA + "/rules", body, true, ""})
	if rec.Code != 201 {
		t.Fatalf("create: %d %s", rec.Code, rec.Body)
	}
	got := kdo(t, h, call{"GET", "/api/v1/k/" + keyA + "/rules", "", true, ""}).Body.String()
	if !strings.Contains(got, `"region":{"type":"polygon","points":[[58.5,15.4]`) {
		t.Errorf("region not stored: %s", got)
	}
	bad := strings.Replace(body, `[58.3,15.8],[58.3,15.4]`, ``, 1)
	bad = strings.Replace(bad, `[58.5,15.8],`, `[58.5,15.8]`, 1)
	if c := kdo(t, h, call{"POST", "/api/v1/k/" + keyA + "/rules", bad, true, ""}).Code; c != 400 {
		t.Errorf("two-point polygon: %d", c)
	}
}
