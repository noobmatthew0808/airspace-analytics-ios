package se.andynet.skyapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Size of the floating bar, shared so screens can keep their content clear of it. */
object FloatingNavBarDefaults {
    val Height = 64.dp
    /** Gap between the bar and the system navigation area. */
    val BottomMargin = 12.dp
    /** Extra room above the bar so content doesn't touch it. */
    val ContentGap = 8.dp
    /** Opacity of the floating bars' background (nav bar and mini player). */
    const val BackgroundAlpha = 0.92f

    /** Bottom padding that keeps content clear of the bar (and the system nav bar under it). */
    @Composable
    fun contentPadding(): Dp =
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + BottomMargin + Height + ContentGap
}

/** [dot]: a small accent dot on the icon (e.g. a filter is on). */
data class NavItem(val label: String, @DrawableRes val icon: Int, val dot: Boolean = false)

/** A rounded bar floating above the content, sized to its items and centred by the caller. */
@Composable
fun FloatingNavBar(
    items: List<NavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Items share the screen width (minus side margins) up to their full width, so six fit on
    // a phone and a tablet gets roomier buttons.
    val density = LocalDensity.current
    val screenW = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val itemW = ((screenW - 24.dp - 12.dp - 4.dp * (items.size - 1)) / items.size).coerceIn(48.dp, 84.dp)
    Surface(
        modifier = modifier.height(FloatingNavBarDefaults.Height),
        shape = RoundedCornerShape(percent = 50),
        // Translucent so the map shows through. No shadow: it would show through as a dark smudge.
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = FloatingNavBarDefaults.BackgroundAlpha),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(
            Modifier.padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { i, item ->
                val selected = i == selectedIndex
                val fg = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier
                        .fillMaxHeight()
                        .width(itemW)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable(role = Role.Tab, onClick = { onSelect(i) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box {
                        Icon(painterResource(item.icon), contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
                        if (item.dot) Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 3.dp, y = (-1).dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                    Text(item.label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
                }
            }
        }
    }
}
