package mp.android.candelum.settings

import android.content.Context
import androidx.compose.material3.contentColorFor
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mp.android.candelum.mqtt.MqttSettings

private val Context.store by preferencesDataStore("candelum_settings")

class SettingsRepository(private val context: Context) {
    private val hostKey = stringPreferencesKey("mqtt_host")
    private val portKey = intPreferencesKey("mqtt_port")
    private val userKey = stringPreferencesKey("mqtt_user")
    private val passKey = stringPreferencesKey("mqtt_password")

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

    suspend fun saveMqtt(settings: MqttSettings) {
        context.store.edit {
            it[hostKey] = settings.host.trim()
            it[portKey] = settings.port
            it[userKey] = settings.username.trim()
            it[passKey] = settings.password
        }
        _mqtt.value = settings.copy(host = settings.host.trim(), username = settings.username.trim())
    }
}