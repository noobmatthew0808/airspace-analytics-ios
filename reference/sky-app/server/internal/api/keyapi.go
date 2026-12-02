package api

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"log/slog"
	"net"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/notify"
	"github.com/ap-andersson/sky-app/server/internal/rules"
	"github.com/ap-andersson/sky-app/server/internal/store"
)

// The sync-key API for sky-app, the only part of sky-alert meant to be reachable from
// the internet:
//
//	GET    /api/v1/info                     VAPID public key and limits
//	GET    /api/v1/k/{key}/rules            the key's rules, with alert counts
//	POST   /api/v1/k/{key}/rules            create a rule (the server picks the id)
//	PUT    /api/v1/k/{key}/rules/{id}       replace a rule
//	DELETE /api/v1/k/{key}/rules/{id}
//	GET    /api/v1/k/{key}/alerts           alert history, newest first (?before=id&limit=n)
//	GET    /api/v1/k/{key}/devices          devices getting the key's notifications
//	PUT    /api/v1/k/{key}/devices          register or update a device (by push endpoint)
//	DELETE /api/v1/k/{key}/devices/{id}
//	POST   /api/v1/k/{key}/test             push a test notification to every device
//
// Anyone may create a key (by writing to it), so there are limits: rules and devices per
// key, new keys per IP and hour, and requests per IP and minute.

// KeyLimits bounds what one key or client can do.
type KeyLimits struct {
	RulesPerKey      int
	DevicesPerKey    int
	NewKeysPerIPHour int
	RequestsPerMin   int
}

func (l KeyLimits) withDefaults() KeyLimits {
	if l.RulesPerKey <= 0 {
		l.RulesPerKey = 100
	}
	if l.DevicesPerKey <= 0 {
		l.DevicesPerKey = 10
	}
	if l.NewKeysPerIPHour <= 0 {
		l.NewKeysPerIPHour = 10
	}
	if l.RequestsPerMin <= 0 {
		l.RequestsPerMin = 120
	}
	return l
}

// A key is random: at least 128 bits written as base64url, hex or a UUID.
var keyRe = regexp.MustCompile(`^[A-Za-z0-9_-]{22,128}$`)

type keyAPI struct {
	s      *Server
	limits KeyLimits

	mu   sync.Mutex
	hits map[string][]time.Time // requests per client IP in the last minute
}

func (s *Server) v1() http.Handler {
	k := &keyAPI{s: s, limits: s.Limits.withDefaults(), hits: map[string][]time.Time{}}
	s.keyAPI = k
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/v1/info", k.info)
	mux.HandleFunc("GET /api/v1/k/{key}/rules", k.withKey(k.listRules))
	mux.HandleFunc("POST /api/v1/k/{key}/rules", k.withKey(k.createRule))
	mux.HandleFunc("PUT /api/v1/k/{key}/rules/{id}", k.withKey(k.updateRule))
	mux.HandleFunc("DELETE /api/v1/k/{key}/rules/{id}", k.withKey(k.deleteRule))
	mux.HandleFunc("GET /api/v1/k/{key}/alerts", k.withKey(k.alerts))
	mux.HandleFunc("GET /api/v1/k/{key}/devices", k.withKey(k.devices))
	mux.HandleFunc("PUT /api/v1/k/{key}/devices", k.withKey(k.putDevice))
	mux.HandleFunc("DELETE /api/v1/k/{key}/devices/{id}", k.withKey(k.deleteDevice))
	mux.HandleFunc("POST /api/v1/k/{key}/test", k.withKey(k.test))
	mux.HandleFunc("/api/v1/", func(w http.ResponseWriter, r *http.Request) {
		writeErr(w, http.StatusNotFound, "no such endpoint")
	})
	return k.rateLimit(guard(mux))
}

// clientIP is the caller's address: the last X-Forwarded-For entry (added by our own
// proxy, so it can't be forged by the client), else the connection's address.
func clientIP(r *http.Request) string {
	if xff := r.Header.Get("X-Forwarded-For"); xff != "" {
		parts := strings.Split(xff, ",")
		return strings.TrimSpace(parts[len(parts)-1])
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func (k *keyAPI) rateLimit(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		ip := clientIP(r)
		now := time.Now()
		k.mu.Lock()
		hs := k.hits[ip]
		cut := 0
		for cut < len(hs) && now.Sub(hs[cut]) >= time.Minute {
			cut++
		}
		hs = hs[cut:]
		over := len(hs) >= k.limits.RequestsPerMin
		if !over {
			hs = append(hs, now)
		}
		k.hits[ip] = hs
		if len(k.hits) > 10000 { // forget idle clients now and then
			for ip, h := range k.hits {
				if len(h) == 0 || now.Sub(h[len(h)-1]) >= time.Minute {
					delete(k.hits, ip)
				}
			}
		}
		k.mu.Unlock()
		if over {
			w.Header().Set("Retry-After", "60")
			writeErr(w, http.StatusTooManyRequests, "too many requests")
			return
		}
		next.ServeHTTP(w, r)
	})
}

type keyHandler func(w http.ResponseWriter, r *http.Request, owner string)

func (k *keyAPI) withKey(h keyHandler) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		key := r.PathValue("key")
		if !keyRe.MatchString(key) {
			writeErr(w, http.StatusBadRequest, "a sync key is 22 to 128 characters of A-Z, a-z, 0-9, - and _")
			return
		}
		h(w, r, store.Owner(key))
	}
}

// use marks the key as used, creating it on the first write (with the per-IP limit).
// Reads of an unknown key don't create it.
func (k *keyAPI) use(w http.ResponseWriter, r *http.Request, owner string) bool {
	ctx := r.Context()
	exists, err := k.s.Store.KeyExists(ctx, owner)
	if err != nil {
		k.s.internal(w, err)
		return false
	}
	ip := clientIP(r)
	if !exists {
		n, err := k.s.Store.KeysCreatedSince(ctx, ip, time.Now().Add(-time.Hour))
		if err != nil {
			k.s.internal(w, err)
			return false
		}
		if n >= k.limits.NewKeysPerIPHour {
			writeErr(w, http.StatusTooManyRequests, "too many new sync keys from this address, try again later")
			return false
		}
	}
	created, err := k.s.Store.UseKey(ctx, owner, ip)
	if err != nil {
		k.s.internal(w, err)
		return false
	}
	if created {
		slog.Info("new sync key", "owner", owner[:12])
	}
	return true
}

func (k *keyAPI) info(w http.ResponseWriter, r *http.Request) {
	out := map[string]any{
		"version": 1,
		"limits": map[string]int{
			"rules_per_key": k.limits.RulesPerKey, "devices_per_key": k.limits.DevicesPerKey,
		},
		"push": k.s.Monitor.Pusher() != nil,
	}
	if p := k.s.Monitor.Pusher(); p != nil {
		out["vapid_public_key"] = p.VAPIDPublic
	}
	writeJSON(w, http.StatusOK, out)
}

type keyRule struct {
	rules.Rule
	Stats store.RuleStats `json:"stats"`
}

func (k *keyAPI) listRules(w http.ResponseWriter, r *http.Request, owner string) {
	rs, err := k.s.Store.KeyRules(r.Context(), owner)
	if err != nil {
		k.s.internal(w, err)
		return
	}
	stats, err := k.s.Store.OwnedStats(r.Context(), owner)
	if err != nil {
		k.s.internal(w, err)
		return
	}
	out := make([]keyRule, len(rs))
	for i, x := range rs {
		out[i] = keyRule{x.Rule, stats[x.ID]}
	}
	writeJSON(w, http.StatusOK, out)
}

// validateKeyRule checks a rule from the app.
func validateKeyRule(rule *rules.Rule) error {
	if len(rule.Name) > 100 {
		return errors.New("name is too long")
	}
	return validate(rule)
}

func (k *keyAPI) saveRule(w http.ResponseWriter, r *http.Request, rule rules.Rule, code int) {
	if err := validateKeyRule(&rule); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	err := k.s.Store.SaveRule(r.Context(), rule)
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "no such rule")
		return
	}
	if err != nil {
		k.s.internal(w, err)
		return
	}
	if err := k.s.Monitor.LoadRules(r.Context()); err != nil {
		k.s.internal(w, err)
		return
	}
	// The whole rule, so a surprising alert can be traced back to what was saved and when.
	match, _ := json.Marshal(rule.Match)
	region, _ := json.Marshal(rule.Region)
	slog.Info("key rule saved", "rule", rule.ID, "name", rule.Name, "enabled", rule.IsEnabled(),
		"new", code == http.StatusCreated, "match", string(match), "region", string(region))
	writeJSON(w, code, rule)
}

func randomID() string {
	b := make([]byte, 12)
	rand.Read(b)
	return "k-" + hex.EncodeToString(b)
}

func (k *keyAPI) createRule(w http.ResponseWriter, r *http.Request, owner string) {
	var rule rules.Rule
	if !readJSON(w, r, &rule) || !k.use(w, r, owner) {
		return
	}
	n, err := k.s.Store.CountKeyRules(r.Context(), owner)
	if err != nil {
		k.s.internal(w, err)
		return
	}
	if n >= k.limits.RulesPerKey {
		writeErr(w, http.StatusConflict, "this sync key has as many rules as it may have ("+strconv.Itoa(k.limits.RulesPerKey)+")")
		return
	}
	rule.ID, rule.Owner = randomID(), owner
	k.saveRule(w, r, rule, http.StatusCreated)
}

func (k *keyAPI) updateRule(w http.ResponseWriter, r *http.Request, owner string) {
	var rule rules.Rule
	if !readJSON(w, r, &rule) || !k.use(w, r, owner) {
		return
	}
	rule.ID, rule.Owner = r.PathValue("id"), owner
	// SaveRule would create a missing id; only existing rules of this key may be replaced.
	rs, err := k.s.Store.KeyRules(r.Context(), owner)
	if err != nil {
		k.s.internal(w, err)
		return
	}
	found := false
	for _, x := range rs {
		found = found || x.ID == rule.ID
	}
	if !found {
		writeErr(w, http.StatusNotFound, "no such rule")
		return
	}
	k.saveRule(w, r, rule, http.StatusOK)
}

func (k *keyAPI) deleteRule(w http.ResponseWriter, r *http.Request, owner string) {
	if !k.use(w, r, owner) {
		return
	}
	err := k.s.Store.DeleteOwnedRule(r.Context(), owner, r.PathValue("id"))
	if err == nil {
		slog.Info("key rule deleted", "rule", r.PathValue("id"))
	}
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "no such rule")
		return
	}
	if err != nil {
		k.s.internal(w, err)
		return
	}
	if err := k.s.Monitor.LoadRules(r.Context()); err != nil {
		k.s.internal(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (k *keyAPI) alerts(w http.ResponseWriter, r *http.Request, owner string) {
	before, _ := strconv.ParseInt(r.URL.Query().Get("before"), 10, 64)
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	if limit <= 0 || limit > 200 {
		limit = 50
	}
	as, err := k.s.Store.OwnedAlerts(r.Context(), owner, r.URL.Query().Get("rule"), before, limit)
	if err != nil {
		k.s.internal(w, err)
		return
	}
	writeJSON(w, http.StatusOK, as)
}

func (k *keyAPI) devices(w http.ResponseWriter, r *http.Request, owner string) {
	ds, err := k.s.Store.Devices(r.Context(), owner)
	if err != nil {
		k.s.internal(w, err)
		return
	}
	writeJSON(w, http.StatusOK, ds)
}

type deviceIn struct {
	Name     string `json:"name"`
	Endpoint string `json:"endpoint"`
	P256dh   string `json:"p256dh"`
	Auth     string `json:"auth"`
}

func (k *keyAPI) putDevice(w http.ResponseWriter, r *http.Request, owner string) {
	var in deviceIn
	if !readJSON(w, r, &in) {
		return
	}
	in.Name = strings.TrimSpace(in.Name)
	switch {
	case !strings.HasPrefix(in.Endpoint, "https://") || len(in.Endpoint) > 1000:
		writeErr(w, http.StatusBadRequest, "endpoint must be an https URL")
		return
	case in.P256dh == "" || in.Auth == "" || len(in.P256dh) > 200 || len(in.Auth) > 100:
		writeErr(w, http.StatusBadRequest, "p256dh and auth (the device's Web Push keys) are required")
		return
	case len(in.Name) > 60:
		writeErr(w, http.StatusBadRequest, "name is too long")
		return
	}
	if !k.use(w, r, owner) {
		return
	}
	d, err := k.s.Store.PutDevice(r.Context(), store.Device{Owner: owner, Name: in.Name, Endpoint: in.Endpoint,
		P256dh: in.P256dh, Auth: in.Auth}, k.limits.DevicesPerKey)
	if errors.Is(err, store.ErrLimit) {
		writeErr(w, http.StatusConflict, "this sync key has as many devices as it may have ("+strconv.Itoa(k.limits.DevicesPerKey)+")")
		return
	}
	if err != nil {
		k.s.internal(w, err)
		return
	}
	writeJSON(w, http.StatusOK, d)
}

func (k *keyAPI) deleteDevice(w http.ResponseWriter, r *http.Request, owner string) {
	err := k.s.Store.DeleteDevice(r.Context(), owner, r.PathValue("id"))
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "no such device")
		return
	}
	if err != nil {
		k.s.internal(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (k *keyAPI) test(w http.ResponseWriter, r *http.Request, owner string) {
	p := k.s.Monitor.Pusher()
	if p == nil {
		writeErr(w, http.StatusServiceUnavailable, "push is not configured on this server")
		return
	}
	if !k.use(w, r, owner) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	err := p.SendPayload(ctx, owner, notify.Payload{V: 1, Kind: "test", ID: "sa-test", Title: "sky-alert test",
		Body: "If you can read this, alerts reach this device.", Priority: 3, At: time.Now().Unix()})
	n, _ := k.s.Store.Devices(r.Context(), owner)
	slog.Info("test notification", "owner", owner[:12], "devices", len(n), "err", err)
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
