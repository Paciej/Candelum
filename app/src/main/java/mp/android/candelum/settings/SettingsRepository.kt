package mp.android.candelum.settings

import android.content.Context
import androidx.compose.material3.contentColorFor
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mp.android.candelum.hub.HubEndpoint
import mp.android.candelum.mqtt.MqttSettings

data class WifiCredentials(val ssid: String, val password: String)
private val Context.store by preferencesDataStore("candelum_settings")

class SettingsRepository(private val context: Context) {
    private val hostKey = stringPreferencesKey("mqtt_host")
    private val portKey = intPreferencesKey("mqtt_port")
    private val userKey = stringPreferencesKey("mqtt_user")
    private val passKey = stringPreferencesKey("mqtt_password")
    private val hubHostKey = stringPreferencesKey("hub_host")
    private val hubPortKey = intPreferencesKey("hub_api_key")
    private val caKey = stringPreferencesKey("hub_ca")
    private val wifiSsidKey = stringPreferencesKey("wifi_ssid")
    private val wifiPassKey = stringPreferencesKey("wifi_password")

    private val initial: Preferences = runBlocking(Dispatchers.IO) { context.store.data.first() }

    private val _mqtt = MutableStateFlow(readMqtt(initial))
    val mqtt: StateFlow<MqttSettings> = _mqtt

    private val _hub = MutableStateFlow(readHub(initial))
    val hub: StateFlow<HubEndpoint?> = _hub

    private val _wifi = MutableStateFlow(readWifi(initial))
    val wifi: StateFlow<WifiCredentials?> = _wifi
    private fun readMqtt(p: Preferences) = MqttSettings(
        host = p[hostKey].orEmpty(),
        port = p[portKey] ?: 1883,
        username = p[userKey].orEmpty(),
        caPem = p[caKey]
    )

    private fun readHub(p: Preferences): HubEndpoint? {
        val host = p[hubHostKey] ?: return null
        return HubEndpoint(host, p[hubPortKey] ?: 8443, p[caKey])
    }

    private fun readWifi(p: Preferences): WifiCredentials? {
        val ssid = p[wifiSsidKey] ?: return null
        return WifiCredentials(ssid, SecretBox.decrypt(p[wifiPassKey].orEmpty()))
    }

    private suspend fun read(): MqttSettings {
        val p = context.store.data.first()
        return MqttSettings(
            host = p[hostKey].orEmpty(),
            port = p[portKey] ?: 1883,
            username = p[userKey].orEmpty(),
            password = p[passKey].orEmpty(),
        )
    }

    private suspend fun readHub(): HubEndpoint? {
        val p = context.store.data.first()
        val host = p[hubHostKey] ?: return null
        return HubEndpoint(host, p[hubPortKey] ?: 8080)
    }

    suspend fun savePairing(mqtt: MqttSettings, hub: HubEndpoint) {
        context.store.edit {
            it[hostKey] = mqtt.host
            it[portKey] = mqtt.port
            it[userKey] = mqtt.username
            it[passKey] = SecretBox.encrypt(mqtt.password)
            if (mqtt.caPem != null) it[caKey] = mqtt.caPem else it.remove(caKey)
            it[hubHostKey] = hub.host
            it[hubPortKey] = hub.apiPort
        }
        _mqtt.value = mqtt
        _hub.value = hub
    }

    suspend fun clearPairing() {
        context.store.edit {
            listOf(hostKey, portKey, userKey, passKey, hubHostKey, hubPortKey, caKey).forEach { k -> it.remove(k) }
        }
        _mqtt.value = MqttSettings()
        _hub.value = null
    }

    suspend fun saveMqtt(settings: MqttSettings) {
        val clean = settings.copy(host = settings.host.trim(), username = settings.username.trim())
        context.store.edit {
            it[hostKey] = clean.host
            it[portKey] = clean.port
            it[userKey] = clean.username
            it[passKey] = SecretBox.encrypt(clean.password)
            if (clean.caPem != null) it[caKey] = clean.caPem else it.remove(caKey)
        }
        _mqtt.value = clean
    }

    suspend fun saveWifi(ssid: String, password: String) {
        context.store.edit {
            it[wifiSsidKey] = ssid
            it[wifiPassKey] = SecretBox.encrypt(password)
        }
        _wifi.value = WifiCredentials(ssid, password)
    }

    suspend fun forgetWifi() {
        context.store.edit { it.remove(wifiSsidKey); it.remove(wifiPassKey) }
        _wifi.value = null
    }
}