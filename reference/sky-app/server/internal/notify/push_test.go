package notify

import (
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/ecdh"
	"crypto/hkdf"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	webpush "github.com/SherClockHolmes/webpush-go"
)

// decrypt is the receiving side of RFC 8291 (aes128gcm), as the app's UnifiedPush
// connector does it, to check that what we send can be read.
func decrypt(t *testing.T, body []byte, priv *ecdh.PrivateKey, authSecret []byte) []byte {
	t.Helper()
	salt := body[:16]
	rs := binary.BigEndian.Uint32(body[16:20])
	idlen := int(body[20])
	serverPub, err := ecdh.P256().NewPublicKey(body[21 : 21+idlen])
	if err != nil {
		t.Fatal(err)
	}
	ct := body[21+idlen:]
	if uint32(len(ct)) > rs {
		t.Fatalf("one record expected, got %d bytes for rs %d", len(ct), rs)
	}
	shared, err := priv.ECDH(serverPub)
	if err != nil {
		t.Fatal(err)
	}
	info := append(append([]byte("WebPush: info\x00"), priv.PublicKey().Bytes()...), serverPub.Bytes()...)
	ikm, err := hkdf.Key(sha256.New, shared, authSecret, string(info), 32)
	if err != nil {
		t.Fatal(err)
	}
	cek, _ := hkdf.Key(sha256.New, ikm, salt, "Content-Encoding: aes128gcm\x00", 16)
	nonce, _ := hkdf.Key(sha256.New, ikm, salt, "Content-Encoding: nonce\x00", 12)
	block, _ := aes.NewCipher(cek)
	gcm, _ := cipher.NewGCM(block)
	plain, err := gcm.Open(nil, nonce, ct, nil)
	if err != nil {
		t.Fatalf("decrypt: %v", err)
	}
	// Strip the padding: the last 0x02 delimiter and the zeros after it.
	i := len(plain) - 1
	for i >= 0 && plain[i] == 0 {
		i--
	}
	if i < 0 || plain[i] != 2 {
		t.Fatal("no padding delimiter")
	}
	return plain[:i]
}

func TestPushIsEncryptedAndReadable(t *testing.T) {
	priv, _ := ecdh.P256().GenerateKey(rand.Reader)
	auth := make([]byte, 16)
	io.ReadFull(rand.Reader, auth)
	b64 := base64.RawURLEncoding.EncodeToString

	var got []byte
	var hdr http.Header
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		got, _ = io.ReadAll(r.Body)
		hdr = r.Header
		w.WriteHeader(201)
	}))
	defer srv.Close()

	vpriv, vpub, _ := webpush.GenerateVAPIDKeys()
	p := &Pusher{
		VAPIDPublic: vpub, VAPIDPrivate: vpriv, Subscriber: "https://github.com/ap-andersson/sky-app",
		Devices: func(ctx context.Context, owner string) ([]PushDevice, error) {
			return []PushDevice{{ID: "d1", Endpoint: srv.URL + "/upXYZ", P256dh: b64(priv.PublicKey().Bytes()), Auth: b64(auth)}}, nil
		},
	}
	msg := Message{Owner: "o", Title: "Military: SE-ABC", Message: "C-130 · 800 ft", Priority: 4,
		SequenceID: "sa-0123", Hex: "4ab123", RuleID: "k-1", State: "live"}
	if err := p.Send(context.Background(), msg); err != nil {
		t.Fatal(err)
	}
	if hdr.Get("Content-Encoding") != "aes128gcm" || !strings.HasPrefix(hdr.Get("Authorization"), "vapid t=") || hdr.Get("Urgency") != "high" {
		t.Errorf("headers: %v", hdr)
	}
	if len(got) > 4096 {
		t.Errorf("body %d bytes, over ntfy's 4096 limit", len(got))
	}
	var pl Payload
	if err := json.Unmarshal(decrypt(t, got, priv, auth), &pl); err != nil {
		t.Fatal(err)
	}
	if pl.V != 1 || pl.Kind != "alert" || pl.ID != "sa-0123" || pl.Hex != "4ab123" || pl.Title != msg.Title || pl.Priority != 4 || pl.State != "live" {
		t.Errorf("payload %+v", pl)
	}
}

func TestGoneEndpointRemovesDevice(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(410) }))
	defer srv.Close()
	priv, _ := ecdh.P256().GenerateKey(rand.Reader)
	b64 := base64.RawURLEncoding.EncodeToString
	vpriv, vpub, _ := webpush.GenerateVAPIDKeys()
	var removed string
	p := &Pusher{VAPIDPublic: vpub, VAPIDPrivate: vpriv, Subscriber: "x@example.com",
		Devices: func(ctx context.Context, owner string) ([]PushDevice, error) {
			return []PushDevice{{ID: "d9", Endpoint: srv.URL, P256dh: b64(priv.PublicKey().Bytes()), Auth: b64(make([]byte, 16))}}, nil
		},
		Gone: func(ctx context.Context, id string) { removed = id },
	}
	if err := p.Send(context.Background(), Message{Owner: "o", Title: "t"}); err != nil {
		t.Fatal(err)
	}
	if removed != "d9" {
		t.Errorf("removed %q", removed)
	}
}
