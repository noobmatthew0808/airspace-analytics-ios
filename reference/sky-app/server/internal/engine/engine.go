// Package engine runs the rules over each snapshot and decides which matches to notify,
// so that one aircraft does not cause a notification on every poll.
package engine

import (
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
	"github.com/ap-andersson/sky-app/server/internal/rules"
)

// Event is a match that should be notified.
type Event struct {
	Rule     *rules.Compiled
	Aircraft aircraft.Aircraft
	Ctx      *rules.Ctx // for distance and bearing
	At       time.Time
}

type key struct{ rule, hex string }

type state struct {
	matched    bool      // matched on the previous evaluation
	lastMatch  time.Time // last evaluation it matched
	lastNotify time.Time
}

// Engine keeps per (rule, aircraft) state in memory. A restart forgets it, so whatever
// matches at start-up is notified again.
type Engine struct {
	Home    *rules.LatLon
	MaxSeen time.Duration // ignore aircraft not heard from for longer than this

	states  map[key]*state
	matched map[key]bool // what matched on the last Evaluate
}

// New returns an engine. home may be nil.
func New(home *rules.LatLon, maxSeen time.Duration) *Engine {
	return &Engine{Home: home, MaxSeen: maxSeen, states: map[key]*state{}}
}

// Evaluate runs rs over the snapshot and returns what should be notified now.
func (e *Engine) Evaluate(now time.Time, ac []aircraft.Aircraft, rs []*rules.Compiled) []Event {
	var events []Event
	matchedNow := map[key]bool{}
	e.matched = matchedNow
	for i := range ac {
		a := &ac[i]
		if a.Hex == "" || (e.MaxSeen > 0 && a.Seen > e.MaxSeen.Seconds()) {
			continue
		}
		ctx := &rules.Ctx{A: a, Home: e.Home}
		for _, r := range rs {
			if !r.Matches(ctx) {
				continue
			}
			k := key{r.ID, a.Hex}
			matchedNow[k] = true
			st := e.states[k]
			if st == nil {
				st = &state{}
				e.states[k] = st
			}
			fire := false
			switch r.Mode {
			case rules.ModeTransition:
				fire = !st.matched && (st.lastNotify.IsZero() || now.Sub(st.lastNotify) >= r.Cooldown)
			default: // sighting
				fire = st.lastMatch.IsZero() || now.Sub(st.lastMatch) > r.Rearm
			}
			st.matched = true
			st.lastMatch = now
			if fire {
				st.lastNotify = now
				events = append(events, Event{Rule: r, Aircraft: *a, Ctx: ctx, At: now})
			}
		}
	}

	byID := map[string]*rules.Compiled{}
	for _, r := range rs {
		byID[r.ID] = r
	}
	for k, st := range e.states {
		if !matchedNow[k] {
			st.matched = false
		}
		r := byID[k.rule]
		if r == nil {
			delete(e.states, k) // rule removed or disabled
			continue
		}
		keep := r.Rearm
		if r.Cooldown > keep {
			keep = r.Cooldown
		}
		if !st.matched && now.Sub(st.lastMatch) > keep {
			delete(e.states, k)
		}
	}
	return events
}

// Matched tells whether the rule matched the aircraft on the last Evaluate.
func (e *Engine) Matched(ruleID, hex string) bool { return e.matched[key{ruleID, hex}] }

// Tracked is the number of (rule, aircraft) pairs in memory.
func (e *Engine) Tracked() int { return len(e.states) }
