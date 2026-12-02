package se.andynet.skyapp.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import se.andynet.skyapp.data.AipCategory
import se.andynet.skyapp.data.AipSettings
import se.andynet.skyapp.data.MapStyle
import kotlin.math.roundToInt

/** Whether the openAIP key could be read from tar1090. */
enum class AipKeyState { LOADING, AVAILABLE, MISSING }

/** Map layers: the base map style, and openAIP on/off, its groups and how strongly it's drawn. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LayersSheet(
    mapStyle: MapStyle,
    onMapStyle: (MapStyle) -> Unit,
    aip: AipSettings,
    keyState: AipKeyState,
    onEnabled: (Boolean) -> Unit,
    onCategories: (Set<AipCategory>) -> Unit,
    /** While dragging: shown on the map, not saved. */
    onOpacityPreview: (Float) -> Unit,
    onOpacity: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    // Kept below the status bar, and compact enough to fit without scrolling: a scrolling
    // sheet fought the sheet's own drag-to-close and twitched instead of following the finger.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Map layers", style = MaterialTheme.typography.titleLarge)

            Text("Map style", style = MaterialTheme.typography.titleMedium)
            // One row, swiped sideways.
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (st in MapStyle.entries) {
                    FilterChip(selected = st == mapStyle, onClick = { onMapStyle(st) }, label = { Text(st.title) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Aviation map (openAIP)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            !aip.enabled -> "Airspaces, airports and navaids"
                            keyState == AipKeyState.MISSING -> "No openAIP API key in your tar1090's config.js"
                            keyState == AipKeyState.LOADING -> "Loading…"
                            else -> "Data © openAIP.net"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (aip.enabled && keyState == AipKeyState.MISSING) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = aip.enabled, onCheckedChange = onEnabled)
            }
            if (!aip.enabled) return@Column

            // Kept locally while dragging, so the map follows the finger without saving each step.
            var opacity by remember(aip.opacity) { mutableFloatStateOf(aip.opacity) }
            Text("Opacity: ${(opacity * 100).roundToInt()} %", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = opacity, valueRange = 0.2f..1f,
                onValueChange = { opacity = it; onOpacityPreview(it) },
                onValueChangeFinished = { onOpacity(opacity) },
            )

            Text("Airspaces", style = MaterialTheme.typography.titleSmall)
            CategoryChips(AipCategory.entries.filter { it.isAirspace }, aip.categories, onCategories)
            Text("Points", style = MaterialTheme.typography.titleSmall)
            CategoryChips(AipCategory.entries.filter { !it.isAirspace }, aip.categories, onCategories)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryChips(list: List<AipCategory>, on: Set<AipCategory>, onChange: (Set<AipCategory>) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (c in list) {
            val selected = c in on
            FilterChip(
                selected = selected,
                onClick = { onChange(if (selected) on - c else on + c) },
                label = { Text(c.title) },
                leadingIcon = {
                    Box(Modifier.size(10.dp).background(Color(android.graphics.Color.parseColor(c.color)), CircleShape))
                },
            )
        }
    }
}
