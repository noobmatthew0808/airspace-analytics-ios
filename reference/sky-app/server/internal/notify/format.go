package notify

import (
	"fmt"
	"strings"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
	"github.com/ap-andersson/sky-app/server/internal/engine"
)

// Format turns an event into a notification.
func Format(ev engine.Event) Message {
	a := ev.Aircraft
	r := ev.Rule

	// Title: who it is, then which rule, e.g. "KLM1245 (To/from Linköping)". The callsign
	// is what's on the radio; the registration stands in when there's none.
	ident := firstNonEmpty(a.Callsign(), a.Reg, strings.ToUpper(a.Hex))
	title := ident
	if r.Name != "" && !strings.EqualFold(r.Name, ident) {
		title = ident + " (" + r.Name + ")"
	}

	// Body: route, type, registration (when the title shows the callsign), then numbers.
	var lines []string
	if s := routeLine(a.Route); s != "" {
		lines = append(lines, s)
	}
	if a.Desc != "" && a.TypeCode != "" {
		lines = append(lines, fmt.Sprintf("%s (%s)", a.Desc, a.TypeCode))
	} else if s := firstNonEmpty(a.Desc, a.TypeCode); s != "" {
		lines = append(lines, s)
	}
	if a.Reg != "" && a.Reg != ident {
		lines = append(lines, a.Reg)
	}

	var info []string
	switch {
	case a.OnGround:
		info = append(info, "on ground")
	case a.AltBaro != nil:
		info = append(info, fmt.Sprintf("%.0f ft", *a.AltBaro))
	}
	if a.GS != nil {
		info = append(info, fmt.Sprintf("%.0f kt", *a.GS))
	}
	if a.Emergency != "" && a.Emergency != "none" {
		info = append(info, "EMERGENCY "+strings.ToUpper(a.Emergency))
	}
	if a.Source == "mlat" || strings.HasPrefix(a.Source, "tisb") {
		info = append(info, a.Source)
	}
	if len(info) > 0 {
		lines = append(lines, strings.Join(info, " · "))
	}

	return Message{
		Title:    title,
		Message:  strings.Join(lines, "\n"),
		Priority: r.Priority,
		Owner:    r.Owner,
		Hex:      a.Hex,
		Type:     a.TypeCode,
		RuleID:   r.ID,
		State:    "live",
	}
}

// Gone is put in front of the title when the aircraft is no longer heard.
const Gone = "Out of range"

// MarkGone turns a notification into its out-of-range version: the state in front of
// the title, and when the aircraft was last heard.
func MarkGone(m Message, at time.Time) Message {
	m.Title = Gone + " · " + m.Title
	m.Message = "Last seen " + at.Format("15:04") + "\n" + m.Message
	m.Update = true
	m.State = "gone"
	return m
}

// routeLine is "Gothenburg GOT → Helsinki HEL", with "??" in front when the route API
// does not find the route plausible for the aircraft's position.
func routeLine(r *aircraft.Route) string {
	if r == nil || len(r.Airports) == 0 {
		return ""
	}
	stops := make([]string, len(r.Airports))
	for i, ap := range r.Airports {
		stops[i] = join(" ", ap.Location, firstNonEmpty(ap.IATA, ap.ICAO))
	}
	s := strings.Join(stops, " → ")
	if !r.Plausible {
		s = "?? " + s
	}
	return s
}

func firstNonEmpty(ss ...string) string {
	for _, s := range ss {
		if s != "" {
			return s
		}
	}
	return ""
}

func join(sep string, ss ...string) string {
	var out []string
	for _, s := range ss {
		if s != "" {
			out = append(out, s)
		}
	}
	return strings.Join(out, sep)
}
