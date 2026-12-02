package se.andynet.skyapp.data.photos

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import se.andynet.skyapp.data.Http

/**
 * A photo from planespotters.net. Their terms require showing the photographer and linking
 * to [link] wherever the photo is shown.
 */
data class Photo(
    val thumbnailUrl: String,
    val largeUrl: String,
    val link: String,
    val photographer: String,
)

/** Looks up photos by ICAO hex. Results (including "no photo") are cached for the session. */
class Planespotters {
    private val cache = HashMap<String, Photo?>()

    suspend fun photo(hex: String): Photo? {
        val key = hex.lowercase()
        if (key.startsWith("~")) return null
        if (cache.containsKey(key)) return cache[key]
        val o = Http.json.parseToJsonElement(Http.getText("https://api.planespotters.net/pub/photos/hex/$key")).jsonObject
        val p = o["photos"]?.jsonArray?.firstOrNull() as? JsonObject
        val photo = p?.let {
            fun src(k: String) = ((it[k] as? JsonObject)?.get("src") as? JsonPrimitive)?.content
            val thumb = src("thumbnail") ?: return@let null
            Photo(
                thumbnailUrl = thumb,
                largeUrl = src("thumbnail_large") ?: thumb,
                link = (it["link"] as? JsonPrimitive)?.content ?: "https://www.planespotters.net/",
                photographer = (it["photographer"] as? JsonPrimitive)?.content ?: "planespotters.net",
            )
        }
        cache[key] = photo
        return photo
    }
}
