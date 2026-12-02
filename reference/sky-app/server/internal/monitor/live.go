package monitor

import (
	"crypto/sha256"
	"encoding/hex"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
	"github.com/ap-andersson/sky-app/server/internal/engine"
	"github.com/ap-andersson/sky-app/server/internal/notify"
	"github.com/ap-andersson/sky-app/server/internal/rules"
)

// Live notifications: a notification that was sent on its own (not folded into a rate
// limit summary) is kept up to date on the phone through its sequence id. While
// the aircraft matches, the numbers are refreshed every UpdateEvery. When it no longer
// matches, updates stop. When it is no longer heard, the notification is marked out of
// range; for low priority rules it is deleted instead. If the aircraft comes back (or
// matches again), it is shown live again.

const (
	// UpdateEvery is how often a live notification is refreshed.
	UpdateEvery = 2 * time.Minute
	// forgetAfter is how long a marked notification is remembered, so it can go live
	// again if the aircraft comes back. After that it stays marked on the phone.
	forgetAfter = time.Hour
)

type liveState int

const (
	stateLive liveState = iota
	stateUnmatched
	stateGone
)

type liveNote struct {
	ruleID   string
	hex      string
	ev       engine.Event   // latest match, for formatting
	msg      notify.Message // the live message as last sent
	state    liveState
	lastSent time.Time
	lastSeen time.Time // when the aircraft was last heard (feed time)
	changed  time.Time // when state last changed
}

// seqID is the id of a rule's notification for one aircraft. It is a hash, so it is
// short and holds no rule or aircraft details.
func seqID(ruleID, hex_ string) string {
	h := sha256.Sum256([]byte(ruleID + "/" + hex_))
	return "sa-" + hex.EncodeToString(h[:8])
}

// track registers notifications that were just sent individually.
func (m *Monitor) track(now time.Time, sent []notify.Message, events map[string]engine.Event) {
	for _, msg := range sent {
		ev, ok := events[msg.SequenceID]
		if msg.Summary || !ok {
			continue
		}
		m.live[msg.SequenceID] = &liveNote{
			ruleID: ev.Rule.ID, hex: ev.Aircraft.Hex, ev: ev, msg: msg, state: stateLive,
			lastSent: now, lastSeen: seenAt(now, &ev.Aircraft), changed: now,
		}
	}
}

func seenAt(now time.Time, a *aircraft.Aircraft) time.Time {
	return now.Add(-time.Duration(a.Seen * float64(time.Second)))
}

// refreshLive returns the updates, marks and deletions due now. fired holds the sequence
// ids notified in this poll, which need no update.
func (m *Monitor) refreshLive(now time.Time, snap *aircraft.Snapshot, rs []*rules.Compiled, fired map[string]bool) []notify.Message {
	if len(m.live) == 0 {
		return nil
	}
	byID := make(map[string]*rules.Compiled, len(rs))
	for _, r := range rs {
		byID[r.ID] = r
	}
	heard := map[string]*aircraft.Aircraft{}
	for i := range snap.Aircraft {
		a := &snap.Aircraft[i]
		if m.cfg.MaxSeen <= 0 || a.Seen <= m.cfg.MaxSeen.Seconds() {
			heard[a.Hex] = a
		}
	}

	var out []notify.Message
	for sid, n := range m.live {
		if fired[sid] {
			continue
		}
		r := byID[n.ruleID]
		if r == nil {
			delete(m.live, sid) // rule removed or disabled: leave the notification as it is
			continue
		}
		low := r.Priority <= rules.PriorityLow
		a := heard[n.hex]
		if a != nil {
			n.lastSeen = seenAt(now, a)
		}

		switch {
		case a == nil:
			if n.state == stateGone {
				if now.Sub(n.changed) > forgetAfter {
					delete(m.live, sid)
				}
				continue
			}
			if low {
				out = append(out, deleteMsg(n.msg))
				delete(m.live, sid)
				continue
			}
			n.state, n.changed, n.lastSent = stateGone, now, now
			out = append(out, notify.MarkGone(n.msg, n.lastSeen))

		case !m.eng.Matched(n.ruleID, n.hex):
			// Still heard but no longer matching: the notification just stops updating (no
			// "no longer matching" mark). It's still marked out of range once it's gone.
			if n.state == stateUnmatched {
				if now.Sub(n.changed) > forgetAfter {
					delete(m.live, sid)
				}
				continue
			}
			n.state, n.changed = stateUnmatched, now

		default: // matches
			if n.state == stateLive && now.Sub(n.lastSent) < UpdateEvery {
				continue
			}
			if n.state != stateLive {
				n.state, n.changed = stateLive, now
			}
			n.ev = engine.Event{Rule: r, Aircraft: *a, Ctx: &rules.Ctx{A: a, Home: m.cfg.Home}, At: now}
			msg := m.format(n.ev)
			msg.Update = true
			n.msg, n.lastSent = msg, now
			out = append(out, msg)
		}
	}
	return out
}

func deleteMsg(m notify.Message) notify.Message {
	return notify.Message{SequenceID: m.SequenceID, Title: m.Title, Delete: true, Update: true,
		Owner: m.Owner, Hex: m.Hex, Type: m.Type, RuleID: m.RuleID}
}

// format is notify.Format plus the sequence id.
func (m *Monitor) format(ev engine.Event) notify.Message {
	msg := notify.Format(ev)
	msg.SequenceID = seqID(ev.Rule.ID, ev.Aircraft.Hex)
	return msg
}
