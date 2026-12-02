package se.andynet.skyapp.ui.history

import se.andynet.skyapp.data.history.Flight
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Dates and times in the phone's time zone; flights are filed under UTC dates. */
object HistoryFormat {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)

    fun day(d: LocalDate): String = DAY.format(d)

    fun times(f: Flight): String =
        TIME.format(f.firstSeen.atZone(zone)) + "–" + TIME.format(f.lastSeen.atZone(zone))

    fun duration(d: Duration): String {
        val m = d.toMinutes()
        return if (m < 60) "$m min" else "${m / 60} h ${"%02d".format(m % 60)} min"
    }

    /** "Sat 28 Nov 2026 · 21:49–22:50" (local times). */
    fun dayAndTimes(f: Flight): String = day(f.firstSeen.atZone(zone).toLocalDate()) + " · " + times(f)
}
