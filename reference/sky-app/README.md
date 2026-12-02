<p align="center">
  <img src="docs/icon.svg" width="96" alt="Sky App icon">
</p>

<h1 align="center">Sky App</h1>

<p align="center">
  An Android app for your own ADS-B receiver: live traffic, airband radio, flight history and alerts.
</p>

<p align="center">
  <a href="https://github.com/ap-andersson/sky-app/actions/workflows/build.yml"><img src="https://github.com/ap-andersson/sky-app/actions/workflows/build.yml/badge.svg" alt="Build"></a>
  <a href="https://github.com/ap-andersson/sky-app/releases/latest"><img src="https://img.shields.io/github/v/release/ap-andersson/sky-app?include_prereleases" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue" alt="License: GPL-3.0-or-later"></a>
</p>

---

> [!NOTE]
> This project is vibe-coded: it was built in conversation with
> [Claude Code](https://claude.com/claude-code), with the owner deciding what to build and
> testing it on a real phone, and Claude writing the code.

Sky App is a native Android client for a small family of self-hosted services around an
ADS-B receiver. It reads the same data as the receiver's tar1090 web page, but is built for
a phone: a full-screen map, one-handed controls and push notifications.

It's a hobby project made for one receiver in Sweden, but every server address can be
changed in Settings, so it works with any tar1090 / ultrafeeder install.

## Features

- **Live map** – aircraft from your receiver, coloured by altitude, with per-type icons,
  trails, labels and a details sheet (photo, route, altitude, speed and everything else
  the receiver knows). Follow an aircraft with a long press.
- **Filters** – quick chips (airliners, military, helicopters, altitude band …), search,
  and saved filters built with a rule editor, optionally limited to an area drawn on the map.
  Filtered aircraft can be hidden or dimmed.
- **Map layers** – several free base maps (OpenFreeMap) and the openAIP aviation layer:
  airspaces, airports, navaids and more, each group on or off, with adjustable opacity.
- **Airband radio** – live streams and recent transmissions from
  [airband-hub](https://github.com/ap-andersson/airband-hub), playing in the background with
  lock-screen controls.
- **History** – search past flights by registration, callsign, hex or type through
  [sky-history](https://github.com/ap-andersson/sky-history), and show a flight's track on the map.
- **Alerts** – rules evaluated around the clock by [sky-alert](server/), the small alert
  server in this repo, delivered as end-to-end encrypted push notifications through
  [UnifiedPush](https://unifiedpush.org/). No account: devices that share a sync key share
  their alerts.

## Install

Download the APK from the [latest release](https://github.com/ap-andersson/sky-app/releases/latest)
and open it on the phone (allow installing from your browser or file manager when asked).

Requires **Android 16** or newer. For alerts, also install the
[ntfy](https://ntfy.sh/) app, which delivers the notifications.

## Servers

The app talks to four services. Their addresses are set in **Settings → Servers**:

| Service | What it's used for |
| --- | --- |
| [tar1090](https://github.com/wiedehopf/tar1090) / [ultrafeeder](https://github.com/sdr-enthusiasts/docker-adsb-ultrafeeder) | Live aircraft, trails and tracks. The openAIP API key is read from its `config.js` (`OpenAIPAPIKey`). |
| [airband-hub](https://github.com/ap-andersson/airband-hub) | Radio streams and recordings |
| [sky-history](https://github.com/ap-andersson/sky-history) | Flight history search |
| [sky-alert](server/) (in this repo) | Alert rules and push notifications |

Everything except the live map is optional: a tab simply shows an error if its service
can't be reached. To run your own alert server, see [server/README.md](server/README.md);
it's a Docker image (`ghcr.io/ap-andersson/sky-alert`) that runs next to your receiver.

## Repository layout

| Path | |
| --- | --- |
| `app/` | The Android app |
| `server/` | sky-alert, the alert server (Go) |
| `tools/icons/` | Generates the aircraft icons |
| `docs/` | README images |

## Building

You need JDK 17 or newer and the Android SDK (Android Studio installs both).

```bash
./gradlew testDebugUnitTest   # unit tests
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

The debug build installs as a separate app ("Sky App dev", `se.andynet.skyapp.debug`), next
to a release install.

### Release builds

`./gradlew assembleRelease` builds a minified release APK. To sign it, put a
`keystore.properties` in the project root (it's git-ignored):

```properties
storeFile=/path/to/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

Without it the release APK is built unsigned.

[GitHub Actions](.github/workflows/build.yml) runs the tests and builds a release APK on every
push; pushing a tag like `v0.2.0` publishes a release with the APK attached.
[A second workflow](.github/workflows/server.yml) tests the server and publishes its image to
ghcr.io: `edge` from master, and the version plus `latest` from tags, so app and server
share version numbers. The APK's signing key comes from these repository secrets:

| Secret | Value |
| --- | --- |
| `SKYAPP_KEYSTORE_BASE64` | The keystore file, base64-encoded (`base64 -w0 release.jks`) |
| `SKYAPP_KEYSTORE_PASSWORD` | Keystore password |
| `SKYAPP_KEY_ALIAS` | Key alias |
| `SKYAPP_KEY_PASSWORD` | Key password |

## Tech

Kotlin and Jetpack Compose (Material 3), [MapLibre Native](https://github.com/maplibre/maplibre-native)
with [OpenFreeMap](https://openfreemap.org/) tiles, OkHttp, kotlinx.serialization, Media3 for
playback, DataStore and the [UnifiedPush connector](https://unifiedpush.org/).
The app's rule matcher is a port of the server's; both run the same test cases
(`server/internal/rules/testdata/match_cases.json`). The server is Go with SQLite
(modernc.org/sqlite, no cgo) and [webpush-go](https://github.com/SherClockHolmes/webpush-go).

The aircraft icons are drawn for this project by `tools/icons/make_icons.py`.

## Credits

- Map data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, tiles by [OpenFreeMap](https://openfreemap.org/)
- Aviation data © [openAIP](https://www.openaip.net/) (CC BY-NC 4.0)
- Routes from the [adsb.im](https://adsb.im/) route API
- Aircraft photos from [planespotters.net](https://www.planespotters.net/), credited on each photo
- UI icons: [Lucide](https://lucide.dev/) (ISC)

## License

Sky App is free software: you can redistribute it and/or modify it under the terms of the
GNU General Public License as published by the Free Software Foundation, either version 3 of
the License, or (at your option) any later version. See [LICENSE](LICENSE).
