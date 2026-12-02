package rules

import (
	"encoding/json"
	"fmt"
	"math"
	"regexp"
	"sort"
	"strings"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
)

// LatLon is a position in degrees.
type LatLon struct {
	Lat float64 `json:"lat"`
	Lon float64 `json:"lon"`
}

// Ctx is the aircraft being evaluated, plus what the rules need besides it.
type Ctx struct {
	A    *aircraft.Aircraft
	Home *LatLon // reference point for distance; nil means use the feed's r_dst

	distDone bool
	distKm   float64
	distOK   bool
}

// DistanceKm is the aircraft's distance from home (or the receiver), if known.
func (c *Ctx) DistanceKm() (float64, bool) {
	if !c.distDone {
		c.distDone = true
		switch {
		case c.Home != nil && c.A.Lat != nil && c.A.Lon != nil:
			c.distKm, c.distOK = haversineKm(c.Home.Lat, c.Home.Lon, *c.A.Lat, *c.A.Lon), true
		case c.Home == nil && c.A.RDst != nil:
			c.distKm, c.distOK = *c.A.RDst*kmPerNM, true
		}
	}
	return c.distKm, c.distOK
}

const kmPerNM = 1.852

func haversineKm(lat1, lon1, lat2, lon2 float64) float64 {
	const r = 6371.0
	rad := math.Pi / 180
	dLat := (lat2 - lat1) * rad
	dLon := (lon2 - lon1) * rad
	h := math.Sin(dLat/2)*math.Sin(dLat/2) +
		math.Cos(lat1*rad)*math.Cos(lat2*rad)*math.Sin(dLon/2)*math.Sin(dLon/2)
	return 2 * r * math.Asin(math.Sqrt(h))
}

type matcher func(*Ctx) bool

type kind int

const (
	kindString kind = iota
	kindNumber
	kindBool
)

type field struct {
	kind kind
	desc string
	str  func(*Ctx) string          // kindString: "" means missing
	alt  func(*Ctx) string          // kindString: another form of the same value (IATA for ICAO), either may match
	num  func(*Ctx) (float64, bool) // kindNumber
	bool func(*Ctx) bool            // kindBool: never missing
}

func optNum(p *float64) (float64, bool) {
	if p == nil {
		return 0, false
	}
	return *p, true
}

func flag(bit int) func(*Ctx) bool { return func(c *Ctx) bool { return c.A.DBFlags&bit != 0 } }

func apt(a *aircraft.Airport, country bool) string {
	if a == nil {
		return ""
	}
	if country {
		return a.Country
	}
	return a.ICAO
}

func iata(a *aircraft.Airport) string {
	if a == nil {
		return ""
	}
	return a.IATA
}

// Fields lists the fields a condition can test. The UI uses it to build its editor.
var fields = map[string]field{
	"hex":                 {kind: kindString, desc: "ICAO 24-bit address", str: func(c *Ctx) string { return c.A.Hex }},
	"reg":                 {kind: kindString, desc: "Registration", str: func(c *Ctx) string { return c.A.Reg }},
	"type":                {kind: kindString, desc: "ICAO type code (e.g. A400)", str: func(c *Ctx) string { return c.A.TypeCode }},
	"desc":                {kind: kindString, desc: "Type description", str: func(c *Ctx) string { return c.A.Desc }},
	"callsign":            {kind: kindString, desc: "Callsign / flight", str: func(c *Ctx) string { return c.A.Callsign() }},
	"operator":            {kind: kindString, desc: "ICAO operator code from the callsign (RCH123 gives RCH)", str: func(c *Ctx) string { return c.A.Operator() }},
	"origin":              {kind: kindString, desc: "Route origin airport, ICAO or IATA code (route API)", str: func(c *Ctx) string { return apt(c.A.Route.Origin(), false) }, alt: func(c *Ctx) string { return iata(c.A.Route.Origin()) }},
	"destination":         {kind: kindString, desc: "Route destination airport, ICAO or IATA code (route API)", str: func(c *Ctx) string { return apt(c.A.Route.Destination(), false) }, alt: func(c *Ctx) string { return iata(c.A.Route.Destination()) }},
	"origin_country":      {kind: kindString, desc: "Route origin country, ISO code like SE (route API)", str: func(c *Ctx) string { return apt(c.A.Route.Origin(), true) }},
	"destination_country": {kind: kindString, desc: "Route destination country, ISO code like SE (route API)", str: func(c *Ctx) string { return apt(c.A.Route.Destination(), true) }},
	"route":               {kind: kindString, desc: "Whole route as ICAO or IATA codes, e.g. ESGG-EFHK or GOT-HEL (route API)", str: func(c *Ctx) string { return c.A.Route.Codes() }, alt: func(c *Ctx) string { return c.A.Route.IATACodes() }},
	"squawk":              {kind: kindString, desc: "Squawk", str: func(c *Ctx) string { return c.A.Squawk }},
	"category":            {kind: kindString, desc: "Emitter category (A1-A7, B1-B7, ...)", str: func(c *Ctx) string { return c.A.Category }},
	"source":              {kind: kindString, desc: "Data source (adsb_icao, mlat, tisb_*, mode_s, ...)", str: func(c *Ctx) string { return c.A.Source }},
	"emergency":           {kind: kindString, desc: "Emergency status (none, general, lifeguard, minfuel, nordo, unlawful, downed)", str: func(c *Ctx) string { return c.A.Emergency }},

	"alt": {kind: kindNumber, desc: "Barometric altitude, ft (unknown on the ground)", num: func(c *Ctx) (float64, bool) { return optNum(c.A.AltBaro) }},
	"gs":  {kind: kindNumber, desc: "Ground speed, kt", num: func(c *Ctx) (float64, bool) { return optNum(c.A.GS) }},

	"on_ground":        {kind: kindBool, desc: "Reported on the ground", bool: func(c *Ctx) bool { return c.A.OnGround }},
	"military":         {kind: kindBool, desc: "Military (aircraft DB)", bool: flag(aircraft.FlagMilitary)},
	"interesting":      {kind: kindBool, desc: "Interesting (aircraft DB)", bool: flag(aircraft.FlagInteresting)},
	"pia":              {kind: kindBool, desc: "PIA address", bool: flag(aircraft.FlagPIA)},
	"ladd":             {kind: kindBool, desc: "On the FAA LADD list", bool: flag(aircraft.FlagLADD)},
	"route_plausible":  {kind: kindBool, desc: "A route is known and the route API finds it plausible for the position", bool: func(c *Ctx) bool { return c.A.Route != nil && c.A.Route.Plausible }},
	"emergency_active": {kind: kindBool, desc: "Emergency status set (not none)", bool: func(c *Ctx) bool { return c.A.Emergency != "" && c.A.Emergency != "none" }},
}

// FieldInfo describes a field for the UI.
type FieldInfo struct {
	Name string   `json:"name"`
	Kind string   `json:"kind"`
	Desc string   `json:"desc"`
	Cmps []string `json:"cmps"`
}

var (
	stringCmps = []string{"eq", "glob", "contains", "regex", "between", "exists"}
	numberCmps = []string{"lt", "lte", "gt", "gte", "eq", "between", "exists"}
	boolCmps   = []string{"is"}
)

// Fields returns the available fields, sorted by name.
func Fields() []FieldInfo {
	out := make([]FieldInfo, 0, len(fields))
	for name, f := range fields {
		fi := FieldInfo{Name: name, Desc: f.desc}
		switch f.kind {
		case kindString:
			fi.Kind, fi.Cmps = "string", stringCmps
		case kindNumber:
			fi.Kind, fi.Cmps = "number", numberCmps
		case kindBool:
			fi.Kind, fi.Cmps = "bool", boolCmps
		}
		out = append(out, fi)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Name < out[j].Name })
	return out
}

func compileCondition(n *Node) (matcher, error) {
	f, ok := fields[n.Field]
	if !ok {
		return nil, fmt.Errorf("unknown field %q", n.Field)
	}
	if n.Cmp == "exists" {
		want := true
		if len(n.Value) > 0 {
			if err := json.Unmarshal(n.Value, &want); err != nil {
				return nil, fmt.Errorf("exists takes true or false")
			}
		}
		switch f.kind {
		case kindString:
			return func(c *Ctx) bool { return (f.str(c) != "" || (f.alt != nil && f.alt(c) != "")) == want }, nil
		case kindNumber:
			return func(c *Ctx) bool { _, ok := f.num(c); return ok == want }, nil
		}
		return nil, fmt.Errorf("field %q does not support exists", n.Field)
	}
	switch f.kind {
	case kindString:
		return compileString(f, n)
	case kindNumber:
		return compileNumber(f, n)
	default:
		return compileBool(f, n)
	}
}

// stringList accepts "x" or ["x", "y"].
func stringList(raw json.RawMessage) ([]string, error) {
	var one string
	if err := json.Unmarshal(raw, &one); err == nil {
		return []string{one}, nil
	}
	var many []string
	if err := json.Unmarshal(raw, &many); err != nil {
		return nil, fmt.Errorf("value must be a string or a list of strings")
	}
	return many, nil
}

func compileString(f field, n *Node) (matcher, error) {
	if len(n.Value) == 0 {
		return nil, fmt.Errorf("%s needs a value", n.Cmp)
	}
	vals, err := stringList(n.Value)
	if err != nil {
		return nil, err
	}
	return compileStrings(f, n, vals)
}

// compileStrings builds a text comparison over vals. For regex, each value is a pattern and any may match.
func compileStrings(f field, n *Node, vals []string) (matcher, error) {
	var clean []string
	for _, v := range vals {
		if v = strings.TrimSpace(v); v != "" {
			clean = append(clean, v)
		}
	}
	if len(clean) == 0 {
		return nil, fmt.Errorf("%s needs a non-empty value", n.Cmp)
	}
	test, err := stringTest(n, clean)
	if err != nil {
		return nil, err
	}
	get, alt := f.str, f.alt
	if alt == nil {
		return func(c *Ctx) bool { return test(get(c)) }, nil
	}
	return func(c *Ctx) bool { return test(get(c)) || test(alt(c)) }, nil
}

// stringTest is the comparison itself, on one value ("" never matches).
func stringTest(n *Node, clean []string) (func(string) bool, error) {
	switch n.Cmp {
	case "eq", "in":
		set := map[string]bool{}
		for _, v := range clean {
			set[strings.ToLower(v)] = true
		}
		return func(s string) bool { return s != "" && set[strings.ToLower(s)] }, nil
	case "contains":
		return func(s string) bool {
			s = strings.ToLower(s)
			for _, v := range clean {
				if s != "" && strings.Contains(s, strings.ToLower(v)) {
					return true
				}
			}
			return false
		}, nil
	case "glob", "regex":
		parts := make([]string, len(clean))
		for i, v := range clean {
			if n.Cmp == "glob" {
				parts[i] = "^" + globToRegex(v) + "$"
			} else {
				if _, err := regexp.Compile(v); err != nil {
					return nil, fmt.Errorf("bad regex %q: %v", v, err)
				}
				parts[i] = "(?:" + v + ")"
			}
		}
		re, err := regexp.Compile("(?i)" + strings.Join(parts, "|"))
		if err != nil {
			return nil, fmt.Errorf("bad pattern: %v", err)
		}
		return func(s string) bool { return s != "" && re.MatchString(s) }, nil
	case "between":
		if len(clean) != 2 {
			return nil, fmt.Errorf("between needs [low, high]")
		}
		lo, hi := strings.ToLower(clean[0]), strings.ToLower(clean[1])
		return func(s string) bool {
			s = strings.ToLower(s)
			// Compare like strings of equal length (squawks "7000".."7077", hex ranges).
			return s != "" && len(s) == len(lo) && len(s) == len(hi) && s >= lo && s <= hi
		}, nil
	}
	return nil, fmt.Errorf("unknown comparison %q for text field %q", n.Cmp, n.Field)
}

// globToRegex turns * and ? wildcards into a regex; everything else is literal.
func globToRegex(g string) string {
	var b strings.Builder
	for _, r := range g {
		switch r {
		case '*':
			b.WriteString(".*")
		case '?':
			b.WriteString(".")
		default:
			b.WriteString(regexp.QuoteMeta(string(r)))
		}
	}
	return b.String()
}

func compileNumber(f field, n *Node) (matcher, error) {
	get := f.num
	switch n.Cmp {
	case "lt", "lte", "gt", "gte", "eq", "between":
	default:
		return nil, fmt.Errorf("unknown comparison %q for number field %q", n.Cmp, n.Field)
	}
	if n.Cmp == "between" {
		var r [2]float64
		if err := json.Unmarshal(n.Value, &r); err != nil {
			return nil, fmt.Errorf("between needs [low, high]")
		}
		lo, hi := math.Min(r[0], r[1]), math.Max(r[0], r[1])
		return func(c *Ctx) bool { v, ok := get(c); return ok && v >= lo && v <= hi }, nil
	}
	var x float64
	if err := json.Unmarshal(n.Value, &x); err != nil {
		return nil, fmt.Errorf("%s needs a number", n.Cmp)
	}
	var cmp func(v float64) bool
	switch n.Cmp {
	case "lt":
		cmp = func(v float64) bool { return v < x }
	case "lte":
		cmp = func(v float64) bool { return v <= x }
	case "gt":
		cmp = func(v float64) bool { return v > x }
	case "gte":
		cmp = func(v float64) bool { return v >= x }
	default: // eq
		cmp = func(v float64) bool { return v == x }
	}
	return func(c *Ctx) bool { v, ok := get(c); return ok && cmp(v) }, nil
}

func compileBool(f field, n *Node) (matcher, error) {
	if n.Cmp != "is" {
		return nil, fmt.Errorf("field %q only supports \"is\"", n.Field)
	}
	want := true
	if len(n.Value) > 0 {
		if err := json.Unmarshal(n.Value, &want); err != nil {
			return nil, fmt.Errorf("is takes true or false")
		}
	}
	return func(c *Ctx) bool { return f.bool(c) == want }, nil
}

// BearingDeg is the direction from home (or the receiver) to the aircraft, if known.
func (c *Ctx) BearingDeg() (float64, bool) {
	switch {
	case c.Home != nil && c.A.Lat != nil && c.A.Lon != nil:
		rad := math.Pi / 180
		lat1, lat2 := c.Home.Lat*rad, *c.A.Lat*rad
		dLon := (*c.A.Lon - c.Home.Lon) * rad
		y := math.Sin(dLon) * math.Cos(lat2)
		x := math.Cos(lat1)*math.Sin(lat2) - math.Sin(lat1)*math.Cos(lat2)*math.Cos(dLon)
		return math.Mod(math.Atan2(y, x)/rad+360, 360), true
	case c.Home == nil && c.A.RDir != nil:
		return *c.A.RDir, true
	}
	return 0, false
}
