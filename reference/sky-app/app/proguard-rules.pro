# Keep rules for the release build (R8).
# The libraries we use (kotlinx.serialization, OkHttp, MapLibre, Media3, UnifiedPush) ship their
# own rules; add app-specific ones here if a release build misbehaves.

# MapLibre's GeoJSON classes are (de)serialised with Gson by reflection; without this the
# aircraft and trail sources stay empty in release builds.
-keep class org.maplibre.geojson.** { *; }
# The native side reads feature properties through Gson's JsonElement classes by name (JNI).
-keep class com.google.gson.** { *; }
-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod
