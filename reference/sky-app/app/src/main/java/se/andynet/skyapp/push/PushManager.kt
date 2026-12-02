package se.andynet.skyapp.push

import android.app.Activity
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.unifiedpush.android.connector.UnifiedPush
import se.andynet.skyapp.data.SettingsRepository
import se.andynet.skyapp.data.alerts.AlertsApi

/**
 * This device's push registration: UnifiedPush through the ntfy app gives an
 * endpoint and Web Push keys, which are registered with sky-alert under the sync key.
 */
class PushManager(
    private val context: Context,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    alertsUrl: () -> String,
) {
    private val api = AlertsApi(alertsUrl)
    private val lock = Mutex()
    /** The last registration sent this run (key, endpoint, keys), so repeats are skipped. */
    private var lastSynced: List<String?>? = null

    /** Whether a UnifiedPush distributor (the ntfy app) is installed. */
    fun hasDistributor(): Boolean = UnifiedPush.getDistributors(context).isNotEmpty()

    /**
     * Turns notifications on for this device: picks the distributor (the system may ask)
     * and registers. The endpoint arrives later in [PushServiceImpl.onNewEndpoint].
     */
    suspend fun enable(activity: Activity) {
        settings.setPushWanted(true)
        settings.setPushError(null)
        settings.ensureSyncKey()
        val vapid = try { api.info().vapidPublicKey } catch (e: CancellationException) { throw e } catch (e: Exception) {
            settings.setPushError("Can't reach the alerts server: ${e.message}"); return
        }
        UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { ok ->
            if (ok) UnifiedPush.register(context, messageForDistributor = "Sky alerts", vapid = vapid)
            else scope.launch { settings.setPushError("Install the ntfy app to get alerts: it delivers them via UnifiedPush") }
        }
    }

    /** Re-registers on app start, so a changed endpoint or a reinstalled ntfy app is noticed. */
    suspend fun refresh() {
        val p = settings.push.first()
        if (!p.wanted || UnifiedPush.getAckDistributor(context) == null) return
        val vapid = runCatching { api.info().vapidPublicKey }.getOrNull()
        UnifiedPush.register(context, messageForDistributor = "Sky alerts", vapid = vapid)
        syncDevice()
    }

    /** Turns notifications off here: removes the device from sky-alert and unregisters. */
    suspend fun disable() {
        settings.setPushWanted(false)
        forgetDevice()
        UnifiedPush.unregister(context)
        settings.setPushEndpoint(null, null, null)
        settings.setPushError(null)
    }

    /** Registers (or moves) this device with sky-alert under the current sync key. */
    suspend fun syncDevice() = lock.withLock {
        val p = settings.push.first()
        if (!p.wanted || p.endpoint == null) {
            Log.d(TAG, "sync skipped: wanted=${p.wanted} endpoint=${p.endpoint != null}"); return@withLock
        }
        if (p.pubKey == null || p.auth == null) {
            settings.setPushError("The ntfy app gave no encryption keys; update it"); return@withLock
        }
        val key = settings.ensureSyncKey()
        val what = listOf(key, p.endpoint, p.pubKey, p.auth)
        if (what == lastSynced && p.deviceId != null && p.registeredKey == key) {
            Log.d(TAG, "sync skipped: already registered"); return@withLock
        }
        try {
            val d = api.putDevice(key, deviceName(), p.endpoint, p.pubKey, p.auth)
            lastSynced = what
            settings.setPushRegistered(d.id, key)
            settings.setPushError(null)
            Log.i(TAG, "device registered with sky-alert")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "device registration failed", e)
            settings.setPushError("Couldn't register with the alerts server: ${e.message}")
        }
    }

    /** Removes this device from sky-alert (best effort). */
    suspend fun forgetDevice() = lock.withLock {
        val p = settings.push.first()
        val id = p.deviceId
        val key = p.registeredKey
        if (id != null && key != null) runCatching { api.deleteDevice(key, id) }
        lastSynced = null
        settings.setPushRegistered(null, null)
    }

    private fun deviceName() = listOfNotNull(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL)
        .distinct().joinToString(" ").take(60)

    companion object {
        private const val TAG = "PushManager"
    }
}
