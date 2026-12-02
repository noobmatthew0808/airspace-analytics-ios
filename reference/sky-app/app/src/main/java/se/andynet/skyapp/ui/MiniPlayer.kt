package se.andynet.skyapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import se.andynet.skyapp.playback.NowPlaying
import se.andynet.skyapp.playback.PlayKind

object MiniPlayerDefaults {
    val Height = 56.dp
    /** Gap between the mini player and the nav bar below it. */
    val Gap = 8.dp
}

/**
 * What's playing, as a pill above the nav bar in the same translucent style. Tap it to open
 * the Radio tab; buttons pause/resume and stop.
 */
@Composable
fun MiniPlayer(
    np: NowPlaying,
    onClick: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.height(MiniPlayerDefaults.Height).clip(RoundedCornerShape(percent = 50)).clickable(onClick = onClick),
        shape = RoundedCornerShape(percent = 50),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = FloatingNavBarDefaults.BackgroundAlpha),
        // contentColorFor() can't match a translucent colour, so set it explicitly.
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(if (np.kind == PlayKind.LIVE) AppIcons.Radio else AppIcons.AudioLines), null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp),
            )
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    (if (np.kind == PlayKind.LIVE) "Live · " else "") + (np.title ?: ""),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val status = when {
                    np.reconnecting -> "Reconnecting…"
                    np.isBuffering -> "Connecting…"
                    !np.wantsToPlay -> "Paused"
                    else -> np.subtitle
                }
                status?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onTogglePlayPause) {
                if (np.wantsToPlay && (np.isBuffering || np.reconnecting)) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                } else {
                    Icon(painterResource(if (np.wantsToPlay) AppIcons.Pause else AppIcons.Play),
                        if (np.wantsToPlay) "Pause" else "Play", Modifier.size(22.dp))
                }
            }
            IconButton(onClick = onStop) { Icon(painterResource(AppIcons.Close), "Stop", Modifier.size(20.dp)) }
        }
    }
}

