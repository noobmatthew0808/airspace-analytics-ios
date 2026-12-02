# Airspace Analytics iOS

Native iOS port of [Sky App](https://github.com/ap-andersson/sky-app), extended with the existing [Airspace Analytics](https://github.com/noobmatthew0808/airspace-analytics) backend. GPL-3.0-or-later for the derived application; upstream notices retained.

**Status: development, not a completed or device-tested IPA.** No changes to the live server are required for the initial read-only compatibility build.

Local Wi-Fi only, configurable server URLs. Apple MapKit replaces MapLibre; ATC/radio and the separate Flight Tracker are explicitly omitted. The existing personal Flights log is distinct and remains in scope. No cloud database, public API gateway or second receiver.

See [feature parity](docs/PARITY.md), [architecture](docs/ARCHITECTURE.md) and [baseline manifest](reference/baselines.json). The upstream source import is a separate hash-verified step. Release requires successful build and device testing, not just a commit.
