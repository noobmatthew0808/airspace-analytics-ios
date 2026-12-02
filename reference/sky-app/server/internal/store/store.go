// Package store keeps sync keys, their devices, rules and alert history in one SQLite file.
package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/rules"
	_ "modernc.org/sqlite"
)

// ErrNotFound is returned for an unknown rule id.
var ErrNotFound = errors.New("not found")

// Store wraps the database.
type Store struct{ db *sql.DB }

var migrations = []string{
	`CREATE TABLE rules (
		id         TEXT PRIMARY KEY,
		name       TEXT NOT NULL,
		enabled    INTEGER NOT NULL DEFAULT 1,
		match      TEXT NOT NULL,
		notify     TEXT NOT NULL,
		position   INTEGER NOT NULL DEFAULT 0,
		created_at INTEGER NOT NULL,
		updated_at INTEGER NOT NULL
	);
	CREATE TABLE alerts (
		id        INTEGER PRIMARY KEY AUTOINCREMENT,
		at        INTEGER NOT NULL,
		rule_id   TEXT NOT NULL,
		rule_name TEXT NOT NULL,
		hex       TEXT NOT NULL,
		reg       TEXT NOT NULL DEFAULT '',
		callsign  TEXT NOT NULL DEFAULT '',
		type_code TEXT NOT NULL DEFAULT '',
		title     TEXT NOT NULL,
		message   TEXT NOT NULL,
		delivery  TEXT NOT NULL DEFAULT 'queued'
	);
	CREATE INDEX alerts_at ON alerts(at);
	CREATE INDEX alerts_rule ON alerts(rule_id, at);`,
	// 2: a rule may be limited to an area (JSON rules.Region, '' for anywhere).
	`ALTER TABLE rules ADD COLUMN region TEXT NOT NULL DEFAULT '';`,
	// 3: the library: saved areas and lists that rules link to.
	`ALTER TABLE rules ADD COLUMN area TEXT NOT NULL DEFAULT '';
	CREATE TABLE areas (
		id         TEXT PRIMARY KEY,
		name       TEXT NOT NULL,
		region     TEXT NOT NULL,
		created_at INTEGER NOT NULL,
		updated_at INTEGER NOT NULL
	);
	CREATE TABLE lists (
		id          TEXT PRIMARY KEY,
		name        TEXT NOT NULL,
		description TEXT NOT NULL DEFAULT '',
		vals        TEXT NOT NULL,
		created_at  INTEGER NOT NULL,
		updated_at  INTEGER NOT NULL
	);`,
	// v4: three priorities instead of ntfy's five (1 → low, 5 → high).
	`UPDATE rules SET notify = json_set(notify, '$.priority',
		CASE WHEN json_extract(notify, '$.priority') <= 2 THEN 2
		     WHEN json_extract(notify, '$.priority') >= 4 THEN 4 ELSE 3 END)
	WHERE json_extract(notify, '$.priority') IS NOT NULL;`,
	// v5: sync keys for sky-app (D14). Rules and alerts get an owner ('' = web rule); keys
	// are stored as SHA-256 hashes, never in the clear.
	`ALTER TABLE rules ADD COLUMN owner TEXT NOT NULL DEFAULT '';
	ALTER TABLE alerts ADD COLUMN owner TEXT NOT NULL DEFAULT '';
	CREATE INDEX rules_owner ON rules(owner);
	CREATE INDEX alerts_owner ON alerts(owner, id);
	CREATE TABLE keys (
		owner        TEXT PRIMARY KEY,
		created_at   INTEGER NOT NULL,
		created_ip   TEXT NOT NULL DEFAULT '',
		last_used_at INTEGER NOT NULL
	);
	CREATE INDEX keys_created ON keys(created_ip, created_at);
	CREATE TABLE devices (
		id           TEXT PRIMARY KEY,
		owner        TEXT NOT NULL REFERENCES keys(owner) ON DELETE CASCADE,
		name         TEXT NOT NULL DEFAULT '',
		endpoint     TEXT NOT NULL UNIQUE,
		p256dh       TEXT NOT NULL,
		auth         TEXT NOT NULL,
		created_at   INTEGER NOT NULL,
		last_used_at INTEGER NOT NULL
	);
	CREATE INDEX devices_owner ON devices(owner);`,
	// v6: sky-alert only serves sky-app now. The web UI's own rules (owner ''), their
	// history and its library of saved areas and lists are gone.
	`DELETE FROM rules WHERE owner = '';
	DELETE FROM alerts WHERE owner = '';
	ALTER TABLE rules DROP COLUMN area;
	DROP TABLE areas;
	DROP TABLE lists;`,
}

// Open opens (and creates or migrates) the database at path.
func Open(path string) (*Store, error) {
	db, err := sql.Open("sqlite", "file:"+path+"?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=foreign_keys(1)")
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1) // one writer; the load is tiny
	var v int
	if err := db.QueryRow(`PRAGMA user_version`).Scan(&v); err != nil {
		db.Close()
		return nil, fmt.Errorf("open %s: %w", path, err)
	}
	for ; v < len(migrations); v++ {
		tx, err := db.Begin()
		if err != nil {
			db.Close()
			return nil, err
		}
		if _, err := tx.Exec(migrations[v]); err != nil {
			tx.Rollback()
			db.Close()
			return nil, fmt.Errorf("migrate to %d: %w", v+1, err)
		}
		if _, err := tx.Exec(fmt.Sprintf(`PRAGMA user_version = %d`, v+1)); err != nil {
			tx.Rollback()
			db.Close()
			return nil, err
		}
		if err := tx.Commit(); err != nil {
			db.Close()
			return nil, err
		}
	}
	return &Store{db: db}, nil
}

// Close closes the database.
func (s *Store) Close() error { return s.db.Close() }

// StoredRule is a rule plus bookkeeping.
type StoredRule struct {
	rules.Rule
	CreatedAt time.Time `json:"created_at"`
	UpdatedAt time.Time `json:"updated_at"`
}

// KeyRules returns the rules of one sync key, in display order.
func (s *Store) KeyRules(ctx context.Context, owner string) ([]StoredRule, error) {
	return s.rules(ctx, `WHERE owner = ?`, owner)
}

// AllRules returns every key's rules, for the monitor.
func (s *Store) AllRules(ctx context.Context) ([]StoredRule, error) {
	return s.rules(ctx, ``)
}

func (s *Store) rules(ctx context.Context, where string, args ...any) ([]StoredRule, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, enabled, region, match, notify, owner, created_at, updated_at
		FROM rules `+where+` ORDER BY position, created_at`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []StoredRule{}
	for rows.Next() {
		var r StoredRule
		var enabled bool
		var region, match, notify string
		var c, u int64
		if err := rows.Scan(&r.ID, &r.Name, &enabled, &region, &match, &notify, &r.Owner, &c, &u); err != nil {
			return nil, err
		}
		if region != "" {
			r.Region = new(rules.Region)
			if err := json.Unmarshal([]byte(region), r.Region); err != nil {
				return nil, fmt.Errorf("rule %s: region: %w", r.ID, err)
			}
		}
		if err := json.Unmarshal([]byte(match), &r.Match); err != nil {
			return nil, fmt.Errorf("rule %s: match: %w", r.ID, err)
		}
		if err := json.Unmarshal([]byte(notify), &r.Notify); err != nil {
			return nil, fmt.Errorf("rule %s: notify: %w", r.ID, err)
		}
		r.Enabled = &enabled
		r.CreatedAt, r.UpdatedAt = time.UnixMilli(c), time.UnixMilli(u)
		out = append(out, r)
	}
	return out, rows.Err()
}

// SaveRule inserts or replaces a rule. New rules go last.
func (s *Store) SaveRule(ctx context.Context, r rules.Rule) error {
	match, err := json.Marshal(r.Match)
	if err != nil {
		return err
	}
	notify, err := json.Marshal(r.Notify)
	if err != nil {
		return err
	}
	region := ""
	if r.Region != nil {
		b, err := json.Marshal(r.Region)
		if err != nil {
			return err
		}
		region = string(b)
	}
	now := time.Now().UnixMilli()
	// The owner never changes on update: a rule id of another key is not
	// taken over, the update just doesn't happen.
	res, err := s.db.ExecContext(ctx, `INSERT INTO rules (id, name, enabled, region, match, notify, owner, position, created_at, updated_at)
		VALUES (?, ?, ?, ?, ?, ?, ?, (SELECT COALESCE(MAX(position), 0) + 1 FROM rules), ?, ?)
		ON CONFLICT(id) DO UPDATE SET name = excluded.name, enabled = excluded.enabled, region = excluded.region,
			match = excluded.match, notify = excluded.notify, updated_at = excluded.updated_at
		WHERE rules.owner = excluded.owner`,
		r.ID, r.Name, r.IsEnabled(), region, string(match), string(notify), r.Owner, now, now)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// DeleteOwnedRule removes a rule of one owner. Its alert history is kept.
func (s *Store) DeleteOwnedRule(ctx context.Context, owner, id string) error {
	res, err := s.db.ExecContext(ctx, `DELETE FROM rules WHERE id = ? AND owner = ?`, id, owner)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// Alert is one row of alert history.
type Alert struct {
	ID       int64     `json:"id"`
	At       time.Time `json:"at"`
	RuleID   string    `json:"rule_id"`
	RuleName string    `json:"rule_name"`
	Hex      string    `json:"hex"`
	Reg      string    `json:"reg"`
	Callsign string    `json:"callsign"`
	TypeCode string    `json:"type"`
	Title    string    `json:"title"`
	Message  string    `json:"message"`
	Delivery string    `json:"delivery"` // queued, sent, failed: ..., summarised, dry-run
	Owner    string    `json:"-"`        // sync key hash
}

// AddAlert records a match and returns its id.
func (s *Store) AddAlert(ctx context.Context, a Alert) (int64, error) {
	res, err := s.db.ExecContext(ctx, `INSERT INTO alerts (at, rule_id, rule_name, hex, reg, callsign, type_code, title, message, delivery, owner)
		VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		a.At.UnixMilli(), a.RuleID, a.RuleName, a.Hex, a.Reg, a.Callsign, a.TypeCode, a.Title, a.Message, a.Delivery, a.Owner)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

// SetDelivery updates how alerts were delivered.
func (s *Store) SetDelivery(ctx context.Context, delivery string, ids ...int64) error {
	for _, id := range ids {
		if _, err := s.db.ExecContext(ctx, `UPDATE alerts SET delivery = ? WHERE id = ?`, delivery, id); err != nil {
			return err
		}
	}
	return nil
}

// OwnedAlerts returns one owner's history newest first, optionally for one rule.
// before (an alert id, 0 for the newest) pages back.
func (s *Store) OwnedAlerts(ctx context.Context, owner, ruleID string, before int64, limit int) ([]Alert, error) {
	return s.alerts(ctx, &owner, ruleID, before, limit)
}

// RecentAlerts returns the newest alerts of every key, for the status page.
func (s *Store) RecentAlerts(ctx context.Context, limit int) ([]Alert, error) {
	return s.alerts(ctx, nil, "", 0, limit)
}

func (s *Store) alerts(ctx context.Context, owner *string, ruleID string, before int64, limit int) ([]Alert, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	q := `SELECT id, at, rule_id, rule_name, hex, reg, callsign, type_code, title, message, delivery FROM alerts WHERE 1 = 1`
	var args []any
	if owner != nil {
		q += ` AND owner = ?`
		args = append(args, *owner)
	}
	if ruleID != "" {
		q += ` AND rule_id = ?`
		args = append(args, ruleID)
	}
	if before > 0 {
		q += ` AND id < ?`
		args = append(args, before)
	}
	q += ` ORDER BY id DESC LIMIT ?`
	args = append(args, limit)
	rows, err := s.db.QueryContext(ctx, q, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Alert{}
	for rows.Next() {
		var a Alert
		var at int64
		if err := rows.Scan(&a.ID, &at, &a.RuleID, &a.RuleName, &a.Hex, &a.Reg, &a.Callsign, &a.TypeCode, &a.Title, &a.Message, &a.Delivery); err != nil {
			return nil, err
		}
		a.At = time.UnixMilli(at)
		out = append(out, a)
	}
	return out, rows.Err()
}

// RuleStats is per-rule history for the rules list.
type RuleStats struct {
	Count int        `json:"count"`
	Last  *time.Time `json:"last,omitempty"`
}

// OwnedStats returns alert counts and last alert time per rule id of one owner.
func (s *Store) OwnedStats(ctx context.Context, owner string) (map[string]RuleStats, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT rule_id, COUNT(*), MAX(at) FROM alerts WHERE owner = ? GROUP BY rule_id`, owner)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]RuleStats{}
	for rows.Next() {
		var id string
		var n int
		var last int64
		if err := rows.Scan(&id, &n, &last); err != nil {
			return nil, err
		}
		t := time.UnixMilli(last)
		out[id] = RuleStats{Count: n, Last: &t}
	}
	return out, rows.Err()
}

// Prune deletes history older than keep.
func (s *Store) Prune(ctx context.Context, keep time.Duration) (int64, error) {
	res, err := s.db.ExecContext(ctx, `DELETE FROM alerts WHERE at < ?`, time.Now().Add(-keep).UnixMilli())
	if err != nil {
		return 0, err
	}
	return res.RowsAffected()
}
