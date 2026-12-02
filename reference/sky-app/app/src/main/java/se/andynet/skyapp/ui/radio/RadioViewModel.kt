package se.andynet.skyapp.ui.radio

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.SettingsRepository
import se.andynet.skyapp.data.airband.AirbandApi
import se.andynet.skyapp.data.airband.LiveSnapshot
import se.andynet.skyapp.data.airband.Mount
import se.andynet.skyapp.data.airband.Transmission
import se.andynet.skyapp.playback.PlayerConnection
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Back-to-back transmissions on one frequency, shown as one row (as airband-hub's web does). */
data class TransmissionGroup(val parts: List<Transmission>) {
    val start: Instant get() = parts.first().start
    val end: Instant get() = parts.last().end
    val freq: String get() = parts.first().freq
    val label: String get() = parts.first().label
    val id: String get() = "${freq}@${start}"
    val durationS: Double get() = Duration.between(start, end).toMillis() / 1000.0
}

data class RadioUiState(
    val snapshot: LiveSnapshot? = null,
    val groups: List<TransmissionGroup> = emptyList(),
    /** Show only this frequency's transmissions; null = all. */
    val filterFreq: String? = null,
    val error: String? = null,
    /** Id of a transmission whose recording is being looked up. */
    val resolving: String? = null,
)

class RadioViewModel(settingsRepo: SettingsRepository, private val player: PlayerConnection) : ViewModel() {

    private val settings: StateFlow<AppSettings> =
        settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    private val api = AirbandApi { settings.value.airbandUrl }

    private val _state = MutableStateFlow(RadioUiState())
    val state: StateFlow<RadioUiState> = _state.asStateFlow()

    /** Polls while the Radio tab is visible (the screen runs this while STARTED). */
    suspend fun runPolling() {
        while (true) {
            try {
                val snap = api.live()
                _state.update { it.copy(snapshot = snap, groups = group(snap.recent), error = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "live failed", e)
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
            }
            delay(POLL_MS)
        }
    }

    fun setFilter(freq: String?) = _state.update { it.copy(filterFreq = if (it.filterFreq == freq) null else freq) }

    fun playLive(mount: Mount) {
        player.playLive(api.streamUrl(mount), mount.path, mount.name ?: "Live ATC", mount.description)
    }

    /** Looks up the recording for [g] and plays it, from 1 s before to 1.5 s after. */
    fun playTransmission(g: TransmissionGroup) {
        viewModelScope.launch {
            _state.update { it.copy(resolving = g.id) }
            try {
                val pos = api.recordingAt(g.start) ?: run {
                    _state.update { it.copy(error = "No recording for that transmission") }; return@launch
                }
                val from = (pos.offsetS - LEAD_S).coerceAtLeast(0.0)
                val lengthMs = ((pos.offsetS - from + g.durationS + TAIL_S) * 1000).toLong()
                player.playRecording(
                    url = api.recordingAudioUrl(pos.path, from),
                    id = g.id,
                    title = shortLabel(g.label),
                    subtitle = TIME.format(g.start) + " · " + formatDuration(g.durationS),
                    durationMs = lengthMs,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "recording lookup failed", e)
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
            } finally {
                _state.update { it.copy(resolving = null) }
            }
        }
    }

    companion object {
        private const val TAG = "RadioViewModel"
        private const val POLL_MS = 5_000L
        /** Transmissions on the same frequency closer than this are one group. */
        private const val GROUP_GAP_S = 5L
        private const val LEAD_S = 1.0
        private const val TAIL_S = 1.5

        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

        /** "SAAB TOWER 118.805" → "SAAB TOWER" (the frequency is shown separately). */
        fun shortLabel(label: String) = label.replace(Regex("""\s+\d{3}\.\d{2,3}$"""), "")

        fun formatDuration(s: Double) = when {
            s < 1 -> "<1 s"
            s < 60 -> "${s.toInt()} s"
            else -> "${(s / 60).toInt()} min ${(s % 60).toInt()} s"
        }

        /** Groups newest-first transmissions; returns groups newest first. */
        fun group(recent: List<Transmission>): List<TransmissionGroup> {
            val out = ArrayList<MutableList<Transmission>>()
            for (t in recent.sortedBy { it.start }) {
                val last = out.lastOrNull()
                if (last != null && last.last().freq == t.freq &&
                    Duration.between(last.last().end, t.start).seconds < GROUP_GAP_S
                ) last += t else out += mutableListOf(t)
            }
            return out.map { TransmissionGroup(it) }.reversed()
        }
    }
}
