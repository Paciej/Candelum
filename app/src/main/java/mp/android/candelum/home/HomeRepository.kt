package mp.android.candelum.home

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mp.android.candelum.ble.BleLightManager
import mp.android.candelum.light.Light
import mp.android.candelum.light.LightCommand
import mp.android.candelum.light.LightTarget
import mp.android.candelum.light.RgbColor
import mp.android.candelum.mqtt.CandelumProtocol
import mp.android.candelum.mqtt.CandelumTopics
import mp.android.candelum.mqtt.ConnectionStatus
import mp.android.candelum.mqtt.DeviceEvent
import mp.android.candelum.mqtt.IncomingMessage
import mp.android.candelum.mqtt.MqttConnection
import mp.android.candelum.settings.SettingsRepository
import java.util.UUID

class HomeRepository(
    private val mqtt: MqttConnection,
    private val ble: BleLightManager,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val rawLights = MutableStateFlow<Map<String, Light>>(emptyMap())

    private val _layout = MutableStateFlow(settings.cachedLayout())
    val layout: StateFlow<HomeLayout> = _layout

    val lights: StateFlow<Map<String, Light>> =
        combine(rawLights, ble.reachable, _layout) { raw, bleIds, layout ->
            val layoutNames = layout.devices.associate { it.id to it.name }
            val merged = raw.mapValues { (id, l) ->
                if (id in bleIds) l.copy(online = true, viaBle = true) else l.copy(viaBle = false)
            } + (bleIds - raw.keys).associateWith { Light(id = it, online = true, viaBle = true) }

            val withLayout = merged + (layout.devices.map { it.id } - merged.keys).associateWith { Light(id = it, online = false)}
            withLayout.mapValues { (id, l) ->
                val custom = layoutNames[id]?.takeIf { it.isNotBlank() && it != id }
                l.copy(name = custom ?: l.name ?: id)
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val overview: StateFlow<HomeOverview> =
        combine(_layout, lights) { layout, lights -> buildOverview(layout, lights) }
            .stateIn(scope, SharingStarted.Eagerly, HomeOverview(emptyList(), emptyList()))

    val connectionStatus: StateFlow<ConnectionStatus> = mqtt.status

    init {
        scope.launch { mqtt.messages.collect { onMessage(it) } }
        scope.launch { ble.events.collect { event -> applyEvent(event) } }
        scope.launch { _layout.collect { l -> ble.setKnownIds(l.devices.map { it.id }.toSet()) } }
        scope.launch { _layout.collect { settings.cacheLayout(it) } }
    }

    fun connect() = mqtt.connect()
    fun reconnect() = mqtt.reconnect()
    fun disconnect() = mqtt.disconnect()
    fun startBle() = ble.start()
    fun stopBle() = ble.stop()

    fun forgetHome() {
        _layout.value = HomeLayout.EMPTY
        rawLights.value = emptyMap()
    }

    fun send(target: LightTarget, command: LightCommand) {
        val bleIds = ble.reachable.value
        val devices = _layout.value.devices
        val groupViaBle = BLE_GROUP_MODE || command !is LightCommand.Mode
        when (target) {
            is LightTarget.Device ->
                if (target.id in bleIds) sendBle(target.id, command) else sendMqtt(target, command)
            is LightTarget.Room -> {
                sendMqtt(target, command)
                if (groupViaBle) {
                    devices.filter { it.roomId == target.roomId && it.id in bleIds }
                        .forEach { sendBle(it.id, command) }
                }
            }
            LightTarget.All -> {
                sendMqtt(target, command)
                if (groupViaBle) {
                    devices.filter { it.id in bleIds }.forEach { sendBle(it.id, command) }
                }
            }
        }
    }

    private fun sendMqtt(target: LightTarget, command: LightCommand) {
        val message = CandelumProtocol.encode(target, command)
        mqtt.publish(message.topic, message.payload)
    }

    private fun sendBle(id: String, command: LightCommand) {
        scope.launch {
            ble.send(id, command).onFailure {
                Log.w("HomeRepository", "BLE send to $id failed (${it.message}), falling back to MQTT")
                sendMqtt(LightTarget.Device(id), command)
            }
        }
    }

    fun createRoom(name: String): String? {
        val id = UUID.randomUUID().toString().take(8)
        return if (editLayout { it.addRoom(Room(id, name.trim())) }) id else null
    }

    fun renameRoom(roomId: String, name: String) =
        editLayout { it.renameRoom(roomId, name.trim()) }

    fun deleteRoom(roomId: String): Boolean {
        val members = _layout.value.devices.filter { it.roomId == roomId }.map { it.id }
        val ok = editLayout { it.removeRoom(roomId) }
        if (ok) members.forEach { publishRoomConfig(it, null) }
        return ok
    }

    fun assignLight(lightId: String, roomId: String?): Boolean {
        val ok = editLayout { it.assignDevice(lightId, roomId) }
        if (ok) publishRoomConfig(lightId, roomId)
        return ok
    }

    fun renameLight(lightId: String, name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        return editLayout { layout ->
            if (layout.devices.any { it.id == lightId }) layout.renameDevice(lightId, trimmed)
            else layout.assignDevice(lightId, null, trimmed)
        }
    }

    fun removeLight(id: String): Boolean {
        val ok = editLayout { it.removeDevice(id) }
        if (ok) rawLights.update { it - id }
        return ok
    }

    fun publishRoomConfig(lightId: String, roomId: String?) =
        mqtt.publish(CandelumTopics.roomConfig(lightId), roomId.orEmpty())

    private fun editLayout(change: (HomeLayout) -> HomeLayout): Boolean {
        if (mqtt.status.value != ConnectionStatus.Connected) return false
        var next = HomeLayout.EMPTY
        _layout.update { current -> change(current).also { next = it } }
        mqtt.publish(LAYOUT_TOPIC, LayoutJson.toJson(next), retain = true)
        return true
    }

    private fun onMessage(message: IncomingMessage) {
        if (message.payload.isEmpty()) {
            val parts = message.topic.split('/')
            if (parts.size == 3 && parts[0] == "candelum" && parts[2] == "info") {
                rawLights.update { it - parts[1] }
            }
            return
        }
        if (message.topic == LAYOUT_TOPIC) {
            onLayout(message.payload)
            return
        }
        val event = CandelumProtocol.decode(message.topic, message.payload) ?: return
        applyEvent(event)
    }

    private fun applyEvent(event: DeviceEvent) {
        rawLights.update { current ->
            val light = current[event.deviceId] ?: Light(id = event.deviceId)
            current + (event.deviceId to apply(light, event))
        }
    }

    private fun onLayout(payload: String) {
        val incoming = LayoutJson.parse(payload) ?: return
        _layout.update { current -> if (incoming.version >= current.version) incoming else current }
    }

    private fun apply(light: Light, event: DeviceEvent): Light = when (event) {
        is DeviceEvent.Info -> light.copy(firmware = event.firmware, capabilities = event.capabilities)
        is DeviceEvent.StatusMessage -> light.copy(messages = light.messages + (event.field to event.text))
        is DeviceEvent.Status -> applyStatus(light, event.field, event.value)
    }

    private fun applyStatus(light: Light, field: String, value: String): Light = when (field) {
        "connection" -> light.copy(online = value == "online")
        "power" -> when (value) {
            "ON" -> light.copy(power = true)
            "OFF" -> light.copy(power = false)
            else -> light
        }
        "color" -> RgbColor.parse(value)?.let { light.copy(color = it) } ?: light
        "brightness" -> value.toIntOrNull()?.takeIf { it in 0..255 }?.let { light.copy(brightness = it) } ?: light
        "mode" -> light.copy(mode = value)
        "temperature" -> light.copy(temperature = value)
        else -> light
    }

    companion object {
        const val LAYOUT_TOPIC = "candelum/home/layout"
        private const val BLE_GROUP_MODE = true
    }
}