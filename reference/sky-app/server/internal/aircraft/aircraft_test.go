package aircraft

import (
	"os"
	"testing"
)

func TestDecode(t *testing.T) {
	data, err := os.ReadFile("testdata/aircraft.json")
	if err != nil {
		t.Fatal(err)
	}
	s, err := Decode(data)
	if err != nil {
		t.Fatal(err)
	}
	if len(s.Aircraft) != 4 {
		t.Fatalf("got %d aircraft", len(s.Aircraft))
	}
	a := s.Aircraft[0]
	if a.Callsign() != "RYR9PP" || a.AltBaro == nil || *a.AltBaro != 37000 || a.OnGround {
		t.Errorf("first aircraft decoded wrong: %+v", a)
	}
	b := s.Aircraft[1]
	if !b.OnGround || b.AltBaro != nil || b.DBFlags&FlagMilitary == 0 {
		t.Errorf("ground/military aircraft decoded wrong: %+v", b)
	}
	if s.Aircraft[3].AltBaro != nil || s.Aircraft[3].OnGround {
		t.Errorf("missing alt_baro should stay unknown")
	}
}

func TestCleanCallsign(t *testing.T) {
	for flight, want := range map[string]string{
		"SAS123  ": "SAS123", "@@@@@@@@": "", "        ": "", "": "", "SEABC@@@": "SEABC",
	} {
		if got := CleanCallsign(flight); got != want {
			t.Errorf("CleanCallsign(%q) = %q, want %q", flight, got, want)
		}
	}
}

func TestOperator(t *testing.T) {
	for flight, want := range map[string]string{
		"RCH123  ": "RCH", "svf01": "SVF", "SEABC": "", "DUKE11": "", "AB1": "", "": "", "GAF6A": "GAF", "1AB2": "",
	} {
		a := Aircraft{Flight: flight}
		if got := a.Operator(); got != want {
			t.Errorf("Operator(%q) = %q, want %q", flight, got, want)
		}
	}
}
