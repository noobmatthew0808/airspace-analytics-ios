package routes

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"sync"
	"testing"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
)

func TestNormalize(t *testing.T) {
	for in, want := range map[string]string{
		"SAS0123 ": "SAS123", "sas123": "SAS123", "RYR1GR": "RYR1GR", "IBE08SW": "IBE8SW",
		"ABC000": "ABC0", "SEABC": "SEABC", "": "", "A-B1": "A-B1",
	} {
		if got := Normalize(in); got != want {
			t.Errorf("Normalize(%q) = %q, want %q", in, got, want)
		}
	}
}

type fakeAPI struct {
	mu       sync.Mutex
	requests [][]query
	ua       string
	fail     bool
}

func (f *fakeAPI) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	var body struct{ Planes []query }
	json.NewDecoder(r.Body).Decode(&body)
	f.mu.Lock()
	f.requests = append(f.requests, body.Planes)
	f.ua = r.Header.Get("User-Agent")
	fail := f.fail
	f.mu.Unlock()
	if fail {
		http.Error(w, "down", http.StatusServiceUnavailable)
		return
	}
	var out []map[string]any
	for _, p := range body.Planes {
		switch p.Callsign {
		case "SAS123":
			out = append(out, map[string]any{"callsign": p.Callsign, "plausible": true, "_airports": []map[string]any{
				{"icao": "ESSA", "iata": "ARN", "location": "Stockholm", "countryiso2": "SE"},
				{"icao": "EKCH", "iata": "CPH", "location": "Copenhagen", "countryiso2": "DK"},
			}})
		case "NOROUTE1":
			out = append(out, map[string]any{"callsign": p.Callsign, "airport_codes": "unknown", "_airports": []any{}})
		}
		// anything else is left out of the answer
	}
	json.NewEncoder(w).Encode(out)
}

func (f *fakeAPI) count() int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return len(f.requests)
}

func waitIdle(t *testing.T, c *Client) {
	t.Helper()
	for i := 0; i < 200; i++ {
		c.mu.Lock()
		busy := c.inFlight
		c.mu.Unlock()
		if !busy {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatal("lookup did not finish")
}

func plane(hex, flight string) aircraft.Aircraft {
	lat, lon := 58.4, 15.6
	return aircraft.Aircraft{Hex: hex, Flight: flight, Lat: &lat, Lon: &lon}
}

func TestAnnotate(t *testing.T) {
	api := &fakeAPI{}
	srv := httptest.NewServer(api)
	defer srv.Close()
	c := New(srv.URL, "sky-alert/test")
	ctx := context.Background()
	now := time.Now()

	as := []aircraft.Aircraft{plane("a1", "SAS0123 "), plane("a2", "NOROUTE1"), plane("a3", "XYZ9"),
		{Hex: "a4", Flight: "SEABC", Reg: "SE-ABC"}, plane("a5", "")}
	c.Annotate(ctx, now, as)
	waitIdle(t, c)
	if api.count() != 1 {
		t.Fatalf("requests = %d, want 1", api.count())
	}
	if got := len(api.requests[0]); got != 3 {
		t.Errorf("asked for %d callsigns, want 3 (no registration or empty callsigns): %+v", got, api.requests[0])
	}
	if api.ua != "sky-alert/test" {
		t.Errorf("User-Agent = %q", api.ua)
	}

	// Within the bundle wait nothing new is sent; the cached route is applied.
	as = []aircraft.Aircraft{plane("a1", "SAS123"), plane("a2", "NOROUTE1"), plane("a6", "NEW1")}
	c.Annotate(ctx, now.Add(time.Second), as)
	waitIdle(t, c)
	if api.count() != 1 {
		t.Errorf("sent a request within the bundle wait")
	}
	r := as[0].Route
	if r == nil || r.Codes() != "ESSA-EKCH" || r.Destination().Country != "DK" || !r.Plausible {
		t.Errorf("route = %+v", r)
	}
	if as[1].Route != nil {
		t.Errorf("unknown route should be nil, got %+v", as[1].Route)
	}

	// After the wait the queued one goes out; XYZ9 (left out of the answer) is retried
	// only after missingWait, NOROUTE1 not for hours.
	c.Annotate(ctx, now.Add(5*time.Second), []aircraft.Aircraft{plane("a3", "XYZ9"), plane("a2", "NOROUTE1")})
	waitIdle(t, c)
	if api.count() != 2 || len(api.requests[1]) != 1 || api.requests[1][0].Callsign != "NEW1" {
		t.Errorf("second request = %+v", api.requests[1:])
	}
	c.Annotate(ctx, now.Add(2*time.Minute), []aircraft.Aircraft{plane("a3", "XYZ9"), plane("a2", "NOROUTE1")})
	waitIdle(t, c)
	if api.count() != 3 || len(api.requests[2]) != 1 || api.requests[2][0].Callsign != "XYZ9" {
		t.Errorf("retry request = %+v", api.requests[2:])
	}
}

func TestAnnotateError(t *testing.T) {
	api := &fakeAPI{fail: true}
	srv := httptest.NewServer(api)
	defer srv.Close()
	c := New(srv.URL, "x")
	ctx := context.Background()
	now := time.Now()

	c.Annotate(ctx, now, []aircraft.Aircraft{plane("a1", "SAS123")})
	waitIdle(t, c)
	c.Annotate(ctx, now.Add(5*time.Second), []aircraft.Aircraft{plane("a1", "SAS123")})
	waitIdle(t, c)
	if api.count() != 1 {
		t.Errorf("retried within the error wait: %d requests", api.count())
	}
	api.mu.Lock()
	api.fail = false
	api.mu.Unlock()
	// time.Now() moved on in lookup, so give the backoff room.
	c.Annotate(ctx, time.Now().Add(20*time.Second), []aircraft.Aircraft{plane("a1", "SAS123")})
	waitIdle(t, c)
	as := []aircraft.Aircraft{plane("a1", "SAS123")}
	c.Annotate(ctx, time.Now().Add(21*time.Second), as)
	if as[0].Route == nil {
		t.Error("no route after recovery")
	}
	if s := c.Stats(); s.Errors != 1 || s.Known != 1 {
		t.Errorf("stats = %+v", s)
	}
}
