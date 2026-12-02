// Package monitor runs the poll → match → notify loop and holds the live state the
// status page shows.
package monitor

import (
	"context"
	"errors"
	"log/slog"
	"sort"
	"sync"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
	"github.com/ap-andersson/sky-app/server/internal/engine"
	"github.com/ap-andersson/sky-app/server/internal/notify"
	"github.com/ap-andersson/sky-app/server/internal/routes"
	"github.com/ap-andersson/sky-app/server/internal/rules"
	"github.com/ap-andersson/sky-app/server/internal/source"
	"github.com/ap-andersson/sky-app/server/internal/store"
)

// Config is what the monitor needs from the environment.
type Config struct {
	SourceURL    string
	Poll         time.Duration
	MaxSeen      time.Duration
	Home         *rules.LatLon
	MaxPerMinute int // notifications per key and minute before the rest are summarised
	DryRun       bool
	KeepHistory  time.Duration
	Routes       *routes.Client // nil: no route lookups
	KeyIdle      time.Duration  // sync keys unused this long and without devices are deleted (0: never)
}

// Monitor owns the loop. Its exported methods are safe to call from HTTP handlers.
type Monitor struct {
	cfg   Config
	src   *source.Source
	store *store.Store

	mu       sync.RWMutex
	rules    []*rules.Compiled
	snap     *aircraft.Snapshot
	lastOK   time.Time
	lastErr  string
	started  time.Time
	pending  int
	sendErr  string
	lastSent time.Time

	eng       *engine.Engine
	throttles map[string]*notify.Throttle // per sync key
	push      *notify.Pusher              // nil: rules are matched but nothing is sent
	outbox    chan notify.Message
	live      map[string]*liveNote // by sequence id; only touched by the poll loop
	live_     int                  // len(live), for Status (under mu)
}

// New creates a monitor. Call LoadRules before Run.
func New(cfg Config, st *store.Store) *Monitor {
	return &Monitor{
		cfg:       cfg,
		src:       source.New(cfg.SourceURL),
		store:     st,
		eng:       engine.New(cfg.Home, cfg.MaxSeen),
		throttles: map[string]*notify.Throttle{},
		outbox:    make(chan notify.Message, 200),
		live:      map[string]*liveNote{},
		started:   time.Now(),
	}
}

// SetPusher enables sending: without it, rules are matched but nothing is sent.
func (m *Monitor) SetPusher(p *notify.Pusher) { m.push = p }

// Pusher is the sync-key sender, or nil.
func (m *Monitor) Pusher() *notify.Pusher { return m.push }

// throttleFor is the rate limit of one sync key.
func (m *Monitor) throttleFor(owner string) *notify.Throttle {
	t := m.throttles[owner]
	if t == nil {
		t = &notify.Throttle{Max: m.cfg.MaxPerMinute, Window: time.Minute, Owner: owner}
		m.throttles[owner] = t
	}
	return t
}

// LoadRules (re)reads the rules from the store. A stored rule that no longer compiles
// (it was validated when saved, so only after an upgrade) is skipped and logged.
func (m *Monitor) LoadRules(ctx context.Context) error {
	stored, err := m.store.AllRules(ctx)
	if err != nil {
		return err
	}
	var rs []*rules.Compiled
	for _, s := range stored {
		c, err := rules.Compile(s.Rule)
		if err != nil {
			slog.Error("skipping invalid rule", "rule", s.ID, "err", err)
			continue
		}
		if s.IsEnabled() {
			rs = append(rs, c)
		}
	}
	m.mu.Lock()
	m.rules = rs
	m.mu.Unlock()
	slog.Info("rules loaded", "enabled", len(rs), "total", len(stored))
	return nil
}

func (m *Monitor) currentRules() []*rules.Compiled {
	m.mu.RLock()
	defer m.mu.RUnlock()
	return m.rules
}

// Run polls until ctx is cancelled.
func (m *Monitor) Run(ctx context.Context) {
	done := make(chan struct{})
	go m.sender(done)

	ticker := time.NewTicker(m.cfg.Poll)
	defer ticker.Stop()
	prune := time.NewTicker(time.Hour)
	defer prune.Stop()
	m.pruneHistory(ctx)
	for {
		select {
		case <-ctx.Done():
			close(m.outbox)
			<-done
			return
		case <-prune.C:
			m.pruneHistory(ctx)
		case <-ticker.C:
			m.poll(ctx)
		}
	}
}

func (m *Monitor) pruneHistory(ctx context.Context) {
	if m.cfg.KeepHistory <= 0 {
		return
	}
	if n, err := m.store.Prune(ctx, m.cfg.KeepHistory); err != nil {
		slog.Error("pruning history", "err", err)
	} else if n > 0 {
		slog.Info("pruned alert history", "rows", n)
	}
	if m.cfg.KeyIdle > 0 {
		if n, err := m.store.PruneKeys(ctx, m.cfg.KeyIdle); err != nil {
			slog.Error("pruning sync keys", "err", err)
		} else if n > 0 {
			slog.Info("pruned idle sync keys", "keys", n)
			m.LoadRules(ctx)
		}
	}
}

func (m *Monitor) poll(ctx context.Context) {
	snap, err := m.src.Fetch(ctx)
	now := time.Now()
	if err != nil {
		if ctx.Err() != nil {
			return
		}
		m.mu.Lock()
		if m.lastErr != err.Error() {
			slog.Warn("cannot read aircraft.json", "err", err)
		}
		m.lastErr = err.Error()
		m.mu.Unlock()
		return
	}
	if m.cfg.Routes != nil {
		m.cfg.Routes.Annotate(ctx, now, snap.Aircraft)
	}
	m.mu.Lock()
	if m.lastErr != "" {
		slog.Info("aircraft.json readable again")
	}
	m.snap, m.lastOK, m.lastErr = snap, now, ""
	rs := m.rules
	m.mu.Unlock()

	var msgs []notify.Message
	fired := map[string]engine.Event{}
	firedIDs := map[string]bool{}
	for _, ev := range m.eng.Evaluate(now, snap.Aircraft, rs) {
		msg := m.format(ev)
		fired[msg.SequenceID], firedIDs[msg.SequenceID] = ev, true
		a := ev.Aircraft
		slog.Info("match", "rule", ev.Rule.ID, "hex", a.Hex, "reg", a.Reg, "callsign", a.Callsign(), "type", a.TypeCode)
		id, err := m.store.AddAlert(ctx, store.Alert{At: now, RuleID: ev.Rule.ID, RuleName: ev.Rule.Name,
			Hex: a.Hex, Reg: a.Reg, Callsign: a.Callsign(), TypeCode: a.TypeCode,
			Title: msg.Title, Message: msg.Message, Delivery: "queued", Owner: ev.Rule.Owner})
		if err != nil {
			slog.Error("recording alert", "err", err)
		} else {
			msg.AlertIDs = []int64{id}
		}
		msgs = append(msgs, msg)
	}
	// Each key has its own rate limit, so one key's busy rule can't hold back another's.
	byOwner := map[string][]notify.Message{}
	for _, msg := range msgs {
		byOwner[msg.Owner] = append(byOwner[msg.Owner], msg)
	}
	var out []notify.Message
	for owner, t := range m.throttles {
		out = append(out, t.Admit(now, byOwner[owner])...)
	}
	for owner, ms := range byOwner {
		if _, ok := m.throttles[owner]; !ok {
			out = append(out, m.throttleFor(owner).Admit(now, ms)...)
		}
	}
	m.track(now, out, fired)
	// Updates of notifications already on the phone are not rate limited: they replace
	// what is there instead of adding to it.
	out = append(out, m.refreshLive(now, snap, rs, firedIDs)...)
	m.mu.Lock()
	m.pending = 0
	for _, t := range m.throttles {
		m.pending += t.Pending()
	}
	m.live_ = len(m.live)
	m.mu.Unlock()
	for _, msg := range out {
		select {
		case m.outbox <- msg:
		default:
			slog.Error("outbox full, dropping notification", "title", msg.Title)
			m.setDelivery("failed: outbox full", msg.AlertIDs)
		}
	}
}

func (m *Monitor) setDelivery(d string, ids []int64) {
	if len(ids) == 0 {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := m.store.SetDelivery(ctx, d, ids...); err != nil {
		slog.Error("recording delivery", "err", err)
	}
}

func (m *Monitor) sender(done chan<- struct{}) {
	defer close(done)
	for msg := range m.outbox {
		if m.cfg.DryRun {
			slog.Info("dry run: would notify", "title", msg.Title, "message", msg.Message)
			m.setDelivery("dry-run", msg.AlertIDs)
			continue
		}
		var err error
		for attempt := 0; attempt < 3; attempt++ {
			ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
			if m.push != nil {
				err = m.push.Send(ctx, msg)
			} else {
				err = errors.New("push is not configured")
			}
			cancel()
			if err == nil {
				break
			}
			time.Sleep(time.Duration(attempt+1) * 2 * time.Second)
		}
		m.mu.Lock()
		if err != nil {
			m.sendErr = err.Error()
		} else {
			m.sendErr, m.lastSent = "", time.Now()
		}
		m.mu.Unlock()
		switch {
		case err != nil:
			slog.Error("notification failed", "title", msg.Title, "err", err)
			m.setDelivery("failed: "+err.Error(), msg.AlertIDs)
		case msg.Update:
			slog.Debug("notification updated", "title", msg.Title, "delete", msg.Delete)
		case msg.Summary:
			slog.Info("notified (summary)", "title", msg.Title)
			m.setDelivery("summarised", msg.AlertIDs)
		default:
			slog.Info("notified", "title", msg.Title)
			m.setDelivery("sent", msg.AlertIDs)
		}
	}
}

// Status is the health shown on the status page.
type Status struct {
	SourceURL         string        `json:"source_url"`
	LastPoll          *time.Time    `json:"last_poll,omitempty"`
	SourceError       string        `json:"source_error,omitempty"`
	Aircraft          int           `json:"aircraft"`
	RulesEnabled      int           `json:"rules_enabled"`
	Push              bool          `json:"push"`
	LastSent          *time.Time    `json:"last_sent,omitempty"`
	SendError         string        `json:"send_error,omitempty"`
	Pending           int           `json:"pending"`
	DryRun            bool          `json:"dry_run"`
	MaxPerMinute      int           `json:"max_per_minute"`
	Started           time.Time     `json:"started"`
	LiveNotifications int           `json:"live_notifications"`
	RouteAPI          string        `json:"route_api,omitempty"`
	Routes            *routes.Stats `json:"routes,omitempty"`
}

// Status returns the current health.
func (m *Monitor) Status() Status {
	m.mu.RLock()
	defer m.mu.RUnlock()
	s := Status{SourceURL: m.cfg.SourceURL, SourceError: m.lastErr, RulesEnabled: len(m.rules),
		Push: m.push != nil, SendError: m.sendErr, Pending: m.pending,
		DryRun:       m.cfg.DryRun,
		MaxPerMinute: m.cfg.MaxPerMinute, Started: m.started}
	if !m.lastOK.IsZero() {
		t := m.lastOK
		s.LastPoll = &t
	}
	if !m.lastSent.IsZero() {
		t := m.lastSent
		s.LastSent = &t
	}
	if m.snap != nil {
		s.Aircraft = len(m.snap.Aircraft)
	}
	s.LiveNotifications = m.live_
	if m.cfg.Routes != nil {
		st := m.cfg.Routes.Stats()
		s.RouteAPI, s.Routes = m.cfg.Routes.URL, &st
	}
	return s
}

// AircraftView is an aircraft with the rules it matches (for -once).
type AircraftView struct {
	Hex        string          `json:"hex"`
	Reg        string          `json:"reg,omitempty"`
	Callsign   string          `json:"callsign,omitempty"`
	Type       string          `json:"type,omitempty"`
	Desc       string          `json:"desc,omitempty"`
	Alt        *float64        `json:"alt,omitempty"`
	OnGround   bool            `json:"on_ground,omitempty"`
	GS         *float64        `json:"gs,omitempty"`
	Track      *float64        `json:"track,omitempty"`
	Lat        *float64        `json:"lat,omitempty"`
	Lon        *float64        `json:"lon,omitempty"`
	Squawk     string          `json:"squawk,omitempty"`
	Emergency  string          `json:"emergency,omitempty"`
	Category   string          `json:"category,omitempty"`
	Source     string          `json:"source,omitempty"`
	Military   bool            `json:"military,omitempty"`
	DistanceKm *float64        `json:"distance_km,omitempty"`
	Bearing    *float64        `json:"bearing,omitempty"`
	Route      *aircraft.Route `json:"route,omitempty"`
	Seen       float64         `json:"seen"`
	Matches    []string        `json:"matches"`
}

func (m *Monitor) view(a *aircraft.Aircraft) (AircraftView, *rules.Ctx) {
	ctx := &rules.Ctx{A: a, Home: m.cfg.Home}
	v := AircraftView{Hex: a.Hex, Reg: a.Reg, Callsign: a.Callsign(), Type: a.TypeCode, Desc: a.Desc,
		Alt: a.AltBaro, OnGround: a.OnGround, GS: a.GS, Track: a.Track, Lat: a.Lat, Lon: a.Lon, Squawk: a.Squawk, Emergency: a.Emergency,
		Category: a.Category, Source: a.Source, Military: a.DBFlags&aircraft.FlagMilitary != 0,
		Route: a.Route, Seen: a.Seen, Matches: []string{}}
	if d, ok := ctx.DistanceKm(); ok {
		v.DistanceKm = &d
	}
	if b, ok := ctx.BearingDeg(); ok {
		v.Bearing = &b
	}
	return v, ctx
}

func (m *Monitor) fresh() []aircraft.Aircraft {
	m.mu.RLock()
	defer m.mu.RUnlock()
	if m.snap == nil {
		return nil
	}
	var out []aircraft.Aircraft
	for _, a := range m.snap.Aircraft {
		if a.Hex != "" && (m.cfg.MaxSeen <= 0 || a.Seen <= m.cfg.MaxSeen.Seconds()) {
			out = append(out, a)
		}
	}
	return out
}

func sortViews(vs []AircraftView) {
	sort.Slice(vs, func(i, j int) bool {
		if (len(vs[i].Matches) > 0) != (len(vs[j].Matches) > 0) {
			return len(vs[i].Matches) > 0
		}
		di, dj := vs[i].DistanceKm, vs[j].DistanceKm
		switch {
		case di != nil && dj != nil:
			return *di < *dj
		case di != nil || dj != nil:
			return di != nil
		}
		return vs[i].Hex < vs[j].Hex
	})
}

// Aircraft returns what is in view now, each with the ids of the rules it matches.
func (m *Monitor) Aircraft() []AircraftView {
	rs := m.currentRules()
	ac := m.fresh()
	out := make([]AircraftView, 0, len(ac))
	for i := range ac {
		v, ctx := m.view(&ac[i])
		for _, r := range rs {
			if r.Matches(ctx) {
				v.Matches = append(v.Matches, r.ID)
			}
		}
		out = append(out, v)
	}
	sortViews(out)
	return out
}

// PollOnce fetches one snapshot without matching or notifying (for -once).
func (m *Monitor) PollOnce(ctx context.Context) {
	snap, err := m.src.Fetch(ctx)
	m.mu.Lock()
	defer m.mu.Unlock()
	if err != nil {
		m.lastErr = err.Error()
		return
	}
	m.snap, m.lastOK = snap, time.Now()
}
