package notify

import (
	"fmt"
	"strings"
	"time"
)

// Throttle caps notifications per window. What doesn't fit is folded into one summary
// message sent when there is room again, so a burst (a restart, a busy rule) can't flood
// the phone.
type Throttle struct {
	Max    int
	Window time.Duration
	Owner  string // sync key the summaries go to

	sent    []time.Time
	pending []Message
}

// Admit returns the messages to send now, given new ones. Call it on every poll, also
// with no new messages, so held-back ones get flushed.
func (t *Throttle) Admit(now time.Time, msgs []Message) []Message {
	if t.Max <= 0 {
		return msgs
	}
	cut := 0
	for cut < len(t.sent) && now.Sub(t.sent[cut]) >= t.Window {
		cut++
	}
	t.sent = t.sent[cut:]
	room := t.Max - len(t.sent)

	var out []Message
	if len(t.pending) > 0 && room > 0 {
		out = append(out, t.summary())
		t.pending = nil
		room--
	}
	for _, m := range msgs {
		if room > 0 {
			out = append(out, m)
			room--
		} else {
			t.pending = append(t.pending, m)
		}
	}
	for range out {
		t.sent = append(t.sent, now)
	}
	return out
}

// Pending is the number of messages held back.
func (t *Throttle) Pending() int { return len(t.pending) }

func (t *Throttle) summary() Message {
	const show = 15
	var lines []string
	prio := 1
	var ids []int64
	for i, m := range t.pending {
		ids = append(ids, m.AlertIDs...)
		if m.Priority > prio {
			prio = m.Priority
		}
		if i < show {
			lines = append(lines, "• "+m.Title)
		}
	}
	if len(t.pending) > show {
		lines = append(lines, fmt.Sprintf("… and %d more", len(t.pending)-show))
	}
	return Message{
		Title:    fmt.Sprintf("%d more alerts (rate limited)", len(t.pending)),
		Message:  strings.Join(lines, "\n"),
		Priority: prio,
		AlertIDs: ids,
		Summary:  true,
		Owner:    t.Owner,
	}
}
