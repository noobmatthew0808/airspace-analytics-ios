package store

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"time"
)

// Sync keys and their devices. A sync key is a secret the app makes; only its
// SHA-256 hash (the "owner") is stored, so the database doesn't reveal keys.

// ErrLimit is returned when a key has as many rules or devices as it may have.
var ErrLimit = errors.New("limit reached")

// Owner is the stored form of a sync key.
func Owner(key string) string {
	h := sha256.Sum256([]byte("sky-alert/key/" + key))
	return hex.EncodeToString(h[:])
}

// UseKey records that owner was used now, creating it if new. created tells whether it
// was created by this call.
func (s *Store) UseKey(ctx context.Context, owner, ip string) (created bool, err error) {
	now := time.Now().UnixMilli()
	res, err := s.db.ExecContext(ctx, `INSERT INTO keys (owner, created_at, created_ip, last_used_at) VALUES (?, ?, ?, ?)
		ON CONFLICT(owner) DO NOTHING`, owner, now, ip, now)
	if err != nil {
		return false, err
	}
	if n, _ := res.RowsAffected(); n > 0 {
		return true, nil
	}
	_, err = s.db.ExecContext(ctx, `UPDATE keys SET last_used_at = ? WHERE owner = ?`, now, owner)
	return false, err
}

// KeyExists reports whether owner has been used before.
func (s *Store) KeyExists(ctx context.Context, owner string) (bool, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM keys WHERE owner = ?`, owner).Scan(&n)
	return n > 0, err
}

// KeysCreatedSince counts keys created from ip since t, for the per-IP limit.
func (s *Store) KeysCreatedSince(ctx context.Context, ip string, t time.Time) (int, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM keys WHERE created_ip = ? AND created_at >= ?`, ip, t.UnixMilli()).Scan(&n)
	return n, err
}

// CountKeyRules is how many rules owner has.
func (s *Store) CountKeyRules(ctx context.Context, owner string) (int, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM rules WHERE owner = ?`, owner).Scan(&n)
	return n, err
}

// KeyStats is an overview of sync keys for the status page.
type KeyStats struct {
	Keys    int `json:"keys"`
	Devices int `json:"devices"`
	Rules   int `json:"rules"`
}

// KeyStats counts keys, devices and key rules.
func (s *Store) KeyStats(ctx context.Context) (KeyStats, error) {
	var k KeyStats
	err := s.db.QueryRowContext(ctx, `SELECT (SELECT COUNT(*) FROM keys), (SELECT COUNT(*) FROM devices),
		(SELECT COUNT(*) FROM rules WHERE owner != '')`).Scan(&k.Keys, &k.Devices, &k.Rules)
	return k, err
}

// PruneKeys deletes keys not used for idle that have no devices, with their rules.
func (s *Store) PruneKeys(ctx context.Context, idle time.Duration) (int64, error) {
	cut := time.Now().Add(-idle).UnixMilli()
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	const stale = `SELECT owner FROM keys WHERE last_used_at < ? AND owner NOT IN (SELECT owner FROM devices)`
	if _, err := tx.ExecContext(ctx, `DELETE FROM rules WHERE owner IN (`+stale+`)`, cut); err != nil {
		return 0, err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM alerts WHERE owner IN (`+stale+`)`, cut); err != nil {
		return 0, err
	}
	res, err := tx.ExecContext(ctx, `DELETE FROM keys WHERE owner IN (`+stale+`)`, cut)
	if err != nil {
		return 0, err
	}
	n, _ := res.RowsAffected()
	return n, tx.Commit()
}

// Device is a phone or tablet that gets a key's notifications through UnifiedPush.
type Device struct {
	ID       string    `json:"id"`
	Name     string    `json:"name"`
	Endpoint string    `json:"-"`
	P256dh   string    `json:"-"`
	Auth     string    `json:"-"`
	Created  time.Time `json:"created_at"`
	LastUsed time.Time `json:"last_used_at"`
	Owner    string    `json:"-"`
}

// PutDevice registers a device, or updates the one with the same endpoint (an app
// re-registering, possibly under another key). maxPerKey limits new devices per key.
func (s *Store) PutDevice(ctx context.Context, d Device, maxPerKey int) (Device, error) {
	now := time.Now()
	var existing string
	err := s.db.QueryRowContext(ctx, `SELECT id FROM devices WHERE endpoint = ?`, d.Endpoint).Scan(&existing)
	if err == nil {
		_, err = s.db.ExecContext(ctx, `UPDATE devices SET owner = ?, name = ?, p256dh = ?, auth = ?, last_used_at = ? WHERE id = ?`,
			d.Owner, d.Name, d.P256dh, d.Auth, now.UnixMilli(), existing)
		d.ID = existing
		d.LastUsed = now
		return d, err
	}
	var n int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM devices WHERE owner = ?`, d.Owner).Scan(&n); err != nil {
		return d, err
	}
	if n >= maxPerKey {
		return d, ErrLimit
	}
	b := make([]byte, 9)
	rand.Read(b)
	d.ID = hex.EncodeToString(b)
	d.Created, d.LastUsed = now, now
	_, err = s.db.ExecContext(ctx, `INSERT INTO devices (id, owner, name, endpoint, p256dh, auth, created_at, last_used_at)
		VALUES (?, ?, ?, ?, ?, ?, ?, ?)`, d.ID, d.Owner, d.Name, d.Endpoint, d.P256dh, d.Auth, now.UnixMilli(), now.UnixMilli())
	return d, err
}

// Devices returns owner's devices.
func (s *Store) Devices(ctx context.Context, owner string) ([]Device, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, endpoint, p256dh, auth, created_at, last_used_at FROM devices
		WHERE owner = ? ORDER BY created_at`, owner)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Device{}
	for rows.Next() {
		d := Device{Owner: owner}
		var c, u int64
		if err := rows.Scan(&d.ID, &d.Name, &d.Endpoint, &d.P256dh, &d.Auth, &c, &u); err != nil {
			return nil, err
		}
		d.Created, d.LastUsed = time.UnixMilli(c), time.UnixMilli(u)
		out = append(out, d)
	}
	return out, rows.Err()
}

// DeleteDevice removes one of owner's devices.
func (s *Store) DeleteDevice(ctx context.Context, owner, id string) error {
	res, err := s.db.ExecContext(ctx, `DELETE FROM devices WHERE id = ? AND owner = ?`, id, owner)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// DeleteDeviceByID removes a device whose endpoint is gone (the push service said so).
func (s *Store) DeleteDeviceByID(ctx context.Context, id string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM devices WHERE id = ?`, id)
	return err
}
