# Feature parity ledger

This is an initial inventory from both code trees and inspected source, not a completed audit. Statuses: pending, implemented, verified (requires evidence), excluded. All retained entries start pending. Add per-control acceptance tests before implementation and record test results per row; do not remove rows.

| Area | Required behavior | Source | Status |
|---|---|---|---|
| Shell | Floating rounded tab bar, original colours, compact panels, filter indicator, safe areas, light/auto/dark (dark default), keep screen on | Sky FloatingNavBar, Theme, Settings | pending |
| Live | Receiver refresh, position/heading/altitude, ground/MLAT, non-aircraft visibility, counts, stale status, manual recenter and camera persistence | Sky AdsbApi, MapScreen, MapViewModel | pending |
| Icons | Aircraft class silhouettes, correct rotation, icon scale, altitude colour/label, ground/unknown distinction, unknown type list | Sky AircraftIcons, Format, SVG assets and tests | pending |
| Selection | Tap and long press follow, collapsed/expanded aircraft sheet, photo credit, route, all raw fields, alert and past-flight actions | Sky AircraftSheet, photos, routes | pending |
| Trails | Full/recent merge, timestamp ordering, flags/new-leg splits, altitude colours, rolling chunks, trail length, heading projection | Sky AdsbApi, MapLayers, TrailSplitTest | pending |
| Map layers | Apple standard/muted, satellite, hybrid; aviation layer groups/opacity, airports/airspaces/navaids, local key; base-map substitution intentional | Sky LayersSheet, OpenAip, AipMapLayers | pending |
| Filters | Search, recent searches, quick chips, altitude band, military/helicopter/airliner, saved filters, rule editor, geographic polygons, hide/dim, reset | Sky MapFilter, SavedFilter, FilterEditor, AreaEditor, RuleDraft | pending |
| History | Quick search by registration, callsign, hex/type; advanced date/range, pagination, type lists, flight detail/replay, local track, source labelling | Sky HistoryScreen, SkyHistoryApi; local /api/aircraft | pending |
| Alerts | Existing rules CRUD, enabled switches, matching, distance/altitude, per-rule fallback, cooldown/dedup, ntfy testing and links, trigger log; upstream rule/area semantics and shared rule state | Sky AlertsScreen/server rules; local alerts-ui.js/backend/alerts.py | pending |
| Traffic | Today default/UK midnight rollover, visits/aircraft/samples, exact/rolling/all dates, chart drilldown year→month→week/day→hour, zoom out/all years, all 24 hourly labels, partial bars, line/bar and smoothing | frontend/app.js, /api/analytics | pending |
| Traffic filters | Category/type/operator/ICAO, enable/reset, filter availability, breakdowns charts/lists, month/busiest-day ranking | frontend/app.js, /api/filters | pending |
| Patterns | Weekday/hour/month averages, average overlay, year/month activity calendar, blank missing days, drilldown, default current month | frontend/app.js/calendar.js, /api/patterns | pending |
| Exclusions | Combined visits/aircraft/samples, coverage, ranking, average comparison, accept/reject/reset, rejected list, server persistence | app.js, /api/exclusion-coverage, /api/preferences | pending |
| Live ADS-B | Live message/terminal stream, details, real timestamps, raw fields, reconnect and stop on navigation | live-terminal.js, /api/live/terminal, /api/live/details | pending |
| Launcher | Existing stats and feeder shortcuts, icons, editable order/links/secondary links, open external in Safari | app.js, /api/preferences | pending |
| Personal Flights log | Separate from broken Flight Tracker: preserve existing CRUD, search, filters, stats, copy registrations, live status, details, external links | flights-ui.js, /api/flights/records, /api/flights/live | pending |
| API settings | Retain current ADS-B provider settings/checks, keys server-side, budgets, source availability, ntfy config | alerts-ui.js, /api/alerts/* | pending |
| Monitoring | Wi-Fi band/status/switch, Healthchecks, database health/storage, feeder status | /api/monitoring/*, /api/health | pending |
| Database | Whitelisted tables, search, pagination, CSV export, read-only | /api/database/* | pending |
| Updates | Backend check/apply/status/rollback, confirmation and same-origin restrictions; app build separate | /api/update/* | pending |
| Shared settings | Preferences synchronization across app and web without overwriting unrelated keys; local map settings separate | /api/preferences, shared_settings.py | pending |
| ATC | No radio tab, playback, ATC stream or airband server | Sky radio/playback | excluded |
| Flight Tracker | No tracker tab or tracker-specific configuration. ACARS alias resolves to tracker in current website; omit that alias, retain independent ADS-B settings | frontend/app.js, tracker-ui.js | excluded |
| Push | Standalone ntfy delivery, test click-through and persistence; LiveContainer native push limitation | backend/alerts.py | pending |

Historical worldwide coverage and aviation layers are explicit dependencies, not silently dropped. Any functionality without a suitable local data source remains blocked until a local alternative is verified.
