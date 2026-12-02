# sky-alert

The alert server for [Sky App](../README.md). It reads your receiver's `aircraft.json` every
second, checks every aircraft against the alert rules saved in the app, and pushes a
notification to the app when one matches, end-to-end encrypted, through
[UnifiedPush](https://unifiedpush.org/).

It runs next to your ADS-B receiver (a Raspberry Pi is plenty) as one small Go binary with an
SQLite database. There are no accounts: the app makes a random **sync key**, and the rules and
devices saved under it belong together. Devices that share a key share their alerts.

## How it works

```
receiver ──aircraft.json──> sky-alert ──Web Push (encrypted)──> ntfy ──> ntfy app ──> Sky App
 (tar1090)        1 s        │  rules, devices, history                 (distributor)
                             └── SQLite
             Sky App ──/api/v1/ (rules, devices, history)──> sky-alert
```

- **Matching** happens on the server, around the clock, so the phone doesn't have to stay
  awake. The rule format and matcher are shared with the app, which runs the same test cases
  (`internal/rules/testdata/match_cases.json`).
- **A notification per rule and aircraft**, kept up to date every 2 minutes while the aircraft
  matches, and marked "Out of range" when it's gone (low priority ones are removed instead).
  Each aircraft notifies once per visit; it can notify again after it has been away for the
  rule's re-arm time.
- **Rate limit**: at most `SKYALERT_MAX_PER_MINUTE` new notifications per key and minute; the
  rest are folded into one summary.
- **Routes** (origin, destination) come from the [adsb.im](https://adsb.im/) route API, batched
  and cached like tar1090 does.

## Running it

You need Docker, a receiver whose `aircraft.json` sky-alert can reach, and a way to make
`/api/v1/` reachable over HTTPS from your phone (a reverse proxy).

```sh
mkdir sky-alert && cd sky-alert
curl -O https://raw.githubusercontent.com/ap-andersson/sky-app/master/server/deploy/compose.yml
curl -o sky-alert.env https://raw.githubusercontent.com/ap-andersson/sky-app/master/server/deploy/sky-alert.env.example
mkdir data            # owned by the uid in compose.yml (1000 by default)
# edit compose.yml (network, port) and sky-alert.env, then:
docker compose up -d
```

The image is multi-arch (amd64, arm64). On first start sky-alert makes a Web Push (VAPID) key
pair in `data/vapid.json`. **Keep `data/` in your backups**: if the key pair is lost, every
registered device stops getting notifications until it registers again.

Open `http://<host>:8000/` on your local network for the status page: feed, sync keys and
devices, delivery, and the latest alerts. It's only served to requests that didn't come
through a reverse proxy.

### Settings

All are environment variables, all optional:

| Variable | Default | |
| --- | --- | --- |
| `SKYALERT_SOURCE_URL` | `http://ultrafeeder/data/aircraft.json` | The receiver's aircraft.json |
| `SKYALERT_POLL_INTERVAL` | `1s` | |
| `SKYALERT_MAX_SEEN` | `60s` | Aircraft not heard from for longer count as gone |
| `SKYALERT_MAX_PER_MINUTE` | `10` | New notifications per key and minute before the rest are summarised |
| `SKYALERT_HISTORY_DAYS` | `90` | How long alert history is kept |
| `SKYALERT_ROUTE_API` | adsb.im | Route lookups by callsign; `off` disables them |
| `SKYALERT_KEY_IDLE_DAYS` | `180` | Delete keys without devices that haven't been used this long (`0`: never) |
| `SKYALERT_DRY_RUN` | `false` | Log notifications instead of sending them |
| `SKYALERT_PUSH` | `true` | `false` turns sending off entirely |
| `SKYALERT_PUSH_CONTACT` | this repo's URL | Contact in the VAPID token (an https URL or `mailto:`) |
| `SKYALERT_ADMIN_VIA_PROXY` | `false` | Serve the status page through a reverse proxy too. Leave it off. |
| `SKYALERT_DATA_DIR` | `/data` | |
| `SKYALERT_LISTEN` | `:8000` | |
| `SKYALERT_LOG_LEVEL` | `info` | |
| `TZ` | UTC | Time zone for "last seen" times |

### The public API

Only `/api/v1/` should be reachable from the internet. The status page has no login, and
sky-alert refuses it to any request carrying proxy headers (`X-Forwarded-For` and similar), as
a second line of defence. With Caddy:

```caddy
alerts.example.com {
    handle /api/v1/* {
        reverse_proxy <host>:8000
    }
    respond 404
}
```

With Traefik, a router with ``rule: "Host(`alerts.example.com`) && PathPrefix(`/api/v1/`)"``
does the same. Anyone who can reach the API can create a sync key, so sky-alert limits it:
100 rules and 10 devices per key, 10 new keys per IP and hour, and 120 requests per IP and
minute.

Then put `https://alerts.example.com` in the app under **Settings → Servers → Alerts**.

### Push: UnifiedPush and ntfy

The app receives notifications through a UnifiedPush **distributor**, usually the
[ntfy](https://ntfy.sh/) Android app. When the app registers, the distributor gives it an
endpoint URL on its push server, and sky-alert posts encrypted messages there. The push server
only ever sees ciphertext.

The public `ntfy.sh` works out of the box. With your own ntfy server, set it as the default
server in the ntfy app (Settings → Default server), so registrations land there. If it uses
`auth-default-access: deny-all`, allow anonymous writes to UnifiedPush topics, and give the
phone's user read access:

```sh
ntfy access everyone 'up*' write-only
ntfy access <phone-user> 'up*' read-only
```

## Development

```sh
go test ./...                      # unit tests, including the shared rule cases
go run ./cmd/sky-alert -once       # poll once and print what the stored rules match
SKYALERT_DATA_DIR=./data SKYALERT_SOURCE_URL=https://<your tar1090>/data/aircraft.json \
  SKYALERT_DRY_RUN=true go run ./cmd/sky-alert
```

The API is described at the top of `internal/api/keyapi.go`. Payloads pushed to the app are
`notify.Payload` (`internal/notify/push.go`).
