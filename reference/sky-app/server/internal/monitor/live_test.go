package monitor

import (
	"strings"
	"testing"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
	"github.com/ap-andersson/sky-app/server/internal/engine"
	"github.com/ap-andersson/sky-app/server/internal/notify"
	"github.com/ap-andersson/sky-app/server/internal/rules"
)

func fp(f float64) *float64 { return &f }

func rule(t *testing.T, id string, prio int) *rules.Compiled {
	t.Helper()
	c, err := rules.Compile(rules.Rule{ID: id, Name: id,
		Match:  rules.Node{Op: "all", Items: []rules.Node{{Field: "military", Cmp: "is"}}},
		Notify: rules.Notify{Priority: prio}})
	if err != nil {
		t.Fatal(err)
	}
	return c
}

// step runs one poll's worth of engine, tracking and refreshing, like Monitor.poll.
func step(m *Monitor, now time.Time, ac []aircraft.Aircraft, rs []*rules.Compiled) (fired, updates []notify.Message) {
	snap := &aircraft.Snapshot{Aircraft: ac}
	events := map[string]engine.Event{}
	ids := map[string]bool{}
	for _, ev := range m.eng.Evaluate(now, ac, rs) {
		msg := m.format(ev)
		events[msg.SequenceID], ids[msg.SequenceID] = ev, true
		fired = append(fired, msg)
	}
	m.track(now, fired, events)
	return fired, m.refreshLive(now, snap, rs, ids)
}

func TestLiveNotifications(t *testing.T) {
	m := &Monitor{cfg: Config{MaxSeen: time.Minute},
		eng: engine.New(nil, time.Minute), live: map[string]*liveNote{}}
	high, low := rule(t, "high", 5), rule(t, "low", 2)
	rs := []*rules.Compiled{high, low}
	mil := aircraft.Aircraft{Hex: "4ab123", Reg: "84-0001", DBFlags: aircraft.FlagMilitary, AltBaro: fp(3000)}
	t0 := time.Date(2026, 11, 29, 14, 0, 0, 0, time.Local)

	fired, upd := step(m, t0, []aircraft.Aircraft{mil}, rs)
	if len(fired) != 2 || len(upd) != 0 || fired[0].SequenceID == "" || fired[0].SequenceID == fired[1].SequenceID {
		t.Fatalf("first poll: fired %+v, updates %+v", fired, upd)
	}

	// Within UpdateEvery nothing is sent; after it, a refreshed message with the same id.
	if _, upd = step(m, t0.Add(time.Minute), []aircraft.Aircraft{mil}, rs); len(upd) != 0 {
		t.Errorf("update too early: %+v", upd)
	}
	mil.AltBaro = fp(5000)
	_, upd = step(m, t0.Add(UpdateEvery+time.Second), []aircraft.Aircraft{mil}, rs)
	if len(upd) != 2 || !strings.Contains(upd[0].Message, "5000 ft") || !upd[0].Update {
		t.Errorf("refresh: %+v", upd)
	}

	// Gone: high is marked, low deleted.
	gone := t0.Add(5 * time.Minute)
	_, upd = step(m, gone, nil, rs)
	byID := map[string]notify.Message{}
	for _, u := range upd {
		byID[u.SequenceID] = u
	}
	h, l := byID[seqID("high", mil.Hex)], byID[seqID("low", mil.Hex)]
	if !strings.HasPrefix(h.Title, notify.Gone) || h.Delete || !strings.HasPrefix(h.Message, "Last seen 14:02") || h.Priority != 4 {
		t.Errorf("high gone: %+v", h)
	}
	if !l.Delete || l.Hex != mil.Hex {
		t.Errorf("low gone: %+v", l)
	}
	if _, upd = step(m, gone.Add(time.Minute), nil, rs); len(upd) != 0 {
		t.Errorf("marked twice: %+v", upd)
	}

	// Back within the re-arm time: no new alert, the high one goes live again.
	fired, upd = step(m, gone.Add(2*time.Minute), []aircraft.Aircraft{mil}, rs)
	if len(fired) != 0 || len(upd) != 1 || upd[0].SequenceID != seqID("high", mil.Hex) || strings.Contains(upd[0].Title, notify.Gone) {
		t.Errorf("back: fired %+v, updates %+v", fired, upd)
	}

	// Still heard but no longer matching.
	civil := mil
	civil.DBFlags = 0
	_, upd = step(m, gone.Add(3*time.Minute), []aircraft.Aircraft{civil}, rs)
	if len(upd) != 0 {
		t.Errorf("unmatched should send nothing: %+v", upd)
	}
	// ... and once it's gone after that, it's still marked out of range.
	_, upd = step(m, gone.Add(3*time.Minute+30*time.Second), nil, rs)
	if len(upd) != 1 || !strings.HasPrefix(upd[0].Title, notify.Gone) {
		t.Errorf("gone after unmatched: %+v", upd)
	}

	// A rule that is removed is forgotten without touching the notification.
	if _, upd = step(m, gone.Add(4*time.Minute), []aircraft.Aircraft{mil}, nil); len(upd) != 0 || len(m.live) != 0 {
		t.Errorf("rule removed: updates %+v, live %d", upd, len(m.live))
	}
}

func TestSummarisedNotTracked(t *testing.T) {
	m := &Monitor{cfg: Config{MaxSeen: time.Minute}, eng: engine.New(nil, time.Minute), live: map[string]*liveNote{}}
	m.track(time.Now(), []notify.Message{{SequenceID: "x", Summary: true}}, map[string]engine.Event{})
	if len(m.live) != 0 {
		t.Error("summary was tracked")
	}
}
