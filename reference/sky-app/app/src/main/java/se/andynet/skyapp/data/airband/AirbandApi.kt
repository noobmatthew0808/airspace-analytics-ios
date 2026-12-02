package se.andynet.skyapp.data.airband

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import se.andynet.skyapp.data.Http
import java.net.URLEncoder
import java.time.Instant

/** A live stream (Icecast-style mount) on the hub, e.g. `/essl.mp3`. */
data class Mount(val path: String, val name: String?, val description: String?, val connected: Boolean)

/** A monitored frequency. [freq] is in MHz as text, e.g. "118.805". */
data class Frequency(val freq: String, val label: String, val txLastHour: Int)

/** One transmission (squelch open to close) on one frequency. */
data class Transmission(val start: Instant, val end: Instant, val freq: String, val label: String, val durationS: Double)

/** What the Radio tab shows: from `/api/live`, polled (no SSE). */
data class LiveSnapshot(
    val time: Instant,
    val title: String?,
    val mounts: List<Mount>,
    val frequencies: List<Frequency>,
    /** Newest first. */
    val recent: List<Transmission>,
)

/** A point in a recording: the hourly file and the offset into it in seconds. */
data class RecordingPosition(val path: String, val offsetS: Double)

/** Client for airband-hub's public read API (no login needed for anything used here). */
class AirbandApi(private val baseUrl: () -> String) {

    suspend fun live(): LiveSnapshot {
        val o = Http.json.parseToJsonElement(Http.getText("${baseUrl()}/api/live")).jsonObject
        return LiveSnapshot(
            time = o.str("time")?.let(::parseTime) ?: Instant.now(),
            title = o.str("title"),
            mounts = o.arr("mounts").mapNotNull { m ->
                val mo = m as? JsonObject ?: return@mapNotNull null
                val info = mo["info"] as? JsonObject
                Mount(
                    path = mo.str("mount") ?: return@mapNotNull null,
                    name = info?.str("name"),
                    description = info?.str("description"),
                    connected = (mo["source_connected"] as? JsonPrimitive)?.content == "true",
                )
            },
            frequencies = o.arr("frequencies").mapNotNull { f ->
                val fo = f as? JsonObject ?: return@mapNotNull null
                Frequency(
                    freq = fo.str("freq") ?: return@mapNotNull null,
                    label = fo.str("label") ?: fo.str("freq")!!,
                    txLastHour = (fo["tx_last_hour"] as? JsonPrimitive)?.intOrNull ?: 0,
                )
            },
            recent = o.arr("recent").mapNotNull { (it as? JsonObject)?.let(::parseTransmission) },
        )
    }

    /** Which recording covers [time], and where in it. Null if there's no recording then. */
    suspend fun recordingAt(time: Instant): RecordingPosition? {
        val o = Http.json.parseToJsonElement(Http.getText("${baseUrl()}/api/recordings/at?time=${enc(time.toString())}")).jsonObject
        val path = (o["recording"] as? JsonObject)?.str("path") ?: return null
        val offset = (o["offset"] as? JsonPrimitive)?.doubleOrNull ?: return null
        return RecordingPosition(path, offset)
    }

    fun streamUrl(mount: Mount) = baseUrl() + mount.path

    /** Recording audio starting at [fromS] seconds into the file (the server cuts at a frame). */
    fun recordingAudioUrl(path: String, fromS: Double) =
        "${baseUrl()}/api/recordings/audio?path=${enc(path)}&from=${"%.2f".format(java.util.Locale.ROOT, fromS)}"

    private fun parseTransmission(o: JsonObject): Transmission? {
        val start = o.str("start")?.let(::parseTime) ?: return null
        val end = o.str("end")?.let(::parseTime) ?: start
        val freq = o.str("freq") ?: return null
        return Transmission(
            start, end, freq,
            label = o.str("label") ?: freq,
            durationS = (o["duration_seconds"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
        )
    }

    private fun parseTime(s: String): Instant? = runCatching { Instant.parse(s) }.getOrNull()
    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.arr(k: String) = (this[k] as? JsonArray).orEmpty()
}
