// Command sky-alert is the alert server for sky-app: it watches an ultrafeeder/readsb
// aircraft.json, matches every aircraft against the rules the app's users saved under
// their sync keys, and pushes end-to-end encrypted notifications to their devices
// through UnifiedPush.
//
// Configuration is through environment variables:
//
//	SKYALERT_SOURCE_URL     aircraft.json to poll (default http://ultrafeeder/data/aircraft.json)
//	SKYALERT_POLL_INTERVAL  how often to poll (default 1s)
//	SKYALERT_MAX_SEEN       ignore aircraft not heard from for longer than this (default 60s)
//	SKYALERT_DATA_DIR       writable directory for sky-alert.db and vapid.json (default /data)
//	SKYALERT_LISTEN         address for the API and status page (default :8000)
//	SKYALERT_MAX_PER_MINUTE notifications per key and minute before the rest are summarised (default 10)
//	SKYALERT_HISTORY_DAYS   how long alert history is kept (default 90)
//	SKYALERT_ROUTE_API      route lookups by callsign (default adsb.im's; "off" to disable)
//	SKYALERT_DRY_RUN        true to log notifications instead of sending them
//	SKYALERT_PUSH           false to turn off sending (default true). The VAPID key pair
//	                        is made once and kept in $SKYALERT_DATA_DIR/vapid.json
//	SKYALERT_PUSH_CONTACT   contact in the VAPID token (default the project's GitHub URL)
//	SKYALERT_KEY_IDLE_DAYS  delete sync keys without devices unused this long (default 180, 0 = never)
//	SKYALERT_ADMIN_VIA_PROXY true to serve the status page to requests that came through a
//	                        reverse proxy. Off by default: only /api/v1/ is public.
//	SKYALERT_LOG_LEVEL      debug, info, warn or error (default info)
//
// Flags:
//
//	-once   poll once, print what the stored rules match right now, send nothing
package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"syscall"
	"time"
	_ "time/tzdata" // "last seen" times in local time, also in the distroless image (set TZ)

	"github.com/ap-andersson/sky-app/server/internal/api"
	"github.com/ap-andersson/sky-app/server/internal/monitor"
	"github.com/ap-andersson/sky-app/server/internal/notify"
	"github.com/ap-andersson/sky-app/server/internal/routes"
	"github.com/ap-andersson/sky-app/server/internal/store"

	webpush "github.com/SherClockHolmes/webpush-go"
)

func main() {
	if err := run(); err != nil {
		fmt.Fprintln(os.Stderr, "sky-alert:", err)
		os.Exit(1)
	}
}

func env(key, def string) string {
	if v, ok := os.LookupEnv(key); ok && v != "" {
		return v
	}
	return def
}

func envDuration(key string, def time.Duration) (time.Duration, error) {
	d, err := time.ParseDuration(env(key, def.String()))
	if err != nil || d <= 0 {
		return 0, fmt.Errorf("%s must be a positive duration like 10s", key)
	}
	return d, nil
}

func envInt(key string, def int) (int, error) {
	n, err := strconv.Atoi(env(key, strconv.Itoa(def)))
	if err != nil || n < 0 {
		return 0, fmt.Errorf("%s must be a whole number", key)
	}
	return n, nil
}

// version is set at build time with -ldflags "-X main.version=...".
var version = "dev"

type config struct {
	monitor.Config
	dataDir string
	listen  string

	push          bool
	pushContact   string
	adminViaProxy bool
}

func loadConfig() (*config, error) {
	c := &config{
		dataDir: env("SKYALERT_DATA_DIR", "/data"),
		listen:  env("SKYALERT_LISTEN", ":8000"),
	}
	c.SourceURL = env("SKYALERT_SOURCE_URL", "http://ultrafeeder/data/aircraft.json")
	switch u := env("SKYALERT_ROUTE_API", routes.DefaultURL); u {
	case "", "off", "false":
	default:
		c.Routes = routes.New(u, "sky-alert/"+version)
	}
	var err error
	if c.Poll, err = envDuration("SKYALERT_POLL_INTERVAL", time.Second); err != nil {
		return nil, err
	}
	if c.MaxSeen, err = envDuration("SKYALERT_MAX_SEEN", 60*time.Second); err != nil {
		return nil, err
	}
	if c.MaxPerMinute, err = envInt("SKYALERT_MAX_PER_MINUTE", 10); err != nil {
		return nil, err
	}
	days, err := envInt("SKYALERT_HISTORY_DAYS", 90)
	if err != nil {
		return nil, err
	}
	c.KeepHistory = time.Duration(days) * 24 * time.Hour
	if c.DryRun, err = strconv.ParseBool(env("SKYALERT_DRY_RUN", "false")); err != nil {
		return nil, errors.New("SKYALERT_DRY_RUN must be true or false")
	}
	if c.Routes != nil {
		c.Routes.MaxSeen = c.MaxSeen
	}
	if c.push, err = strconv.ParseBool(env("SKYALERT_PUSH", "true")); err != nil {
		return nil, errors.New("SKYALERT_PUSH must be true or false")
	}
	c.pushContact = env("SKYALERT_PUSH_CONTACT", "https://github.com/ap-andersson/sky-app")
	if c.adminViaProxy, err = strconv.ParseBool(env("SKYALERT_ADMIN_VIA_PROXY", "false")); err != nil {
		return nil, errors.New("SKYALERT_ADMIN_VIA_PROXY must be true or false")
	}
	idle, err := envInt("SKYALERT_KEY_IDLE_DAYS", 180)
	if err != nil {
		return nil, err
	}
	c.KeyIdle = time.Duration(idle) * 24 * time.Hour
	return c, nil
}

func run() error {
	once := flag.Bool("once", false, "poll once, print current matches, send nothing")
	flag.Parse()

	var level slog.Level
	if err := level.UnmarshalText([]byte(env("SKYALERT_LOG_LEVEL", "info"))); err != nil {
		return errors.New("SKYALERT_LOG_LEVEL must be debug, info, warn or error")
	}
	slog.SetDefault(slog.New(slog.NewTextHandler(os.Stderr, &slog.HandlerOptions{Level: level})))

	cfg, err := loadConfig()
	if err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	if err := os.MkdirAll(cfg.dataDir, 0o755); err != nil {
		return err
	}
	st, err := store.Open(filepath.Join(cfg.dataDir, "sky-alert.db"))
	if err != nil {
		return err
	}
	defer st.Close()

	mon := monitor.New(cfg.Config, st)
	if err := mon.LoadRules(ctx); err != nil {
		return err
	}
	if cfg.push {
		pub, priv, err := loadVAPID(filepath.Join(cfg.dataDir, "vapid.json"))
		if err != nil {
			return err
		}
		mon.SetPusher(&notify.Pusher{
			VAPIDPublic: pub, VAPIDPrivate: priv, Subscriber: cfg.pushContact,
			Devices: func(ctx context.Context, owner string) ([]notify.PushDevice, error) {
				ds, err := st.Devices(ctx, owner)
				out := make([]notify.PushDevice, len(ds))
				for i, d := range ds {
					out[i] = notify.PushDevice{ID: d.ID, Endpoint: d.Endpoint, P256dh: d.P256dh, Auth: d.Auth}
				}
				return out, err
			},
			Gone: func(ctx context.Context, id string) {
				if err := st.DeleteDeviceByID(ctx, id); err != nil {
					slog.Error("removing device", "err", err)
				}
			},
		})
	}

	if *once {
		mon.PollOnce(ctx)
		ac := mon.Aircraft()
		n := 0
		for _, a := range ac {
			if len(a.Matches) > 0 {
				n++
				fmt.Printf("%-8s %-9s %-8s %-5s %v\n", a.Hex, a.Reg, a.Callsign, a.Type, a.Matches)
			}
		}
		fmt.Printf("%d aircraft, %d matching\n", len(ac), n)
		return nil
	}

	srv := &http.Server{
		Addr:              cfg.listen,
		Handler:           (&api.Server{Store: st, Monitor: mon, Version: version, AdminViaProxy: cfg.adminViaProxy}).Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}
	go func() {
		<-ctx.Done()
		sctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		srv.Shutdown(sctx)
	}()

	slog.Info("sky-alert started", "version", version, "listen", cfg.listen, "source", cfg.SourceURL,
		"dry_run", cfg.DryRun, "push", cfg.push, "admin_via_proxy", cfg.adminViaProxy)
	monDone := make(chan struct{})
	go func() {
		defer close(monDone)
		mon.Run(ctx)
	}()
	if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		stop()
		<-monDone
		return err
	}
	<-monDone
	slog.Info("stopped")
	return nil
}

// loadVAPID reads the Web Push (VAPID) key pair, making and saving one on first start.
// Keep the file: devices registered with a public key expect messages signed with it.
func loadVAPID(path string) (pub, priv string, err error) {
	var k struct {
		Public  string `json:"public"`
		Private string `json:"private"`
	}
	data, err := os.ReadFile(path)
	switch {
	case err == nil:
		if err := json.Unmarshal(data, &k); err != nil || k.Public == "" || k.Private == "" {
			return "", "", fmt.Errorf("%s: not a VAPID key file", path)
		}
		return k.Public, k.Private, nil
	case !errors.Is(err, os.ErrNotExist):
		return "", "", err
	}
	k.Private, k.Public, err = webpush.GenerateVAPIDKeys()
	if err != nil {
		return "", "", err
	}
	data, _ = json.MarshalIndent(k, "", "  ")
	if err := os.WriteFile(path, data, 0o600); err != nil {
		return "", "", err
	}
	slog.Info("made a new VAPID key pair", "file", path)
	return k.Public, k.Private, nil
}
