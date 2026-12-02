package se.andynet.skyapp.push

import android.util.Log
import kotlinx.coroutines.launch
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import se.andynet.skyapp.SkyApp
import se.andynet.skyapp.data.Http

/** Receives UnifiedPush events from the distributor (the ntfy app) */
class PushServiceImpl : PushService() {
    private val app get() = application as SkyApp

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        Log.i(TAG, "new endpoint (temporary=${endpoint.temporary})")
        app.scope.launch {
            app.settings.setPushEndpoint(endpoint.url, endpoint.pubKeySet?.pubKey, endpoint.pubKeySet?.auth)
            app.push.syncDevice()
        }
    }

    override fun onMessage(message: PushMessage, instance: String) {
        if (!message.decrypted) {
            Log.w(TAG, "push message could not be decrypted, ignored")
            return
        }
        val p = runCatching {
            Http.json.decodeFromString(PushPayload.serializer(), message.content.decodeToString())
        }.getOrElse { Log.w(TAG, "bad push payload", it); return }
        app.scope.launch { AlertNotifications.show(app, p) }
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        Log.w(TAG, "registration failed: $reason")
        app.scope.launch {
            app.settings.setPushError(
                when (reason) {
                    FailedReason.NETWORK -> "No network while registering; will retry"
                    FailedReason.ACTION_REQUIRED -> "The ntfy app needs attention (open it)"
                    FailedReason.VAPID_REQUIRED -> "The push service wants a VAPID key"
                    FailedReason.INTERNAL_ERROR -> "Registration with the ntfy app failed"
                }
            )
        }
    }

    override fun onUnregistered(instance: String) {
        Log.i(TAG, "unregistered by the distributor")
        app.scope.launch {
            app.push.forgetDevice()
            app.settings.setPushEndpoint(null, null, null)
        }
    }

    companion object {
        private const val TAG = "PushService"
    }
}
