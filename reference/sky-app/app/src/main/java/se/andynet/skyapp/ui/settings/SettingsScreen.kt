package se.andynet.skyapp.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.ListItem
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import se.andynet.skyapp.data.UnknownType
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.painterResource
import se.andynet.skyapp.ui.AppIcons
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.runtime.mutableFloatStateOf
import se.andynet.skyapp.data.Defaults
import se.andynet.skyapp.data.LabelField
import se.andynet.skyapp.data.LabelPreset
import kotlin.math.roundToInt
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.SettingsRepository
import se.andynet.skyapp.data.ThemeMode

/** The pages Settings is split into. */
private enum class SettingsPage(val title: String, val summary: String) {
    APPEARANCE("Appearance", "Theme"),
    MAP("Map", "Icons, trails, labels, filtered aircraft"),
    ALERTS("Alerts", "Sync key"),
    SERVERS("Servers", "ADS-B, airband, history and alerts addresses"),
    ABOUT("About", "Version and data sources"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: AppSettings, repo: SettingsRepository, onBack: () -> Unit) {
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    BackHandler(enabled = page != null) { page = null }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page?.title ?: "Settings") },
                navigationIcon = {
                    IconButton(onClick = { if (page != null) page = null else onBack() }) {
                        Icon(painterResource(AppIcons.Back), contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        val p = page
        if (p == null) {
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                for (item in SettingsPage.entries) {
                    ListItem(
                        headlineContent = { Text(item.title) },
                        supportingContent = { Text(item.summary) },
                        trailingContent = { Icon(painterResource(AppIcons.ChevronRight), contentDescription = null) },
                        modifier = Modifier.clickable { page = item },
                    )
                }
            }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (p) {
                SettingsPage.APPEARANCE -> AppearanceSettings(settings, repo)
                SettingsPage.MAP -> MapSettings(settings, repo)
                SettingsPage.ALERTS -> AlertSettings(repo)
                SettingsPage.SERVERS -> ServerSettings(settings, repo)
                SettingsPage.ABOUT -> AboutSettings()
            }
        }
    }
}

@Composable
private fun AppearanceSettings(settings: AppSettings, repo: SettingsRepository) {
    val scope = rememberCoroutineScope()
    Text("Theme", style = MaterialTheme.typography.titleMedium)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        ThemeMode.entries.forEachIndexed { i, mode ->
            SegmentedButton(
                selected = settings.theme == mode,
                onClick = { scope.launch { repo.setTheme(mode) } },
                shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
            ) { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Keep screen on", style = MaterialTheme.typography.bodyMedium)
            Text(
                "The screen stays on while Sky App is open, e.g. on a tablet used as a display",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = settings.keepScreenOn,
            onCheckedChange = { scope.launch { repo.setKeepScreenOn(it) } },
        )
    }
}

@Composable
private fun ServerSettings(settings: AppSettings, repo: SettingsRepository) {
    val scope = rememberCoroutineScope()
    UrlField("ADS-B (tar1090 / ultrafeeder)", settings.adsbUrl) { scope.launch { repo.setAdsbUrl(it) } }
    UrlField("Airband hub", settings.airbandUrl) { scope.launch { repo.setAirbandUrl(it) } }
    UrlField("Sky History", settings.historyUrl) { scope.launch { repo.setHistoryUrl(it) } }
    UrlField("Alerts (sky-alert)", settings.alertsUrl) { scope.launch { repo.setAlertsUrl(it) } }
    TextButton(onClick = { scope.launch { repo.resetUrls() } }) { Text("Reset servers to defaults") }
}

@Composable
private fun AboutSettings() {
    Text("Sky App ${se.andynet.skyapp.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
    Text(
        "Live traffic from your own ADS-B receiver (tar1090), airband audio from airband-hub, " +
            "past flights from Sky History, alerts from sky-alert.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text("Data sources", style = MaterialTheme.typography.titleSmall)
    Text(
        "Map: OpenFreeMap, © OpenStreetMap contributors\n" +
            "Aviation layers: openAIP.net (CC BY-NC 4.0)\n" +
            "Routes: adsb.im\n" +
            "Photos: planespotters.net (credited on each photo)\n" +
            "Icons: Lucide",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MapSettings(settings: AppSettings, repo: SettingsRepository) {
    val scope = rememberCoroutineScope()

    // Sliders keep a local value while dragging and save when released.
    var scale by remember(settings.iconScale) { mutableFloatStateOf(settings.iconScale) }
    Text("Icon size: ${(scale * 100).roundToInt()} %", style = MaterialTheme.typography.bodyMedium)
    Slider(
        value = scale, onValueChange = { scale = it }, valueRange = 0.5f..2f, steps = 14,
        onValueChangeFinished = { scope.launch { repo.setIconScale(scale) } },
    )

    // Fixed steps: off, then every 30 s up to 5 min.
    val step = Defaults.TRAIL_STEP_SECONDS
    val stepCount = Defaults.MAX_TRAIL_SECONDS / step
    var trailStep by remember(settings.trailSeconds) { mutableFloatStateOf((settings.trailSeconds / step).toFloat()) }
    val trailSecs = trailStep.roundToInt() * step
    Text("Trails: ${formatTrail(trailSecs)}", style = MaterialTheme.typography.bodyMedium)
    Slider(
        value = trailStep, onValueChange = { trailStep = it.roundToInt().toFloat() },
        valueRange = 0f..stepCount.toFloat(), steps = stepCount - 1,
        onValueChangeFinished = { scope.launch { repo.setTrailSeconds(trailSecs) } },
    )

    // Heading line for the selected plane: off, 5, 10, 20 … 60 min.
    val headingSteps = Defaults.HEADING_LINE_MINUTES
    var headingIdx by remember(settings.headingLineMinutes) {
        mutableFloatStateOf(headingSteps.indexOf(settings.headingLineMinutes).coerceAtLeast(0).toFloat())
    }
    val headingMin = headingSteps[headingIdx.roundToInt().coerceIn(0, headingSteps.lastIndex)]
    Text(
        "Heading line: " + if (headingMin == 0) "off" else "$headingMin min ahead (selected plane)",
        style = MaterialTheme.typography.bodyMedium,
    )
    Slider(
        value = headingIdx, onValueChange = { headingIdx = it.roundToInt().toFloat() },
        valueRange = 0f..headingSteps.lastIndex.toFloat(), steps = headingSteps.size - 2,
        onValueChangeFinished = { scope.launch { repo.setHeadingLineMinutes(headingMin) } },
    )

    Text("Labels", style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LabelPreset.entries.forEach { p ->
            AssistChip(
                onClick = { scope.launch { repo.setLabelFields(p.fields) } },
                label = { Text(p.title) },
                leadingIcon = if (settings.labelFields == p.fields) {
                    { Icon(painterResource(AppIcons.Check), null, Modifier.size(18.dp)) }
                } else null,
            )
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LabelField.entries.forEach { f ->
            FilterChip(
                selected = f in settings.labelFields,
                onClick = {
                    val next = if (f in settings.labelFields) settings.labelFields - f else settings.labelFields + f
                    scope.launch { repo.setLabelFields(next) }
                },
                label = { Text(f.title) },
            )
        }
    }
    UnknownTypesRow(repo)

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Show ground vehicles and towers", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Things that aren't aircraft: airport vehicles, towers, obstacles (ADS-B category C)",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = settings.showGroundObjects,
            onCheckedChange = { scope.launch { repo.setShowGroundObjects(it) } },
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Dim filtered aircraft", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Aircraft outside the map filter show as faint grey icons instead of being hidden",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = settings.dimFiltered,
            onCheckedChange = { scope.launch { repo.setDimFiltered(it) } },
        )
    }
    Text(
        "Labels show from a regional zoom level and in. The selected aircraft always shows its full recent track.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun formatTrail(secs: Int): String = when {
    secs == 0 -> "off"
    secs < 60 -> "last $secs s"
    secs % 60 == 0 -> "last ${secs / 60} min"
    else -> "last ${secs / 60} min ${secs % 60} s"
}

/**
 * Aircraft types the icon table didn't recognise, with Copy (to paste into a
 * chat so they can be added) and Clear.
 */
@Composable
private fun UnknownTypesRow(repo: SettingsRepository) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val unknown by repo.unknownTypes.collectAsStateWithLifecycle(initialValue = emptyList())
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = unknown.isNotEmpty()) { open = true }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Unrecognised aircraft types (${unknown.size})", style = MaterialTheme.typography.bodyMedium)
            Text(
                if (unknown.isEmpty()) "Types that get a fallback icon are listed here"
                else "Got a fallback icon. Tap to see, copy or clear.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (unknown.isNotEmpty()) Icon(painterResource(AppIcons.ChevronRight), null, Modifier.size(18.dp))
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Unrecognised types") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(unknown, key = { it.type }) { u ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text(u.type, fontFamily = FontFamily.Monospace, modifier = Modifier.width(64.dp))
                            Column(Modifier.weight(1f)) {
                                Text(u.desc ?: "—", style = MaterialTheme.typography.bodyMedium)
                                Text(listOfNotNull(u.category, "${u.count}×").joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm.setPrimaryClip(ClipData.newPlainText("Unrecognised aircraft types", UnknownType.asText(unknown)))
                    open = false
                }) { Text("Copy") }
            },
            dismissButton = {
                TextButton(onClick = { scope.launch { repo.clearUnknownTypes() }; open = false }) { Text("Clear") }
            },
        )
    }
}

/** Edits locally; saves when the keyboard's Done is pressed or focus leaves via Save. */
@Composable
private fun UrlField(label: String, value: String, onSave: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { onSave(text) }),
        trailingIcon = {
            if (text.trim().trimEnd('/') != value) TextButton(onClick = { onSave(text) }) { Text("Save") }
        },
    )
}

/**
 * The sync key: shown, copied, replaced by one from another device, or made
 * anew. A change moves this device's notifications to the new key's alerts.
 */
@Composable
private fun AlertSettings(repo: SettingsRepository) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val app = context.applicationContext as se.andynet.skyapp.SkyApp
    val key by repo.syncKey.collectAsStateWithLifecycle(initialValue = null)
    var editing by remember { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }

    Text("Sync key", style = MaterialTheme.typography.titleMedium)
    Text(
        key ?: "Made when you first use Alerts",
        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge,
    )
    Text(
        "Your alerts belong to this key; there are no accounts. Put the same key on another device (or after a " +
            "reinstall) to share the alerts. Anyone with the key can see and change them, so keep it private.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = {
            key?.let {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Sync key", it))
            }
        }, enabled = key != null) { Text("Copy") }
        TextButton(onClick = { editing = true }) { Text("Use another key") }
        TextButton(onClick = { confirmNew = true }) { Text("New key") }
    }

    fun use(newKey: String) = scope.launch {
        repo.setSyncKey(newKey)
        app.push.syncDevice()
    }

    if (editing) {
        var text by remember { mutableStateOf("") }
        val valid = se.andynet.skyapp.data.SyncKeys.isValid(text)
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Use another sync key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paste the key from your other device. This device then shows and gets that key's alerts.")
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.trim() }, singleLine = true,
                        label = { Text("Sync key") }, isError = text.isNotEmpty() && !valid,
                        supportingText = if (text.isNotEmpty() && !valid) {
                            { Text("22–128 characters: letters, digits, - and _") }
                        } else null,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { use(text); editing = false }, enabled = valid) { Text("Use") } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
    if (confirmNew) {
        AlertDialog(
            onDismissRequest = { confirmNew = false },
            title = { Text("Make a new sync key?") },
            text = { Text("This device switches to a new, empty set of alerts. The old ones stay on the server under the old key; copy it first if you want to go back.") },
            confirmButton = {
                TextButton(onClick = { use(se.andynet.skyapp.data.SyncKeys.generate()); confirmNew = false }) { Text("New key") }
            },
            dismissButton = { TextButton(onClick = { confirmNew = false }) { Text("Cancel") } },
        )
    }
}
