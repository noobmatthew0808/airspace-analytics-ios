# Map UI comparison — original Sky App → iOS

Source reviewed directly: MapScreen.kt, MapLayers.kt, AircraftSheet.kt, Format.kt, FilterSheet.kt, LayersSheet.kt, FloatingNavBar.kt, AppIcons.kt, Theme.kt, MainActivity.kt and IcaoCountry.kt in reference/sky-app.

| Original | Previous iOS | Revised iOS |
|---|---|---|
| Full-bleed map; warning only on connection error | Always-on count/timestamp card | Full-bleed map, small error/filter indicators only |
| Single 44 dp floating layers control | Three top-banner buttons | 44 pt floating layers button |
| No default receiver rings or marker | Large white range circle | No default rings/marker; optional outline rings |
| 64 dp translucent bottom bar, separate Filters item | Solid bar outside map | Floating 64 pt bar on map, separate Filters item |
| Aircraft labels to right, 11 dp text with halo, multiline | Under icon in black box | Right-hand haloed text, FL format |
| Selected aircraft sheet over navigation, handle, header, 3 tiles | Small inset card plus separate generic modal | Unified draggable panel over nav, 36x4 handle, 28 pt title, baro/V/S/speed tiles |
| Expanded 2-column model/country/registration/type etc | Raw metadata rows | Two-column 12 pt radius tiles, route, action buttons and collapsible Position/Speed/Autopilot/Wind/Signal sections |
| Search, saved filters, quick chips, dual altitude range | Form toggles | Search results, saved filters, chips and range slider |
| Android radio tab | Removed | Traffic occupies former radio slot; Live ADS-B under Settings |
| MapLibre base cartography | Apple MapKit | Apple MapKit as requested; map imagery/labels differ |

Local metadata/route/photos depend on available receiver and server data; original global history and openAIP overlay still pending. Photos require explicit loading from their original host in this local-first app. Android screenshots from the earlier conversation were not retrievable; comparison is directly against original source, not a pixel-by-pixel screenshot test. No claim of exact visual parity until the rebuilt app is rendered and compared on device.
