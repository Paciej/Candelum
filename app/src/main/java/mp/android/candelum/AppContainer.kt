package mp.android.candelum

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import mp.android.candelum.ble.BleScanner
import mp.android.candelum.home.HomeRepository
import mp.android.candelum.hub.DeviceAccounts
import mp.android.candelum.hub.HubApi
import mp.android.candelum.hub.HubDiscovery
import mp.android.candelum.mqtt.CandelumTopics
import mp.android.candelum.mqtt.MqttConnection
import mp.android.candelum.settings.SettingsRepository

class AppContainer(context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(context)
    private val connection = MqttConnection(
        settingsProvider = { settings.mqtt.value },
        subscribeFilters = CandelumTopics.SUBSCRIPTIONS + HomeRepository.LAYOUT_TOPIC
    )

    val home = HomeRepository(connection, appScope)
    val scope: CoroutineScope get() = appScope
    val hubApi = HubApi()
    val hubDiscovery = HubDiscovery(context.applicationContext)
    val deviceAccounts = DeviceAccounts(settings, hubApi)
    val bleScanner = BleScanner(context.applicationContext)
}