package se.andynet.skyapp.data.alerts

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import se.andynet.skyapp.data.rules.Region
import se.andynet.skyapp.data.Http
import se.andynet.skyapp.data.rules.Node

/** How a rule notifies (sky-alert's `notify`). Priority 2 low, 3 default, 4 high. */
@Serializable
data class AlertNotify(
    val priority: Int = 3,
    /** "sighting" (once per visit, default) or "transition" (every time it starts matching). */
    val mode: String? = null,
    @SerialName("rearm_minutes") val rearmMinutes: Int? = null,
    @SerialName("cooldown_seconds") val cooldownSeconds: Int? = null,
)

@Serializable
data class AlertStats(val count: Int = 0, val last: String? = null)

/** An alert rule of this sync key, as sky-alert stores it. */
@Serializable
data class AlertRule(
    val id: String = "",
    val name: String = "",
    val enabled: Boolean = true,
    val match: Node = Node.all(),
    val notify: AlertNotify = AlertNotify(),
    /** The area the rule is limited to, or null for anywhere. */
    val region: Region? = null,
    val stats: AlertStats? = null,
)

/** What is sent to the server: a rule without its id and stats. */
@Serializable
private data class RuleBody(
    val name: String,
    val enabled: Boolean = true,
    val match: Node,
    val notify: AlertNotify,
    val region: Region? = null,
)

/** One alert that fired (sky-alert's history). [at] is RFC 3339. */
@Serializable
data class AlertEvent(
    val id: Long,
    val at: String,
    @SerialName("rule_id") val ruleId: String = "",
    @SerialName("rule_name") val ruleName: String = "",
    val hex: String = "",
    val reg: String = "",
    val callsign: String = "",
    val type: String = "",
    val title: String = "",
    val message: String = "",
    val delivery: String = "",
)

@Serializable
data class AlertDevice(
    val id: String,
    val name: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("last_used_at") val lastUsedAt: String? = null,
)

@Serializable
data class AlertsInfo(
    val version: Int = 0,
    val push: Boolean = false,
    @SerialName("vapid_public_key") val vapidPublicKey: String? = null,
)

@Serializable
private data class DeviceBody(val name: String, val endpoint: String, val p256dh: String, val auth: String)

/** Client for sky-alert's sync-key API (`/api/v1/`). */
class AlertsApi(private val baseUrl: () -> String) {
    private val json = Http.json

    private fun k(key: String) = "${baseUrl()}/api/v1/k/$key"

    suspend fun info(): AlertsInfo = json.decodeFromString(AlertsInfo.serializer(), Http.send("GET", "${baseUrl()}/api/v1/info"))

    suspend fun rules(key: String): List<AlertRule> =
        json.decodeFromString(ListSerializer(AlertRule.serializer()), Http.send("GET", "${k(key)}/rules"))

    private fun body(r: AlertRule) = json.encodeToString(RuleBody.serializer(), RuleBody(r.name, r.enabled, r.match, r.notify, r.region))

    suspend fun create(key: String, r: AlertRule): AlertRule =
        json.decodeFromString(AlertRule.serializer(), Http.send("POST", "${k(key)}/rules", body(r)))

    suspend fun update(key: String, r: AlertRule): AlertRule =
        json.decodeFromString(AlertRule.serializer(), Http.send("PUT", "${k(key)}/rules/${r.id}", body(r)))

    suspend fun delete(key: String, id: String) { Http.send("DELETE", "${k(key)}/rules/$id") }

    suspend fun history(key: String, limit: Int = 30): List<AlertEvent> =
        json.decodeFromString(ListSerializer(AlertEvent.serializer()), Http.send("GET", "${k(key)}/alerts?limit=$limit"))

    suspend fun devices(key: String): List<AlertDevice> =
        json.decodeFromString(ListSerializer(AlertDevice.serializer()), Http.send("GET", "${k(key)}/devices"))

    suspend fun putDevice(key: String, name: String, endpoint: String, p256dh: String, auth: String): AlertDevice =
        json.decodeFromString(AlertDevice.serializer(),
            Http.send("PUT", "${k(key)}/devices", json.encodeToString(DeviceBody.serializer(), DeviceBody(name, endpoint, p256dh, auth))))

    suspend fun deleteDevice(key: String, id: String) { Http.send("DELETE", "${k(key)}/devices/$id") }

    suspend fun test(key: String) { Http.send("POST", "${k(key)}/test") }
}
