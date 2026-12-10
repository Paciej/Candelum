package mp.android.candelum.mqtt

import mp.android.candelum.BuildConfig

data class MqttSettings(
    val host: String = "",
    val port: Int = 1883,
    val username: String = "",
    val password: String = "",
    val caPem: String? = null
) {
    val isConfigured: Boolean get() = host.isNotBlank() && port in 1..65535
}