package se.andynet.skyapp.ui.radio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import se.andynet.skyapp.data.airband.Frequency
import se.andynet.skyapp.data.airband.Mount
import se.andynet.skyapp.playback.NowPlaying
import se.andynet.skyapp.playback.PlayKind
import se.andynet.skyapp.playback.PlaybackService
import se.andynet.skyapp.ui.AppIcons
import java.time.Duration
import java.time.Instant

@Composable
fun RadioScreen(
    vm: RadioViewModel,
    nowPlaying: NowPlaying,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(vm, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.runPolling() }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val snap = state.snapshot

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (snap == null) {
            item {
                Text(
                    state.error?.let { "Can't reach the airband hub: $it" } ?: "Loading…",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@LazyColumn
        }

        items(snap.mounts, key = { "mount:" + it.path }) { m ->
            LiveCard(m, nowPlaying, onPlay = { vm.playLive(m) }, onTogglePlayPause = onTogglePlayPause)
        }

        if (snap.frequencies.isNotEmpty()) {
            item { SectionTitle("Frequencies") }
            items(snap.frequencies, key = { "freq:" + it.freq }) { f ->
                val lastTx = snap.recent.firstOrNull { it.freq == f.freq }
                // "On air" if a transmission ended within the last few seconds of the snapshot.
                val onAir = lastTx != null && Duration.between(lastTx.end, snap.time).seconds < 4
                FrequencyRow(
                    f, onAir = onAir, lastTx = lastTx?.end, now = snap.time,
                    selected = state.filterFreq == f.freq,
                    onClick = { vm.setFilter(f.freq) },
                )
            }
        }

        item {
            SectionTitle(
                "Recent transmissions" +
                    (state.filterFreq?.let { f -> " · " + (snap.frequencies.firstOrNull { it.freq == f }?.let { RadioViewModel.shortLabel(it.label) } ?: f) } ?: "")
            )
        }
        val shown = state.groups.filter { state.filterFreq == null || it.freq == state.filterFreq }
        if (shown.isEmpty()) {
            item { Text("None yet", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
        }
        items(shown, key = { "tx:" + it.id }) { g ->
            val playingThis = nowPlaying.mediaId == PlaybackService.RECORDING_PREFIX + g.id
            TransmissionRow(
                g,
                playing = playingThis && nowPlaying.wantsToPlay,
                loading = state.resolving == g.id || (playingThis && nowPlaying.isBuffering),
                onClick = { if (playingThis) onTogglePlayPause() else vm.playTransmission(g) },
            )
        }
    }
}

@Composable
private fun LiveCard(m: Mount, np: NowPlaying, onPlay: () -> Unit, onTogglePlayPause: () -> Unit) {
    val isThis = np.kind == PlayKind.LIVE && np.mediaId == PlaybackService.LIVE_PREFIX + m.path
    val active = isThis && np.wantsToPlay
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("LIVE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(m.name ?: m.path, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                m.description?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val status = when {
                    !m.connected -> "Receiver offline"
                    isThis && np.reconnecting -> "Connection lost · reconnecting…"
                    isThis && np.isBuffering -> "Connecting…"
                    active -> np.subtitle ?: "Listening"
                    else -> null
                }
                status?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 6.dp))
                }
            }
            FilledIconButton(
                onClick = { if (isThis) onTogglePlayPause() else onPlay() },
                modifier = Modifier.size(64.dp),
                colors = IconButtonDefaults.filledIconButtonColors(),
            ) {
                if (isThis && (np.isBuffering || np.reconnecting)) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp,
                        color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Icon(painterResource(if (active) AppIcons.Pause else AppIcons.Play),
                        contentDescription = if (active) "Pause" else "Play live", modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}

@Composable
private fun FrequencyRow(f: Frequency, onAir: Boolean, lastTx: Instant?, now: Instant, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(10.dp).background(
                    if (onAir) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant, CircleShape,
                )
            )
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(RadioViewModel.shortLabel(f.label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        if (onAir) "On air" else lastTx?.let { "Last " + ago(it, now) },
                        "${f.txLastHour} in the last hour",
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(f.freq, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun TransmissionRow(g: TransmissionGroup, playing: Boolean, loading: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (playing) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                RadioViewModel.TIME.format(g.start), style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace, modifier = Modifier.width(80.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(RadioViewModel.shortLabel(g.label), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    RadioViewModel.formatDuration(g.durationS) + if (g.parts.size > 1) " · ${g.parts.size} calls" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(painterResource(if (playing) AppIcons.Pause else AppIcons.Play), null, Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
    )
}

private fun ago(t: Instant, now: Instant): String {
    val s = Duration.between(t, now).seconds.coerceAtLeast(0)
    return when {
        s < 60 -> "${s}s ago"
        s < 3600 -> "${s / 60} min ago"
        else -> "${s / 3600} h ago"
    }
}
