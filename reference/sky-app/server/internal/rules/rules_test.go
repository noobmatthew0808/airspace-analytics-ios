package rules

import (
	"encoding/json"
	"strings"
	"testing"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
)

func fp(f float64) *float64 { return &f }

var (
	hercules = aircraft.Aircraft{Hex: "4ab123", Reg: "84-0001", TypeCode: "C130", Flight: "SVF881",
		Squawk: "7700", Emergency: "general", AltBaro: fp(800), DBFlags: aircraft.FlagMilitary,
		Lat: fp(58.4), Lon: fp(15.6)}
	ryanair = aircraft.Aircraft{Hex: "4d222b", Reg: "9H-QEO", TypeCode: "B738", Flight: "RYR9PP",
		Squawk: "1000", Emergency: "none", AltBaro: fp(37000), RDst: fp(10)}
	unknown = aircraft.Aircraft{Hex: "~2a0b1c"}
)

func compile(t *testing.T, match string) *Compiled {
	t.Helper()
	var n Node
	if err := json.Unmarshal([]byte(match), &n); err != nil {
		t.Fatal(err)
	}
	c, err := Compile(Rule{ID: "r", Match: n})
	if err != nil {
		t.Fatal(err)
	}
	return c
}

func TestMatch(t *testing.T) {
	cases := []struct {
		name  string
		match string
		want  [3]bool // hercules, ryanair, unknown
	}{
		{"type in", `{"op":"all","items":[{"field":"type","cmp":"in","value":["A400","c130"]}]}`, [3]bool{true, false, false}},
		{"reg glob", `{"op":"all","items":[{"field":"reg","cmp":"glob","value":"9h-*"}]}`, [3]bool{false, true, false}},
		{"glob is anchored and literal", `{"op":"all","items":[{"field":"reg","cmp":"glob","value":"9H.QEO"}]}`, [3]bool{false, false, false}},
		{"callsign regex", `{"op":"all","items":[{"field":"callsign","cmp":"regex","value":"^svf\\d+"}]}`, [3]bool{true, false, false}},
		{"nested any", `{"op":"all","items":[
			{"field":"military","cmp":"is"},
			{"op":"any","items":[
				{"field":"squawk","cmp":"in","value":["7500","7600","7700"]},
				{"field":"alt","cmp":"lt","value":1000}]}]}`, [3]bool{true, false, false}},
		{"missing never matches", `{"op":"all","items":[{"field":"alt","cmp":"lt","value":100000}]}`, [3]bool{true, true, false}},
		{"not around missing matches", `{"op":"all","not":true,"items":[{"field":"squawk","cmp":"eq","value":"7700"}]}`, [3]bool{false, true, true}},
		{"squawk between", `{"op":"all","items":[{"field":"squawk","cmp":"between","value":["7000","7777"]}]}`, [3]bool{true, false, false}},
		{"alt between", `{"op":"any","items":[{"field":"alt","cmp":"between","value":[40000,30000]}]}`, [3]bool{false, true, false}},
		{"emergency active", `{"op":"all","items":[{"field":"emergency_active","cmp":"is","value":true}]}`, [3]bool{true, false, false}},
		{"exists false", `{"op":"all","items":[{"field":"reg","cmp":"exists","value":false}]}`, [3]bool{false, false, true}},
	}
	for _, tc := range cases {
		c := compile(t, tc.match)
		for i, a := range []aircraft.Aircraft{hercules, ryanair, unknown} {
			if got := c.Matches(&Ctx{A: &a}); got != tc.want[i] {
				t.Errorf("%s: aircraft %d (%s): got %v, want %v", tc.name, i, a.Hex, got, tc.want[i])
			}
		}
	}
}

func TestRegion(t *testing.T) {
	any := Node{Op: "all", Items: []Node{{Field: "hex", Cmp: "exists"}}}
	home := [2]float64{58.4, 15.8}
	cases := []struct {
		name   string
		region Region
		want   [3]bool // hercules (58.4, 15.6), ryanair (no position), unknown (no position)
	}{
		{"circle around", Region{Type: "circle", Center: &home, RadiusKm: 15}, [3]bool{true, false, false}},
		{"circle too small", Region{Type: "circle", Center: &home, RadiusKm: 10}, [3]bool{false, false, false}},
		{"polygon around", Region{Type: "polygon", Points: [][2]float64{{58, 15}, {59, 15}, {59, 16}, {58, 16}}}, [3]bool{true, false, false}},
		{"polygon beside", Region{Type: "polygon", Points: [][2]float64{{58, 16}, {59, 16}, {59, 17}}}, [3]bool{false, false, false}},
	}
	for _, tc := range cases {
		reg := tc.region
		c, err := Compile(Rule{ID: "r", Region: &reg, Match: any})
		if err != nil {
			t.Fatal(err)
		}
		for i, a := range []aircraft.Aircraft{hercules, ryanair, unknown} {
			if got := c.Matches(&Ctx{A: &a}); got != tc.want[i] {
				t.Errorf("%s: aircraft %d: got %v, want %v", tc.name, i, got, tc.want[i])
			}
		}
	}

	// A concave polygon (an L shape): the notch is outside.
	l := [][2]float64{{0, 0}, {2, 0}, {2, 1}, {1, 1}, {1, 2}, {0, 2}}
	for _, p := range []struct {
		lat, lon float64
		in       bool
	}{{0.5, 0.5, true}, {1.5, 0.5, true}, {0.5, 1.5, true}, {1.5, 1.5, false}, {3, 3, false}} {
		if got := inPolygon(l, p.lat, p.lon); got != p.in {
			t.Errorf("inPolygon(%v, %v) = %v", p.lat, p.lon, got)
		}
	}

	bad := map[string]Region{
		"valid center": {Type: "circle", RadiusKm: 5},
		"radius":       {Type: "circle", Center: &home},
		"at least 3":   {Type: "polygon", Points: [][2]float64{{1, 1}, {2, 2}}},
		"not a valid":  {Type: "polygon", Points: [][2]float64{{1, 1}, {2, 2}, {95, 0}}},
		"type must be": {Type: "square"},
	}
	for want, reg := range bad {
		reg := reg
		_, err := Compile(Rule{ID: "r", Region: &reg, Match: any})
		if err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("region %+v: got %v, want error containing %q", reg, err, want)
		}
	}
}

func TestDistanceForNotifications(t *testing.T) {
	ctx := &Ctx{A: &hercules, Home: &LatLon{58.4, 15.8}}
	if d, ok := ctx.DistanceKm(); !ok || d < 11 || d > 12.5 {
		t.Errorf("distance from home: %v %v", d, ok)
	}
	if d, ok := (&Ctx{A: &ryanair}).DistanceKm(); !ok || d != 10*1.852 {
		t.Errorf("distance from r_dst: %v %v", d, ok)
	}
}

func TestCompileErrors(t *testing.T) {
	cases := map[string]string{
		`{"field":"type","cmp":"eq","value":"C130"}`:                       "must be a group",
		`{"op":"all","items":[]}`:                                          "no items",
		`{"op":"xor","items":[{"field":"type","cmp":"eq","value":"x"}]}`:   "op must be",
		`{"op":"all","items":[{"field":"nope","cmp":"eq","value":"x"}]}`:   "unknown field",
		`{"op":"all","items":[{"field":"alt","cmp":"glob","value":"x"}]}`:  "unknown comparison",
		`{"op":"all","items":[{"field":"reg","cmp":"regex","value":"("}]}`: "bad regex",
		`{"op":"all","items":[{"field":"reg","cmp":"eq","value":""}]}`:     "non-empty",
		`{"op":"all","items":[{"op":"all","items":[{"op":"all","items":[{"op":"all","items":[{"op":"all","items":[{"field":"reg","cmp":"eq","value":"x"}]}]}]}]}]}`: "nested deeper",
	}
	for match, want := range cases {
		var n Node
		if err := json.Unmarshal([]byte(match), &n); err != nil {
			t.Fatal(err)
		}
		_, err := Compile(Rule{ID: "r", Match: n})
		if err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%s: got error %v, want it to contain %q", match, err, want)
		}
	}
}

func TestCompileAll(t *testing.T) {
	off := false
	m := Node{Op: "all", Items: []Node{{Field: "military", Cmp: "is"}}}
	cs, err := CompileAll([]Rule{{ID: "a", Match: m}, {ID: "b", Match: m, Enabled: &off}})
	if err != nil || len(cs) != 1 || cs[0].Rearm == 0 || cs[0].Priority != 3 || cs[0].Mode != ModeSighting {
		t.Fatalf("got %v, %v", cs, err)
	}
	if _, err := CompileAll([]Rule{{ID: "a", Match: m}, {ID: "a", Match: m}}); err == nil {
		t.Error("duplicate ids should fail")
	}
}

func TestRouteAndOperatorFields(t *testing.T) {
	sas := aircraft.Aircraft{Hex: "4ac9e1", Flight: "SAS123", Route: &aircraft.Route{Plausible: true, Airports: []aircraft.Airport{
		{ICAO: "ESSA", Country: "SE"}, {ICAO: "EKCH", Country: "DK"}}}}
	cases := []struct {
		match string
		want  [3]bool // sas, hercules (no route), unknown
	}{
		{`{"op":"all","items":[{"field":"destination","cmp":"eq","value":["ekch"]}]}`, [3]bool{true, false, false}},
		{`{"op":"all","items":[{"field":"origin_country","cmp":"eq","value":["SE"]}]}`, [3]bool{true, false, false}},
		{`{"op":"all","items":[{"field":"route","cmp":"contains","value":"ESSA"}]}`, [3]bool{true, false, false}},
		{`{"op":"all","items":[{"field":"route_plausible","cmp":"is","value":true}]}`, [3]bool{true, false, false}},
		{`{"op":"all","items":[{"field":"operator","cmp":"eq","value":["SVF","SAS"]}]}`, [3]bool{true, true, false}},
	}
	for _, tc := range cases {
		c := compile(t, tc.match)
		for i, a := range []aircraft.Aircraft{sas, hercules, unknown} {
			if got := c.Matches(&Ctx{A: &a}); got != tc.want[i] {
				t.Errorf("%s: aircraft %d: got %v, want %v", tc.match, i, got, tc.want[i])
			}
		}
	}
}
