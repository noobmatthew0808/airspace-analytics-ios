package rules

import (
	"encoding/json"
	"os"
	"sort"
	"testing"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
)

// The shared cases in testdata/match_cases.json are also run by sky-app's Kotlin matcher,
// so the two can't drift apart. Keep the file the single source: sky-app copies it.
type sharedCases struct {
	Aircraft map[string]json.RawMessage `json:"aircraft"`
	Cases    []struct {
		Name  string          `json:"name"`
		Match Node            `json:"match"`
		Want  map[string]bool `json:"want"`
	} `json:"cases"`
	Invalid []struct {
		Name  string `json:"name"`
		Match Node   `json:"match"`
	} `json:"invalid"`
}

func loadSharedAircraft(t *testing.T, raw map[string]json.RawMessage) map[string]*aircraft.Aircraft {
	t.Helper()
	out := map[string]*aircraft.Aircraft{}
	for name, obj := range raw {
		snap, err := aircraft.Decode([]byte(`{"now":0,"aircraft":[` + string(obj) + `]}`))
		if err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		a := snap.Aircraft[0]
		var extra struct {
			Route *struct {
				Plausible bool `json:"plausible"`
				Airports  []struct {
					ICAO    string `json:"icao"`
					IATA    string `json:"iata"`
					Country string `json:"countryiso2"`
				} `json:"airports"`
			} `json:"_route"`
		}
		if err := json.Unmarshal(obj, &extra); err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		if r := extra.Route; r != nil {
			a.Route = &aircraft.Route{Plausible: r.Plausible}
			for _, ap := range r.Airports {
				a.Route.Airports = append(a.Route.Airports, aircraft.Airport{ICAO: ap.ICAO, IATA: ap.IATA, Country: ap.Country})
			}
		}
		out[name] = &a
	}
	return out
}

func TestSharedCases(t *testing.T) {
	data, err := os.ReadFile("testdata/match_cases.json")
	if err != nil {
		t.Fatal(err)
	}
	var sc sharedCases
	if err := json.Unmarshal(data, &sc); err != nil {
		t.Fatal(err)
	}
	planes := loadSharedAircraft(t, sc.Aircraft)
	names := make([]string, 0, len(planes))
	for n := range planes {
		names = append(names, n)
	}
	sort.Strings(names)
	for _, tc := range sc.Cases {
		c, err := Compile(Rule{ID: "r", Match: tc.Match})
		if err != nil {
			t.Errorf("%s: %v", tc.Name, err)
			continue
		}
		for _, n := range names {
			want, ok := tc.Want[n]
			if !ok {
				t.Errorf("%s: no expectation for %s", tc.Name, n)
				continue
			}
			if got := c.Matches(&Ctx{A: planes[n]}); got != want {
				t.Errorf("%s: %s got %v, want %v", tc.Name, n, got, want)
			}
		}
	}
	for _, tc := range sc.Invalid {
		if _, err := Compile(Rule{ID: "r", Match: tc.Match}); err == nil {
			t.Errorf("invalid %q compiled", tc.Name)
		}
	}
}
