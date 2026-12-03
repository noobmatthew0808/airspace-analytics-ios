# Map-first milestone — 0.3.0

Reference: user-supplied 01-map, 02-aircraft, 03-aircraft-details and 05-radio screenshots, plus preserved Android source MapScreen.kt, AircraftSheet.kt, MapLayers.kt, Format.kt, FloatingNavBar.kt, MainActivity.kt, AdsbApi.kt and Planespotters.kt. User screenshots were inspected but not committed.

## Visual target

- The Apple map fills the screen behind the status and bottom bars. No persistent count or timestamp, large range circles or receiver label. Small white receiver dot; optional range outlines and layers in Filters (the supplied older screenshot has no persistent layers button).
- 64pt translucent floating navigation, 12pt horizontal/bottom margin, 6pt internal padding, 22pt icons, 11pt labels. Map, Filters, Traffic (instead of Radio), History, Alerts, Settings. Map remains mounted when other tabs cover it. Other pages retain their current functionality and scroll beneath the floating bar.
- Original aircraft silhouette assets, hue-by-altitude, right-side 11pt haloed multiline labels, white selected silhouette outline. 1.6pt regular trails and 3pt selected trails with altitude colour runs and dotted gaps. Rolling chunks are read from the configured local receiver, without publishing a feed.
- One continuous aircraft panel: hidden, collapsed, expanded. 24pt top corners, 36x4pt handle, header tracks drag translation, tap toggles expansion, swipe down collapses or dismisses. Full-screen detail replaces the map visually, rather than presenting a second modal. Same model/registration/country/squawk/category and grouped data; no duplicate ICAO hex tile because screenshot has HEX in header. Past flights switches to History for that aircraft; Alert me opens existing local rule editor.
- Automatic use of photo metadata already cached locally, then image from original HTTPS host with attribution. No new public aircraft-data API. Photo may be absent when receiver database has no cached image. Original Android direct photo lookup is not replicated as a new external service; existing backend route lookups remain unchanged.
- Apple MapKit cannot reproduce the original OpenFreeMap cartography. System font, map attribution and safe areas differ from Android. Aviation-specific overlays remain outstanding.

## Verification

The preceding integration build 47000074253 compiled and passed native tests but failed DashboardIntegrationTests.testOriginalPagesInWebKit. This is not silently marked passing. Full integration workflow remains manually runnable. The map release job specifically runs CoreTests, RuleFixtureTests and a real simulator map selection/drag journey, captures screenshots as artifacts and only packages/publishes if those checks succeed. DEBUG-only fixture uses fixed test records, not real live aircraft; it cannot verify LAN networking or cached photos. Actual iPhone visual parity must be checked before this milestone can be called finished.
