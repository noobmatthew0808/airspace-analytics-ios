package se.andynet.skyapp.ui.alerts

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import se.andynet.skyapp.data.PushState
import se.andynet.skyapp.data.alerts.AlertEvent
import se.andynet.skyapp.data.alerts.AlertNotify
import se.andynet.skyapp.data.alerts.AlertRule
import se.andynet.skyapp.data.rules.RuleText
import se.andynet.skyapp.data.rules.Rules
import se.andynet.skyapp.ui.AppIcons
import se.andynet.skyapp.ui.map.MapViewModel
import se.andynet.skyapp.ui.map.RuleEditor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Alerts: rules sky-alert watches on the home server under this device's
 * sync key, whether this device gets the notifications, and what fired recently.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(vm: AlertsViewModel, bottomPadding: Dp, onShowOnMap: (String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val push by vm.push.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Alerts") },
                actions = {
                    TextButton(onClick = { vm.refresh() }, enabled = !state.loading) { Text(if (state.loading) "Loading…" else "Refresh") }
                },
            )
        },
        contentWindowInsets = WindowInsets.statusBars,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DeviceCard(vm, push, state)

            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Rules", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.edit(null) }) { Text("New") }
            }
            if (state.loaded && state.rules.isEmpty()) {
                Text(
                    "No alerts yet. Make one here, from a saved filter (the bell in its editor), or with \"Alert me\" on an aircraft.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.rules.forEach { r -> RuleRow(r, onClick = { vm.edit(r) }, onToggle = { vm.setEnabled(r, it) }) }

            if (state.history.isNotEmpty()) {
                Text("Recent", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                state.history.forEach { e -> EventRow(e, onClick = { if (e.hex.isNotEmpty()) onShowOnMap(e.hex) }) }
            }
            Text(
                "Alerts are watched by sky-alert on the home server, so they work with the app closed. " +
                    "They belong to this device's sync key (Settings → Alerts): use the same key on another device to share them.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeviceCard(vm: AlertsViewModel, push: PushState, state: AlertsUiState) {
    val context = LocalContext.current
    val activity = context as? Activity
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && activity != null) vm.enablePush(activity)
    }
    fun turnOn() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (granted) activity?.let { vm.enablePush(it) } else permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val hasDistributor = remember(push) { vm.hasDistributor() }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(AppIcons.Bell), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text("This device", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp).weight(1f))
            }
            val registered = push.wanted && push.deviceId != null
            Text(
                when {
                    !push.wanted -> "Notifications are off on this device."
                    registered -> "Notifications are on, delivered by the ntfy app."
                    push.error != null -> push.error
                    else -> "Registering with the ntfy app…"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (push.wanted && !registered && push.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (!hasDistributor) {
                Text(
                    "Alerts are delivered through UnifiedPush. Install the ntfy app (its default server, " +
                        "ntfy.sh or your own, carries them), then turn notifications on here.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!push.wanted || (!registered && push.error != null)) {
                    Button(onClick = ::turnOn, enabled = hasDistributor) { Text(if (push.wanted) "Try again" else "Turn on") }
                }
                if (registered) FilledTonalButton(onClick = { vm.sendTest() }) { Text("Send test") }
                if (push.wanted) TextButton(onClick = { vm.disablePush() }) { Text("Turn off") }
            }
            state.testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (state.devices.isNotEmpty()) {
                Text(
                    "Devices on this sync key: " + state.devices.joinToString { d ->
                        d.name.ifEmpty { "Unnamed" } + if (d.id == push.deviceId) " (this one)" else ""
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RuleRow(r: AlertRule, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val error = remember(r.match) { Rules.validate(r.match) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.name.ifBlank { "Unnamed" }, style = MaterialTheme.typography.bodyLarge)
                if (r.notify.priority >= 4) Text(
                    "  HIGH", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                error?.let { "Not valid in the app: $it" } ?: (RuleText.summary(r.match) + (r.region?.let { " · " + se.andynet.skyapp.data.rules.Geo.describe(it) } ?: "")),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            r.stats?.takeIf { it.count > 0 }?.let { s ->
                Text(
                    "${s.count} alert${if (s.count == 1) "" else "s"}" + (s.last?.let { " · last " + when_(it) } ?: ""),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = r.enabled, onCheckedChange = onToggle, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun EventRow(e: AlertEvent, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                e.message.lineSequence().firstOrNull().orEmpty(),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(when_(e.at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp))
    }
}

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dayFmt = DateTimeFormatter.ofPattern("d MMM HH:mm")

/** "14:05" today, else "3 Dec 14:05". */
private fun when_(rfc3339: String): String = runCatching {
    val t = Instant.parse(rfc3339).atZone(ZoneId.systemDefault())
    val today = java.time.LocalDate.now(ZoneId.systemDefault())
    if (t.toLocalDate() == today) t.format(timeFmt) else t.format(dayFmt)
}.getOrDefault("")

/** The rule editor for an alert, with how it notifies. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertEditor(vm: AlertsViewModel, mapVm: MapViewModel) {
    val editing by vm.editing.collectAsStateWithLifecycle()
    val e = editing ?: return
    val r = e.rule
    // A new rule has no id yet; the editor leaves composition when closed, so "new" is enough.
    val key = r.id.ifEmpty { "new" }
    var priority by remember(key) { mutableIntStateOf(r.notify.priority.coerceIn(2, 4)) }
    var transition by remember(key) { mutableStateOf(r.notify.mode == "transition") }
    var rearm by remember(key) { mutableIntStateOf(r.notify.rearmMinutes ?: 30) }

    RuleEditor(
        key = key,
        title = if (e.isNew) "New alert" else "Edit alert",
        initialName = r.name,
        initialMatch = r.match,
        isNew = e.isNew,
        mapVm = mapVm,
        what = "Alert on aircraft matching",
        onBack = vm::closeEditor,
        onDelete = if (e.isNew) null else ({ vm.delete(r.id) }),
        initialRegion = r.region,
        confirmAbove = CONFIRM_ABOVE,
        onSave = { name, node, region ->
            vm.save(r.copy(name = name, match = node, region = region, notify = AlertNotify(
                priority = priority,
                mode = if (transition) "transition" else null,
                rearmMinutes = if (transition) null else rearm,
                cooldownSeconds = r.notify.cooldownSeconds,
            )))
        },
        saving = e.saving,
        message = e.error,
        extra = {
            Text("Priority", style = MaterialTheme.typography.titleSmall)
            Segments(listOf(2 to "Low", 3 to "Default", 4 to "High"), priority) { priority = it }
            Text(
                when (priority) {
                    4 -> "Makes a sound and pops up, also in Do Not Disturb if you allow it for this channel."
                    2 -> "Shown quietly, and removed when the aircraft is gone."
                    else -> "A normal notification."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("When", style = MaterialTheme.typography.titleSmall)
            Segments(listOf(false to "Once per visit", true to "Every time"), transition) { transition = it }
            if (transition) {
                Text(
                    "Notifies each time the aircraft starts matching again (e.g. an emergency squawk set again). At most once a minute.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text("Again after it has been away or not matching for", style = MaterialTheme.typography.bodySmall)
                Segments(listOf(15 to "15 min", 30 to "30 min", 60 to "1 h", 180 to "3 h", 720 to "12 h"), rearm) { rearm = it }
            }
            Spacer(Modifier.height(4.dp))
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Segments(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (v, t) ->
            SegmentedButton(
                selected = v == selected, onClick = { onSelect(v) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size), icon = {},
            ) { Text(t, maxLines = 1) }
        }
    }
}

/** An alert rule matching more aircraft than this right now asks before it's saved. */
private const val CONFIRM_ABOVE = 3
