// Package api serves the sync-key API for sky-app and a small status page.
package api

import (
	"context"
	_ "embed"
	"encoding/json"
	"errors"
	"fmt"
	"html/template"
	"log/slog"
	"mime"
	"net/http"
	"strings"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/monitor"
	"github.com/ap-andersson/sky-app/server/internal/rules"
	"github.com/ap-andersson/sky-app/server/internal/store"
)

// Server serves /api/v1/ (public, for the app) and the status page (LAN only).
type Server struct {
	Store   *store.Store
	Monitor *monitor.Monitor
	Version string
	// AdminViaProxy lets the status page answer requests that came through a reverse
	// proxy. Off by default: only /api/v1/ is meant to be public, and the status page has
	// no login.
	AdminViaProxy bool
	// Limits for the sync-key API; zero values get defaults.
	Limits KeyLimits

	keyAPI *keyAPI
}

// Handler returns the routes: the public sync-key API under /api/v1/, and the status
// page and its JSON (LAN only) for everything else.
func (s *Server) Handler() http.Handler {
	top := http.NewServeMux()
	top.Handle("/api/v1/", s.v1())
	top.Handle("/", s.lanOnly(s.admin()))
	return top
}

// lanOnly refuses requests that came through a reverse proxy (they carry
// X-Forwarded-For), unless AdminViaProxy is set. A second line of defence behind the
// proxy's own path rule.
func (s *Server) lanOnly(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !s.AdminViaProxy && (r.Header.Get("X-Forwarded-For") != "" || r.Header.Get("X-Forwarded-Host") != "" || r.Header.Get("Forwarded") != "") {
			http.NotFound(w, r)
			return
		}
		next.ServeHTTP(w, r)
	})
}

func (s *Server) admin() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /{$}", s.statusPage)
	mux.HandleFunc("GET /api/status", s.status)
	mux.HandleFunc("/", http.NotFound)
	return mux
}

// guard requires a JSON body type on requests that change things. A cross-site
// application/json request needs a CORS preflight, which this server never grants, so
// other web pages can't post to the API from a browser. DELETE always needs a preflight.
func guard(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet && r.Method != http.MethodHead && r.Method != http.MethodDelete {
			mt, _, _ := mime.ParseMediaType(r.Header.Get("Content-Type"))
			if mt != "application/json" {
				writeErr(w, http.StatusUnsupportedMediaType, "send Content-Type: application/json")
				return
			}
		}
		next.ServeHTTP(w, r)
	})
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]string{"error": msg})
}

func readJSON(w http.ResponseWriter, r *http.Request, v any) bool {
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20))
	dec.DisallowUnknownFields()
	if err := dec.Decode(v); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid JSON: "+err.Error())
		return false
	}
	return true
}

func (s *Server) internal(w http.ResponseWriter, err error) {
	slog.Error("api", "err", err)
	writeErr(w, http.StatusInternalServerError, "internal error")
}

func validate(rule *rules.Rule) error {
	rule.Name = strings.TrimSpace(rule.Name)
	if rule.Name == "" {
		return errors.New("name is required")
	}
	if _, err := rules.Compile(*rule); err != nil {
		return err
	}
	if rule.Notify.Priority != 0 {
		rule.Notify.Priority = rules.NormalizePriority(rule.Notify.Priority)
	}
	return nil
}

// statusInfo is everything the status page shows.
type statusInfo struct {
	monitor.Status
	Version string         `json:"version"`
	Keys    store.KeyStats `json:"keys"`
	Recent  []store.Alert  `json:"recent,omitempty"`
	Now     time.Time      `json:"-"`
	Err     string         `json:"error,omitempty"`
}

func (s *Server) info(ctx context.Context, recent int) statusInfo {
	in := statusInfo{Status: s.Monitor.Status(), Version: s.Version, Now: time.Now()}
	var err error
	if in.Keys, err = s.Store.KeyStats(ctx); err != nil {
		in.Err = err.Error()
	}
	if recent > 0 {
		if in.Recent, err = s.Store.RecentAlerts(ctx, recent); err != nil {
			in.Err = err.Error()
		}
	}
	return in
}

func (s *Server) status(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, s.info(r.Context(), 0))
}

//go:embed status.html
var statusHTML string

var statusTmpl = template.Must(template.New("status").Funcs(template.FuncMap{
	// ago is a short "3 s ago" / "5 min ago" / "2 h ago" / "4 d ago".
	"ago": func(now time.Time, t any) string {
		var at time.Time
		switch v := t.(type) {
		case time.Time:
			at = v
		case *time.Time:
			if v == nil {
				return "never"
			}
			at = *v
		}
		if at.IsZero() {
			return "never"
		}
		d := now.Sub(at)
		switch {
		case d < time.Minute:
			return fmt.Sprintf("%d s ago", int(d.Seconds()))
		case d < time.Hour:
			return fmt.Sprintf("%d min ago", int(d.Minutes()))
		case d < 48*time.Hour:
			return fmt.Sprintf("%d h ago", int(d.Hours()))
		}
		return fmt.Sprintf("%d d ago", int(d.Hours()/24))
	},
	"clock": func(t time.Time) string { return t.Local().Format("Jan 2 15:04:05") },
}).Parse(statusHTML))

func (s *Server) statusPage(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	if err := statusTmpl.Execute(w, s.info(r.Context(), 25)); err != nil {
		slog.Error("status page", "err", err)
	}
}
