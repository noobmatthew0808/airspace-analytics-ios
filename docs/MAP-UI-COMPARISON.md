# Map UI comparison — original Sky App → iOS

Source reviewed directly: MapScreen.kt, MapLayers.kt, AircraftSheet.kt, Format.kt, FilterSheet.kt, LayersSheet.kt, FloatingNavBar.kt, AppIcons.kt, Theme.kt, MainActivity.kt and IcaoCountry.kt in reference/sky-app.

| Original | Previous iOS | Revised iOS |
|---|---|---|
| Full-bleed map; warning only on connection error | Always-on count/timestamp card | Full-bleed map, small error/filter indicators only |
| Single 44 dp floating layers control | Three top-banner buttons | 44 pt floating layers button |
| No default receiver rings or marker | Large white range circle | No default rings; small white receiver dot to match the screenshot; optional outline rings |
| 64 dp translucent bottom bar, separate Filters item | Solid bar outside map | Floating 64 pt bar on map, separate Filters item |
| Aircraft labels to right, 11 dp text with halo, multiline | Under icon in black box | Right-hand haloed text, FL format |
| Selected aircraft sheet over navigation, handle, header, 3 tiles | Small inset card plus separate generic modal | Unified draggable panel over nav, 36x4 handle, 28 pt title, baro/V/S/speed tiles |
| Expanded 2-column model/country/registration/type etc | Raw metadata rows | Two-column 12 pt radius tiles, route, action buttons and collapsible Position/Speed/Autopilot/Wind/Signal sections |
| Search, saved filters, quick chips, dual altitude range | Form toggles | Search results, saved filters, chips and range slider |
| Android radio tab | Removed | Traffic occupies former radio slot; Live ADS-B under Settings |
| MapLibre base cartography | Apple MapKit | Apple MapKit as requested; map imagery/labels differ |

Local metadata/route/photos depend on available receiver and server data; original global history and openAIP overlay still pending. Photos require explicit loading from their original host in this local-first app. Original screenshots 01-map.png, 02-aircraft.png and 03-aircraft-details.png were subsequently opened and visually compared. They show the older layout's HEX line above the callsign, detailed right-side map labels with callsign/type, route and flight level/speed, a small white receiver dot, a selected-aircraft white outline, a 120x80 thumbnail and unequal metric tile widths. These details are now mapped into the iOS implementation. The screenshots have not been committed to the public repo. No actual rendered new iOS screenshot has yet been compared side by side. No claim of exact visual parity until the rebuilt app is rendered and compared on device.
