package store

import (
	"context"
	"path/filepath"
	"testing"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/rules"
)

func TestRulesAndAlerts(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "t.db")
	s, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	off := false
	m := rules.Node{Op: "all", Items: []rules.Node{{Field: "military", Cmp: "is"}}}
	if err := s.SaveRule(ctx, rules.Rule{ID: "a", Name: "A", Match: m, Owner: "o"}); err != nil {
		t.Fatal(err)
	}
	if err := s.SaveRule(ctx, rules.Rule{ID: "b", Name: "B", Match: m, Enabled: &off, Notify: rules.Notify{Priority: 5}, Owner: "o"}); err != nil {
		t.Fatal(err)
	}
	c := [2]float64{58, 15}
	if err := s.SaveRule(ctx, rules.Rule{ID: "a", Name: "A2", Match: m, Owner: "o", Region: &rules.Region{Type: "circle", Center: &c, RadiusKm: 20}}); err != nil {
		t.Fatal(err)
	}
	rs, err := s.KeyRules(ctx, "o")
	if err != nil || len(rs) != 2 || rs[0].Name != "A2" || rs[0].Region == nil || rs[0].Region.RadiusKm != 20 || rs[1].Region != nil || rs[1].IsEnabled() || rs[1].Notify.Priority != 5 {
		t.Fatalf("got %+v, %v", rs, err)
	}

	id, err := s.AddAlert(ctx, Alert{At: time.Now(), RuleID: "a", RuleName: "A2", Hex: "abc", Title: "t", Message: "m", Delivery: "queued", Owner: "o"})
	if err != nil {
		t.Fatal(err)
	}
	if err := s.SetDelivery(ctx, "sent", id); err != nil {
		t.Fatal(err)
	}
	as, err := s.OwnedAlerts(ctx, "o", "", 0, 10)
	if err != nil || len(as) != 1 || as[0].Delivery != "sent" {
		t.Fatalf("got %+v, %v", as, err)
	}
	if recent, _ := s.RecentAlerts(ctx, 5); len(recent) != 1 {
		t.Errorf("recent: %+v", recent)
	}
	st, _ := s.OwnedStats(ctx, "o")
	if st["a"].Count != 1 {
		t.Errorf("stats: %+v", st)
	}
	if err := s.DeleteOwnedRule(ctx, "o", "b"); err != nil {
		t.Fatal(err)
	}
	if err := s.DeleteOwnedRule(ctx, "o", "b"); err != ErrNotFound {
		t.Errorf("want ErrNotFound, got %v", err)
	}
	s.Close()

	// Reopening keeps data and does not re-run migrations.
	s, err = Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	if rs, _ := s.KeyRules(ctx, "o"); len(rs) != 1 {
		t.Errorf("after reopen: %d rules", len(rs))
	}
}
