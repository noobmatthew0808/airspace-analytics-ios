package notify

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"strings"
	"time"

	webpush "github.com/SherClockHolmes/webpush-go"
)

// PushDevice is where one device gets its notifications: a UnifiedPush endpoint (on the
// user's ntfy) and the device's Web Push keys. Messages are end-to-end encrypted (RFC
// 8291), so the push server only sees ciphertext.
type PushDevice struct {
	ID       string
	Endpoint string
	P256dh   string
	Auth     string
}

// Pusher sends notifications to every device of a sync key.
type Pusher struct {
	Devices      func(ctx context.Context, owner string) ([]PushDevice, error)
	Gone         func(ctx context.Context, deviceID string) // the endpoint no longer exists
	VAPIDPublic  string
	VAPIDPrivate string
	Subscriber   string // contact for the VAPID token: an https URL or an e-mail address
	Client       *http.Client
}

// Payload is what the app receives (decrypted). Version 1.
type Payload struct {
	V        int    `json:"v"`
	Kind     string `json:"kind"` // alert, update, delete, summary, test
	ID       string `json:"id"`   // notification id: a later message with the same id replaces it
	Rule     string `json:"rule,omitempty"`
	RuleName string `json:"rule_name,omitempty"`
	Hex      string `json:"hex,omitempty"`
	Type     string `json:"type,omitempty"` // ICAO type code
	Title    string `json:"title,omitempty"`
	Body     string `json:"body,omitempty"`
	Priority int    `json:"prio,omitempty"` // 2 low, 3 default, 4 high
	State    string `json:"state,omitempty"`
	At       int64  `json:"at"` // unix seconds
}

// PayloadOf turns a message into the app's payload.
func PayloadOf(m Message, now time.Time) Payload {
	kind := "alert"
	switch {
	case m.Delete:
		kind = "delete"
	case m.Summary:
		kind = "summary"
	case m.Update:
		kind = "update"
	}
	id := m.SequenceID
	if id == "" {
		id = fmt.Sprintf("sa-%d", now.UnixNano())
	}
	return Payload{V: 1, Kind: kind, ID: id, Rule: m.RuleID, Hex: m.Hex, Type: m.Type, Title: m.Title, Body: m.Message,
		Priority: m.Priority, State: m.State, At: now.Unix()}
}

// recordSize keeps the encrypted body under ntfy's default 4096-byte message limit.
const recordSize = 3072

// Send pushes m to every device of m.Owner. It succeeds if at least one device got it,
// or if the key has no devices.
func (p *Pusher) Send(ctx context.Context, m Message) error {
	return p.SendPayload(ctx, m.Owner, PayloadOf(m, time.Now()))
}

// SendPayload pushes a payload to every device of owner.
func (p *Pusher) SendPayload(ctx context.Context, owner string, pl Payload) error {
	devs, err := p.Devices(ctx, owner)
	if err != nil {
		return err
	}
	if len(devs) == 0 {
		return nil
	}
	body, err := json.Marshal(pl)
	if err != nil {
		return err
	}
	urgency := webpush.UrgencyNormal
	if pl.Priority >= 4 {
		urgency = webpush.UrgencyHigh
	} else if pl.Kind == "update" || pl.Kind == "delete" {
		urgency = webpush.UrgencyLow
	}
	client := p.Client
	if client == nil {
		client = &http.Client{Timeout: 15 * time.Second}
	}
	var errs []error
	ok := 0
	for _, d := range devs {
		resp, err := webpush.SendNotificationWithContext(ctx, body, &webpush.Subscription{
			Endpoint: d.Endpoint, Keys: webpush.Keys{Auth: d.Auth, P256dh: d.P256dh},
		}, &webpush.Options{
			HTTPClient: client, RecordSize: recordSize, Subscriber: p.Subscriber, TTL: 6 * 3600,
			Urgency: urgency, VAPIDPublicKey: p.VAPIDPublic, VAPIDPrivateKey: p.VAPIDPrivate,
		})
		if err != nil {
			slog.Warn("push failed", "device", d.ID, "kind", pl.Kind, "err", err)
			errs = append(errs, fmt.Errorf("device %s: %w", d.ID, err))
			continue
		}
		b, _ := io.ReadAll(io.LimitReader(resp.Body, 300))
		resp.Body.Close()
		if resp.StatusCode/100 == 2 {
			slog.Debug("pushed", "device", d.ID, "kind", pl.Kind, "status", resp.StatusCode)
		} else {
			slog.Warn("push refused", "device", d.ID, "kind", pl.Kind, "status", resp.Status, "body", strings.TrimSpace(string(b)))
		}
		switch {
		case resp.StatusCode == http.StatusNotFound || resp.StatusCode == http.StatusGone:
			slog.Info("push endpoint gone, removing device", "device", d.ID)
			if p.Gone != nil {
				p.Gone(ctx, d.ID)
			}
		case resp.StatusCode/100 != 2:
			errs = append(errs, fmt.Errorf("device %s: %s: %s", d.ID, resp.Status, strings.TrimSpace(string(b))))
		default:
			ok++
		}
	}
	if ok > 0 || len(errs) == 0 {
		return nil
	}
	return errors.Join(errs...)
}
