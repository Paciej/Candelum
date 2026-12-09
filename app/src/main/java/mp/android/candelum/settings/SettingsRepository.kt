package mp.android.candelum.settings

import android.content.Context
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

private val Context.store by preferencesDataStore("candelum_settings")

class SettingsRepository(private val context: Context) {
    private val hostKey = stringPreferencesKey("mqtt_host")
    private val portKey = intPreferencesKey("mqtt_port")
    private val userKey = stringPreferencesKey("mqtt_user")
    private val passKey = stringPreferencesKey("mqtt_password")
    private val hubHostKey = stringPreferencesKey("hub_host")
    private val hubPortKey = intPreferencesKey("hub_api_key")

    private val _hub = MutableStateFlow(runBlocking(Dispatchers.IO) { readHub() })
    val hub: StateFlow<HubEndpoint?> = _hub
    private val _mqtt = MutableStateFlow(runBlocking(Dispatchers.IO) { read() })
    val mqtt: StateFlow<MqttSettings> = _mqtt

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
            it[passKey] = mqtt.password
            it[hubHostKey] = hub.host
            it[hubPortKey] = hub.apiPort
        }
        _mqtt.value = mqtt
        _hub.value = hub
    }

    suspend fun clearPairing() {
        context.store.edit {
            it.remove(hostKey); it.remove(portKey); it.remove(userKey); it.remove(passKey)
            it.remove(hubHostKey); it.remove(hubPortKey)
        }
        _mqtt.value = MqttSettings()
        _hub.value = null
    }

    suspend fun saveMqtt(settings: MqttSettings) {
        context.store.edit {
            it[hostKey] = settings.host.trim()
            it[portKey] = settings.port
            it[userKey] = settings.username.trim()
            it[passKey] = settings.password
            it[hubHostKey] = settings.host.trim()
        }
        _mqtt.value = settings.copy(host = settings.host.trim(), username = settings.username.trim())
    }
}