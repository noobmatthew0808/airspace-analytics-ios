# API mapping notes (pinned backend v1.10.66)

All operations run on the existing server, never a second database. Native requests use explicit configured private IPv4 origins; paths below are relative to the proper origin. Do not add hidden remote fallbacks. No live server was reachable in development; contracts are from source, with fixture/device tests required before marking verified.

## Receiver and map

- tar1090 /data/receiver.json: lat, lon, refresh (milliseconds, clamped 500–10000), haveTraces and version.
- /data/aircraft.json: now epoch seconds, aircraft raw dictionaries. Callsign stripping @ and padding; alt_baro is numeric feet or "ground", geometric altitude fallback; track, true_heading, mag_heading fallback; dbFlags bit 1 military, bit 2 interesting; emergency status/squawk; seen_pos under 60 seconds; omit C-category ground objects by default.
- /data/traces/<last-two-hex>/trace_full_<hex>.json and trace_recent_...: timestamp + trace rows [dt,lat,lon,altitude,...,flags at index 6]. Merge full/recent by time; new-leg bit 2; >600s break, >60s dotted connection. Historical local replay /globe_history/YYYY/MM/DD/traces/... depends on server retention.
- /chunks/chunks.json and gzip rolling snapshots: pending support. Never represent current local track as worldwide history.
- /api/live/details: existing metadata enrichment. Inspect exact response and source credits before rendering. /api/live/terminal streams actual receiver messages (not inferred from snapshots).
- OpenAIP overlay is not replaced by Apple Maps POI data; only enable if legitimate local data exists.

## Analytics

GET /api/analytics parameters: metric=flights|aircraft|observations, period=today|yesterday|this_week|this_month|this_year|last_24h|last_7d|last_30d|last_90d|last_365d|rolling|custom|all, bucket=auto|hour|day|week|month|year|weekday|hour_of_day|month_of_year, category/type/airline/icao default all, custom start/end epoch seconds, rolling amount and minutes/hours/days/weeks/months/years.

Returns total, unique_aircraft, estimated_flights, observations, series[{key,label,value,has_data?}], breakdowns by category/type/airline/operator, average, peak, coverage.sample_ratio. Null values are missing averages; has_data=false is missing observation evidence, not proven receiver downtime. UK dates must respect DST. Existing site pads the current-day chart and tracks current UK midnight in frontend, not in the API. Preserve these UI features and drilldown state.

GET /api/filters: types and airlines arrays. GET /api/patterns accepts period/metric/filters and exclude_days comma-separated; returns weekday/hourly series, heatmap[{weekday,hour,value,samples}] and strongest_hour. Serialize requests to avoid the backend's concurrency semaphore rejection. Use server averages, no client approximation.

GET /api/exclusion-coverage supports date and exclude_days. The current combined ranking and decisions are frontend logic; port from frontend/app.js and test against tests/test_suggested_exclusions.cjs. Do not invent a new heuristic. GET /api/preferences gives excluded_days, kept_days, links, revision. POST actions add_day, remove_day, keep_day, review_day and links (revision required). Do not send browser migration action from fresh native installs.

## Alerts

GET /api/alerts returns rules (id,label,field,pattern,max_km,min_ft,max_ft,enabled,use_flyitaly,network_only,min_rssi,active), events (id,rule_id,rule_label,hex,callsign,registration,aircraft_type,distance_km,altitude_ft,created,delivery,source), ntfy, receiver, receiver_settings and provider status/usage. POST /api/alerts/rule with full rule; optional id for edit, field/type, pattern, label, distance, min/max altitude, enabled, backup_apis. Preserve fields on toggles; existing backend clears occupancy on edits. POST /api/alerts/delete {id} only after confirmation. POST /api/alerts/ntfy saves server/topic and optional token; omit token to preserve it. POST /api/alerts/test {} sends a real test only on explicit tap. Provider keys and test endpoints remain server-side; no API keys bundled. The Sky App rule engine also has polygon/general predicates; mapping to the current simpler schema is not parity, so a separately reviewed extension is required if native advanced alert rules are added.

## Other endpoints

- /api/overview and /api/health: current summaries, sample age, database health.
- /api/aircraft?q=&limit=60 and /api/aircraft/<hex>: search and aircraft, sightings (250 max), days (120 max). Local advanced searches/pagination/full historical track need more than the existing API; do not claim global parity.
- /api/database/tables, /api/database/rows?table=&page=&limit=&q=, /api/database/export: whitelisted read-only, server escapes spreadsheet formulas.
- /api/monitoring/network, /api/monitoring/healthchecks: status. Wi-Fi write requires trusted literal host, matching Origin and X-Airspace-Wifi: 1. Never weaken these requirements.
- /api/update/check, /api/update/status and existing apply/rollback requests: server control, not IPA updates. Explicit confirmation required; retain exact updater protections.
- /api/flights/records and /api/flights/live: existing personal Flights log remains in scope; distinct /api/tracker and tracker-specific settings are excluded.
- /api/preferences links revision check preserves concurrent edits. External feeder URLs should open only on deliberate tap; no background public probing from the phone.

## Acceptance evidence

Each native page must be compared against the pinned UI and exercised with a local fixture, then on the actual phone. Backend baseline tests do not prove native UI parity. The import hash check proves source preservation only. The compatibility build is not the finished app.
