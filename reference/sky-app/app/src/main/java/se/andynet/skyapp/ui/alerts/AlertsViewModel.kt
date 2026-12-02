package se.andynet.skyapp.ui.alerts

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import se.andynet.skyapp.SkyApp
import se.andynet.skyapp.data.PushState
import se.andynet.skyapp.data.alerts.AlertDevice
import se.andynet.skyapp.data.alerts.AlertEvent
import se.andynet.skyapp.data.alerts.AlertRule
import se.andynet.skyapp.data.alerts.AlertsApi
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.rules.Node
import se.andynet.skyapp.data.rules.Region

data class AlertsUiState(
    val rules: List<AlertRule> = emptyList(),
    val history: List<AlertEvent> = emptyList(),
    val devices: List<AlertDevice> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val testResult: String? = null,
)

/** The alert rule open in the editor, and what happens while saving it. */
data class AlertEditing(val rule: AlertRule, val saving: Boolean = false, val error: String? = null) {
    val isNew get() = rule.id.isEmpty()
}

/** Alerts kept by sky-alert under this device's sync key. */
class AlertsViewModel(private val app: SkyApp) : ViewModel() {
    private val api = AlertsApi { app.current.value.alertsUrl }

    val push: StateFlow<PushState> = app.settings.push.stateIn(viewModelScope, SharingStarted.Eagerly, PushState())
    val syncKey: StateFlow<String?> = app.settings.syncKey.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _state = MutableStateFlow(AlertsUiState())
    val state: StateFlow<AlertsUiState> = _state.asStateFlow()

    private val _editing = MutableStateFlow<AlertEditing?>(null)
    val editing: StateFlow<AlertEditing?> = _editing.asStateFlow()

    init {
        // A changed sync key (pasted in Settings) shows that key's alerts.
        viewModelScope.launch { app.settings.syncKey.filterNotNull().distinctUntilChanged().collect { if (_state.value.loaded) refresh() } }
    }

    private suspend fun key() = app.settings.ensureSyncKey()

    fun refresh() = viewModelScope.launch {
        _state.update { it.copy(loading = true, error = null) }
        try {
            val k = key()
            val rules = api.rules(k)
            val history = api.history(k)
            val devices = api.devices(k)
            _state.update { it.copy(rules = rules, history = history, devices = devices, loading = false, loaded = true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = "Can't reach the alerts server: ${e.message}") }
        }
    }

    fun edit(rule: AlertRule?) { _editing.value = AlertEditing(rule ?: AlertRule()) }

    /** A new alert with this rule (from a saved filter). */
    fun newFrom(name: String, match: Node, region: Region? = null) {
        _editing.value = AlertEditing(AlertRule(name = name, match = match, region = region))
    }

    /** A new alert for one aircraft (from the map's aircraft sheet). */
    fun newFor(a: Aircraft) {
        val name = listOfNotNull(a.registration, a.callsign).firstOrNull() ?: a.hex.uppercase()
        val cond = if (a.registration != null) Node(field = "reg", cmp = "eq", value = JsonPrimitive(a.registration))
        else Node(field = "hex", cmp = "eq", value = JsonPrimitive(a.hex.lowercase()))
        _editing.value = AlertEditing(AlertRule(name = name, match = Node.all(cond)))
    }

    fun closeEditor() { _editing.value = null }

    fun save(rule: AlertRule) {
        _editing.update { it?.copy(rule = rule, saving = true, error = null) }
        viewModelScope.launch {
            try {
                val k = key()
                if (rule.id.isEmpty()) api.create(k, rule) else api.update(k, rule)
                _editing.value = null
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _editing.update { it?.copy(saving = false, error = "Not saved: ${e.message}") }
            }
        }
    }

    fun delete(id: String) {
        _editing.update { it?.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                api.delete(key(), id)
                _editing.value = null
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _editing.update { it?.copy(saving = false, error = "Not deleted: ${e.message}") }
            }
        }
    }

    fun setEnabled(rule: AlertRule, on: Boolean) {
        _state.update { s -> s.copy(rules = s.rules.map { if (it.id == rule.id) it.copy(enabled = on) else it }) }
        viewModelScope.launch {
            try {
                api.update(key(), rule.copy(enabled = on))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = "Couldn't switch ${rule.name}: ${e.message}") }
                refresh()
            }
        }
    }

    fun enablePush(activity: Activity) = viewModelScope.launch { app.push.enable(activity) }

    fun disablePush() = viewModelScope.launch { app.push.disable(); refresh() }

    fun hasDistributor() = app.push.hasDistributor()

    fun sendTest() = viewModelScope.launch {
        _state.update { it.copy(testResult = "Sending…") }
        val r = try { api.test(key()); "Sent. It should show up within a few seconds." } catch (e: CancellationException) { throw e } catch (e: Exception) { "Failed: ${e.message}" }
        _state.update { it.copy(testResult = r) }
    }

    fun forgetDevice(d: AlertDevice) = viewModelScope.launch {
        try {
            api.deleteDevice(key(), d.id)
            if (d.id == push.value.deviceId) app.settings.setPushRegistered(null, null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {}
        refresh()
    }
}
