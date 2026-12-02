package se.andynet.skyapp.ui.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import se.andynet.skyapp.data.SavedFilter
import se.andynet.skyapp.data.rules.CondDraft
import se.andynet.skyapp.data.rules.Ctx
import se.andynet.skyapp.data.rules.Draft
import se.andynet.skyapp.data.rules.Drafts
import se.andynet.skyapp.data.rules.FieldKind
import se.andynet.skyapp.data.rules.GroupDraft
import se.andynet.skyapp.data.rules.GroupMode
import se.andynet.skyapp.data.rules.Node
import se.andynet.skyapp.data.rules.Region
import se.andynet.skyapp.data.rules.Geo
import androidx.compose.material3.AlertDialog
import se.andynet.skyapp.data.rules.RuleException
import se.andynet.skyapp.data.rules.RuleText
import se.andynet.skyapp.data.rules.Rules
import se.andynet.skyapp.ui.AppIcons

/** The rule editor for a saved filter. "Make alert" turns it into an alert rule. */
@Composable
fun FilterEditor(initial: SavedFilter, isNew: Boolean, mapVm: MapViewModel, onMakeAlert: (String, Node, Region?) -> Unit) {
    RuleEditor(
        key = initial.id,
        title = if (isNew) "New filter" else "Edit filter",
        initialName = initial.name,
        initialMatch = initial.match,
        isNew = isNew,
        mapVm = mapVm,
        what = "Show aircraft matching",
        onBack = mapVm::closeEditor,
        onDelete = if (isNew) null else ({ mapVm.deleteFilter(initial.id) }),
        initialRegion = initial.region,
        onSave = { name, node, region -> mapVm.saveFilter(initial.copy(name = name, match = node, region = region)) },
        extraActions = { name, node, region ->
            IconButton(onClick = { node?.let { onMakeAlert(name, it, region) } }, enabled = node != null) {
                Icon(painterResource(AppIcons.Bell), "Make an alert from this filter", Modifier.size(20.dp))
            }
        },
    )
}

/**
 * Edits a rule in sky-alert's format: the root group plus one level of subgroups, with every
 * sky-alert field. Shows live how many aircraft on the map match. Used for
 * saved filters and for alerts; [extra] adds fields under the name (e.g. notification settings).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RuleEditor(
    key: String,
    title: String,
    initialName: String,
    initialMatch: Node,
    isNew: Boolean,
    mapVm: MapViewModel,
    what: String,
    onBack: () -> Unit,
    onDelete: (() -> Unit)?,
    onSave: (String, Node, Region?) -> Unit,
    initialRegion: Region? = null,
    saving: Boolean = false,
    message: String? = null,
    extra: @Composable () -> Unit = {},
    /** Extra top-bar actions; get the current name, the rule (null while invalid) and the area. */
    extraActions: @Composable (String, Node?, Region?) -> Unit = { _, _, _ -> },
    /**
     * Ask before saving a rule that matches more than this many aircraft right now (alerts:
     * a half-edited "any" rule would otherwise notify about everything). Null: never ask.
     */
    confirmAbove: Int? = null,
) {
    var confirming by remember(key) { mutableStateOf(false) }
    var name by rememberSaveable(key) { mutableStateOf(initialName) }
    var region by remember(key) { mutableStateOf(initialRegion) }
    var drawing by remember(key) { mutableStateOf(false) }
    val parsed = remember(key) { Drafts.fromNode(initialMatch) }
    var root by remember(key) {
        mutableStateOf(parsed?.takeIf { it.items.isNotEmpty() } ?: GroupDraft(items = listOf(CondDraft())))
    }
    val state by mapVm.state.collectAsStateWithLifecycle()

    val node = remember(root) { Drafts.toNode(root) }
    val error = remember(node) {
        when {
            root.items.isEmpty() -> "Add a condition"
            Rules.validate(node) != null -> "Fix the conditions marked in red"
            else -> null
        }
    }
    val matching = remember(node, region, error, state.aircraft) {
        if (error != null) null else Rules.compileWithRegion(node, region)?.let { m ->
            state.aircraft.count { m(Ctx(it, state.routeOf(it))) }
        }
    }

    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Matches ${matching ?: 0} aircraft right now") },
        text = {
            Text(
                "This alert would fire for ${matching ?: 0} aircraft on the map at once:\n\n" +
                    RuleText.summary(node) + (region?.let { "\nInside: " + Geo.describe(it) } ?: "") +
                    "\n\nSave it anyway?"
            )
        },
        confirmButton = {
            TextButton(onClick = { confirming = false; onSave(name.trim(), node, region) }) { Text("Save anyway") }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep editing") } },
    )
    val canSave = parsed != null || isNew

    if (drawing) {
        AreaEditor(
            initial = region, mapVm = mapVm,
            onDone = { region = it; drawing = false },
            onCancel = { drawing = false },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(AppIcons.Back), "Back") }
                },
                actions = {
                    extraActions(name.trim(), if (canSave && error == null) node else null, region)
                    if (onDelete != null) IconButton(onClick = onDelete, enabled = !saving) {
                        Icon(painterResource(AppIcons.Trash), "Delete", Modifier.size(20.dp))
                    }
                    TextButton(
                        onClick = {
                            val many = confirmAbove != null && (matching ?: 0) > confirmAbove
                            if (many) confirming = true else onSave(name.trim(), node, region)
                        },
                        enabled = canSave && error == null && name.isNotBlank() && !saving,
                    ) { Text(if (saving) "Saving…" else "Save") }
                },
            )
        },
        contentWindowInsets = WindowInsets.statusBars,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            extra()

            // The area: anywhere, or a circle/polygon drawn on a map.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Area", style = MaterialTheme.typography.titleSmall)
                    Text(
                        region?.let { Geo.describe(it) } ?: "Anywhere",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (region != null) TextButton(onClick = { region = null }) { Text("Remove") }
                OutlinedButton(onClick = { drawing = true }) { Text(if (region == null) "Draw on map" else "Edit") }
            }

            if (!canSave) {
                Text(
                    "This rule nests deeper than the app's editor handles. It still works, but can't be edited here.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }

            Text(
                when {
                    error != null -> error
                    matching != null -> "Matches $matching of ${state.aircraft.size} aircraft on the map now"
                    else -> ""
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(what, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                ModeSelector(root.mode) { root = root.copy(mode = it) }
            }

            root.items.forEach { item ->
                when (item) {
                    is CondDraft -> ConditionCard(
                        item,
                        onChange = { c -> root = root.replace(item.id, c) },
                        onRemove = { root = root.copy(items = root.items - item) },
                    )
                    is GroupDraft -> SubgroupCard(
                        item,
                        onChange = { g -> root = root.replace(item.id, g) },
                        onRemove = { root = root.copy(items = root.items - item) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { root = root.copy(items = root.items + CondDraft()) }) { Text("Add condition") }
                OutlinedButton(onClick = {
                    root = root.copy(items = root.items + GroupDraft(mode = GroupMode.ANY, items = listOf(CondDraft())))
                }) { Text("Add group") }
            }

            Text(
                "All: every condition must match. Any: at least one. None: none of them. A group combines its own " +
                    "conditions the same way, e.g. Military AND (Squawk 7700 OR Altitude below 1000). " +
                    "Text compares ignore case; separate several values with commas; * and ? are wildcards.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun GroupDraft.replace(id: Long, with: Draft) = copy(items = items.map { if (it.id == id) with else it })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeSelector(mode: GroupMode, onChange: (GroupMode) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        GroupMode.entries.forEachIndexed { i, m ->
            SegmentedButton(
                selected = mode == m,
                onClick = { onChange(m) },
                shape = SegmentedButtonDefaults.itemShape(i, GroupMode.entries.size),
                icon = {},
            ) { Text(m.title) }
        }
    }
}

@Composable
private fun SubgroupCard(g: GroupDraft, onChange: (GroupDraft) -> Unit, onRemove: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Group", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                ModeSelector(g.mode) { onChange(g.copy(mode = it)) }
                IconButton(onClick = onRemove) { Icon(painterResource(AppIcons.Trash), "Remove group", Modifier.size(18.dp)) }
            }
            g.items.forEach { item ->
                if (item is CondDraft) ConditionCard(
                    item,
                    onChange = { c -> onChange(g.replace(item.id, c)) },
                    onRemove = { onChange(g.copy(items = g.items - item)) },
                )
            }
            TextButton(onClick = { onChange(g.copy(items = g.items + CondDraft())) }) { Text("Add condition") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConditionCard(c: CondDraft, onChange: (CondDraft) -> Unit, onRemove: () -> Unit) {
    val f = c.def
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dropdown(
                    label = "Field",
                    selected = f?.title ?: c.field,
                    options = Rules.FIELDS.map { it.name to it.title },
                    onSelect = { onChange(c.withField(it)) },
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRemove) { Icon(painterResource(AppIcons.Close), "Remove condition", Modifier.size(18.dp)) }
            }
            if (f == null) return@Column
            f.hint.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (f.kind == FieldKind.BOOL) {
                YesNo(c.flag, "Yes", "No") { onChange(c.copy(flag = it)) }
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = c.not, onClick = { onChange(c.copy(not = !c.not)) }, label = { Text("Not") })
                Dropdown(
                    label = "Comparison",
                    selected = RuleText.cmpTitle(f.kind, c.cmp),
                    options = f.cmps.map { it to RuleText.cmpTitle(f.kind, it) },
                    onSelect = { onChange(c.copy(cmp = it, flag = true)) },
                    modifier = Modifier.weight(1f),
                )
            }
            val problem = remember(c) { conditionError(c) }
            val numeric = f.kind == FieldKind.NUMBER
            val unit = when (f.name) { "alt" -> "ft"; "gs" -> "kt"; else -> null }
            when (c.cmp) {
                "exists" -> YesNo(c.flag, "Known", "Unknown") { onChange(c.copy(flag = it)) }
                "between" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ValueField(c.a, "From", numeric, unit, Modifier.weight(1f)) { onChange(c.copy(a = it)) }
                    ValueField(c.b, "To", numeric, unit, Modifier.weight(1f)) { onChange(c.copy(b = it)) }
                }
                else -> ValueField(
                    c.a,
                    when {
                        numeric -> "Value"
                        c.cmp == "regex" -> "Regular expression"
                        else -> "Values, comma-separated"
                    },
                    numeric, unit, Modifier.fillMaxWidth(),
                ) { onChange(c.copy(a = it)) }
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** What's wrong with one condition, in plain words, or null. */
private fun conditionError(c: CondDraft): String? {
    val raw = Rules.validate(Node.all(Drafts.toNode(c))) ?: return null
    val msg = raw.substringAfterLast(": ")
    return when {
        "needs a non-empty value" in msg || "needs a value" in msg -> "Enter a value"
        "needs a number" in msg -> "Enter a number"
        "between needs" in msg -> "Enter both ends of the range"
        "bad regex" in raw || "bad pattern" in raw -> "Not a valid regular expression"
        else -> msg.replaceFirstChar { it.uppercase() }
    }
}

@Composable
private fun ValueField(value: String, label: String, numeric: Boolean, unit: String?, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = modifier,
        suffix = unit?.let { { Text(it) } },
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number)
        else KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun YesNo(value: Boolean, yes: String, no: String, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        listOf(true to yes, false to no).forEachIndexed { i, (v, t) ->
            SegmentedButton(
                selected = value == v, onClick = { onChange(v) },
                shape = SegmentedButtonDefaults.itemShape(i, 2), icon = {},
            ) { Text(t) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dropdown(
    label: String,
    selected: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = modifier) {
        OutlinedTextField(
            value = selected, onValueChange = {}, readOnly = true, singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, title) ->
                DropdownMenuItem(text = { Text(title) }, onClick = { onSelect(value); open = false })
            }
        }
    }
}
