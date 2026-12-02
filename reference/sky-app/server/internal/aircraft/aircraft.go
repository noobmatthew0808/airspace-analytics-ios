// Package aircraft decodes readsb's aircraft.json, as served by ultrafeeder and tar1090.
package aircraft

import (
	"bytes"
	"encoding/json"
	"fmt"
	"strings"
)

// dbFlags bits, from readsb's aircraft database.
const (
	FlagMilitary    = 1
	FlagInteresting = 2
	FlagPIA         = 4
	FlagLADD        = 8
)

// Aircraft is one entry of aircraft.json. Optional values are pointers: nil means the
// feed did not have the value, which is different from zero.
type Aircraft struct {
	Hex       string   `json:"hex"`
	Source    string   `json:"type"` // adsb_icao, mlat, tisb_trackfile, mode_s, ...
	Flight    string   `json:"flight"`
	Reg       string   `json:"r"`
	TypeCode  string   `json:"t"`
	Desc      string   `json:"desc"`
	AltBaro   *float64 `json:"-"` // feet; nil when unknown or on the ground
	OnGround  bool     `json:"-"`
	GS        *float64 `json:"gs"`
	Track     *float64 `json:"track"`
	Squawk    string   `json:"squawk"`
	Emergency string   `json:"emergency"`
	Category  string   `json:"category"`
	Lat       *float64 `json:"lat"`
	Lon       *float64 `json:"lon"`
	RDst      *float64 `json:"r_dst"` // nautical miles from the receiver
	RDir      *float64 `json:"r_dir"`
	DBFlags   int      `json:"dbFlags"`
	Messages  int      `json:"messages"`
	Seen      float64  `json:"seen"`
	SeenPos   *float64 `json:"seen_pos"`

	RawAlt json.RawMessage `json:"alt_baro"`

	Route *Route `json:"-"` // filled from the route cache, nil when unknown
}

// Route is the flight's route from a route API (not part of aircraft.json). The data is
// crowd-sourced and matched on callsign only, so it can be wrong.
type Route struct {
	Airports  []Airport `json:"airports"`  // origin first, destination last; more for multi-leg flights
	Plausible bool      `json:"plausible"` // the API thinks the route fits the position
}

// Airport is one stop of a route.
type Airport struct {
	ICAO     string `json:"icao"`
	IATA     string `json:"iata,omitempty"`
	Name     string `json:"name,omitempty"`
	Location string `json:"location,omitempty"` // city
	Country  string `json:"country,omitempty"`  // ISO 3166-1 alpha-2
}

// Origin and Destination are the first and last airport, or nil without a route.
func (r *Route) Origin() *Airport {
	if r == nil || len(r.Airports) == 0 {
		return nil
	}
	return &r.Airports[0]
}

func (r *Route) Destination() *Airport {
	if r == nil || len(r.Airports) < 2 {
		return nil
	}
	return &r.Airports[len(r.Airports)-1]
}

// Codes is the route as ICAO codes, "ESGG-EFHK".
func (r *Route) Codes() string {
	if r == nil {
		return ""
	}
	cs := make([]string, len(r.Airports))
	for i, a := range r.Airports {
		cs[i] = a.ICAO
	}
	return strings.Join(cs, "-")
}

// IATACodes is the route as IATA codes, "GOT-HEL", with the ICAO code for an airport
// that has none.
func (r *Route) IATACodes() string {
	if r == nil {
		return ""
	}
	cs := make([]string, len(r.Airports))
	for i, a := range r.Airports {
		cs[i] = a.IATA
		if cs[i] == "" {
			cs[i] = a.ICAO
		}
	}
	return strings.Join(cs, "-")
}

// Callsign is the flight field without its space padding.
func (a *Aircraft) Callsign() string { return CleanCallsign(a.Flight) }

// CleanCallsign removes the padding from a flight field. '@' is character 0 in the
// Mode S set, sent for empty positions; some transponders send only "@@@@@@@@",
// which means no callsign (tar1090 shows it as none too).
func CleanCallsign(flight string) string {
	return strings.TrimSpace(strings.ReplaceAll(flight, "@", ""))
}

// Operator is the ICAO operator code at the start of the callsign: three letters
// followed by a digit ("RCH123" gives "RCH"). Registration callsigns ("SEABC") and
// tactical ones ("DUKE11") have none, and give "".
func (a *Aircraft) Operator() string {
	c := a.Callsign()
	if len(c) < 4 || c[3] < '0' || c[3] > '9' {
		return ""
	}
	for i := 0; i < 3; i++ {
		if (c[i] < 'A' || c[i] > 'Z') && (c[i] < 'a' || c[i] > 'z') {
			return ""
		}
	}
	return strings.ToUpper(c[:3])
}

// Snapshot is a decoded aircraft.json.
type Snapshot struct {
	Now      float64    `json:"now"`
	Aircraft []Aircraft `json:"aircraft"`
}

// Decode parses aircraft.json.
func Decode(data []byte) (*Snapshot, error) {
	var s Snapshot
	if err := json.Unmarshal(data, &s); err != nil {
		return nil, fmt.Errorf("decode aircraft.json: %w", err)
	}
	for i := range s.Aircraft {
		a := &s.Aircraft[i]
		a.Hex = strings.ToLower(a.Hex)
		a.Flight = CleanCallsign(a.Flight)
		raw := bytes.TrimSpace(a.RawAlt)
		switch {
		case len(raw) == 0 || string(raw) == "null":
		case raw[0] == '"':
			var s string
			if json.Unmarshal(raw, &s) == nil && s == "ground" {
				a.OnGround = true
			}
		default:
			var f float64
			if err := json.Unmarshal(raw, &f); err == nil {
				a.AltBaro = &f
			}
		}
		a.RawAlt = nil
	}
	return &s, nil
}
