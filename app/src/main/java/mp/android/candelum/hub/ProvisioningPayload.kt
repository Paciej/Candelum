package mp.android.candelum.hub

import org.json.JSONObject

data class ProvisioningPayload(
    val ssid: String,
    val wifiPassword: String,
    val host: String,
    val port: Int,
    val user: String,
    val mqttPassword: String,
) {
    // The firmware rejects the payload unless every field is filled in.
    val isComplete: Boolean
        get() = ssid.isNotBlank() && wifiPassword.isNotBlank() && host.isNotBlank() &&
                port in 1..65535 && user.isNotBlank() && mqttPassword.isNotBlank()

    fun toJson(): String = JSONObject()
        .put("ssid", ssid)
        .put("wpass", wifiPassword)
        .put("host", host)
        .put("port", port)
        .put("user", user)
        .put("mpass", mqttPassword)
        .toString()

    companion object {
        fun from(ssid: String, wifiPassword: String, creds: DeviceCredentials) =
            ProvisioningPayload(ssid, wifiPassword, creds.host, creds.port, creds.username, creds.password)
    }
}