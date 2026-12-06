package mp.android.candelum.hub

import mp.android.candelum.settings.SettingsRepository

class DeviceAccounts(
    private val settings: SettingsRepository,
    private val api: HubApi
) {
    suspend fun issue(deviceId: String): DeviceCredentials {
        val (hub, auth) = session()
        return api.createDevice(hub, auth, deviceId)
    }

    suspend fun revoke(deviceId: String) {
        val (hub, auth) = session()
        return api.removeDevice(hub, auth, deviceId)
    }

    suspend fun listLights(): List<HubDevice> { val (hub, auth) = session(); return api.listDevices(hub, auth) }
    suspend fun listPhones(): List<HubApp> { val (hub, auth) = session(); return api.listApps(hub, auth) }
    suspend fun revokePhone(username: String) { val (hub, auth) = session(); api.removeApp(hub, auth, username) }

    suspend fun revokeThisPhone() {
        val (hub, auth) = session()
        api.removeApp(hub, auth, "me")
        settings.clearPairing()
    }

    private fun session() : Pair<HubEndpoint, Pair<String, String>> {
        val hub = settings.hub.value ?: throw HubException(HubException.Kind.NotPaired)
        val mqtt = settings.mqtt.value
        if (mqtt.username.isBlank()) throw HubException(HubException.Kind.NotPaired)
        return hub to (mqtt.username to mqtt.password)
    }
}