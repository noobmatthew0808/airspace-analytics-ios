package se.andynet.skyapp.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import okhttp3.Request
import se.andynet.skyapp.MainActivity
import se.andynet.skyapp.R
import se.andynet.skyapp.data.Http
import se.andynet.skyapp.data.photos.Planespotters
import se.andynet.skyapp.ui.map.AircraftIcons

/** What sky-alert pushes (its `notify.Payload`, version 1), after the connector decrypted it. */
@Serializable
data class PushPayload(
    val v: Int = 1,
    /** alert, update, delete, summary or test. */
    val kind: String = "alert",
    /** Notification id: a later message with the same id replaces (or deletes) it. */
    val id: String = "",
    val rule: String? = null,
    val hex: String? = null,
    val title: String = "",
    val body: String = "",
    val prio: Int = 3,
    /** live, gone or unmatched. */
    val state: String? = null,
    val at: Long = 0,
    val type: String? = null,
)

/**
 * Shows sky-alert's pushes as the app's own notifications: one per rule and
 * aircraft, updated in place while it's in range, tapping opens the map on the aircraft.
 */
object AlertNotifications {
    const val EXTRA_FOCUS_HEX = "se.andynet.skyapp.FOCUS_HEX"

    private const val CH_HIGH = "alerts_high"
    private const val CH_DEFAULT = "alerts"
    private const val CH_LOW = "alerts_low"
    private const val GROUP = "alerts"

    private val planespotters = Planespotters()

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(listOf(
            NotificationChannel(CH_HIGH, "Alerts: high priority", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Alert rules set to high priority, e.g. emergencies"
            },
            NotificationChannel(CH_DEFAULT, "Alerts", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CH_LOW, "Alerts: low priority", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown quietly; removed when the aircraft is gone"
            },
        ))
    }

    suspend fun show(context: Context, p: PushPayload) {
        val nm = NotificationManagerCompat.from(context)
        val tag = p.id.ifEmpty { "sa-${p.at}" }
        if (p.kind == "delete") {
            nm.cancel(tag, 0)
            return
        }
        // An update only refreshes a notification that's still showing: once it has been
        // swiped away or tapped, new numbers for the same visit mustn't bring it back.
        if (p.kind == "update" && !isShowing(context, tag)) return
        val channel = when {
            p.prio >= 4 -> CH_HIGH
            p.prio <= 2 -> CH_LOW
            else -> CH_DEFAULT
        }
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            p.hex?.let { putExtra(EXTRA_FOCUS_HEX, it) }
        }
        val pi = PendingIntent.getActivity(context, tag.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val icon = p.hex?.let { AircraftIcons.classify(p.type, null).cls.drawable } ?: R.drawable.ac_jet_narrow
        val b = NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon)
            .setContentTitle(p.title)
            .setContentText(p.body.lineSequence().firstOrNull())
            .setStyle(NotificationCompat.BigTextStyle().bigText(p.body))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            // Updates (new numbers, out of range) replace the notification without a sound.
            .setOnlyAlertOnce(true)
            .setSilent(p.kind == "update")
        if (p.at > 0) b.setWhen(p.at * 1000).setShowWhen(true)
        if (p.kind == "alert" || p.kind == "update") p.hex?.let { hex -> photo(hex)?.let { b.setLargeIcon(it) } }
        if (p.state == "gone" || p.state == "unmatched") b.setColorized(false)
        try {
            nm.notify(tag, 0, b.build())
        } catch (_: SecurityException) {
            // Notifications not allowed: the Alerts screen shows that and asks again.
        }
    }

    private fun isShowing(context: Context, tag: String): Boolean =
        context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.tag == tag && it.id == 0 }

    /** The aircraft's photo as a small bitmap, if planespotters has one (cached per run). */
    private suspend fun photo(hex: String): Bitmap? = withTimeoutOrNull(5000) {
        runCatching {
            val url = planespotters.photo(hex)?.thumbnailUrl ?: return@runCatching null
            withContext(Dispatchers.IO) {
                Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (r.isSuccessful) BitmapFactory.decodeStream(r.body.byteStream()) else null
                }
            }
        }.getOrNull()
    }
}
