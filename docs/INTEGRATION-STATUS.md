# Integration preview status

The iOS project includes the original Android source for audit, a native SwiftUI/MapKit radar, local history and a themed WKWebView integration of the original Airspace Analytics dashboard. ATC/radio and the distinct Flight Tracker are excluded. The personal Flights log is retained.

The original website is not modified. Its pinned fixture is tested separately (346 Python tests plus the original browser and shell checks). The 0.1 compatibility build passed ten native tests and built an unsigned IPA. This is not evidence that the newer integration or the actual iPhone has passed.

## Current integration

- Original local dashboard pages: Traffic (including patterns, calendar, exclusions), Live ADS-B, Alerts, Flights log, server settings, database and launcher. These retain their original JS and server calculations and use a native navigation shell and injected theme, not a full Swift rewrite.
- Native radar: aircraft positions, selection, follow, icons, altitude colouring, layers, trail segments, route labels, quick and advanced filters.
- Local history: receiver archives and the original local database; no silent public SkyHistory calls.
- Existing alerts: original rules through the dashboard; selected aircraft can create a rule through the existing local endpoint.
- Cached-photo metadata: original HTTPS image only on explicit request.
- map-parity branch: camera persistence, rolling history chunk backfill, saved filters, unknown aircraft type listing, visual rule and geographic area editors. These are development changes, not released until build verification.

## Known gaps and release gates

Aviation-specific openAIP overlays, worldwide history, upstream advanced server-side alert rule/area semantics, sync-key server and native background push are not fully implemented. The existing ntfy notifications remain server-side. Apple Maps may need Apple internet services; external links and requested photos use their original hosts. No local data is uploaded to a newly introduced service.

Simulator and isolated fixture checks are not live receiver or LiveContainer checks. On-device validation of LAN networking, layout, every retained dashboard control and mutation, alert delivery, stale/offline behavior and IPA import is required before declaring full parity. Do not replace the original backend or expose its API publicly.
