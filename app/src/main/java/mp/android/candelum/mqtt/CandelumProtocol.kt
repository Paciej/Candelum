package mp.android.candelum.mqtt

import mp.android.candelum.light.LightCapabilities
import mp.android.candelum.light.LightCommand
import mp.android.candelum.light.LightTarget
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class OutgoingMessage(val topic: String, val payload: String)

sealed interface DeviceEvent {
    val deviceId: String

    data class Info(
        override val deviceId: String,
        val firmware: String?,
        val name: String?,
        val capabilities: LightCapabilities,
    ) : DeviceEvent

    data class Status(override val deviceId: String, val field: String, val value: String) : DeviceEvent

    data class StatusMessage(override val deviceId: String, val field: String, val text: String) : DeviceEvent
}

object CandelumProtocol {

    fun encode(target: LightTarget, command: LightCommand): OutgoingMessage {
        val (suffix, payload) = when (command) {
            is LightCommand.Power -> "power" to if (command.on) "ON" else "OFF"
            is LightCommand.Color -> "color" to command.color.toPayload()
            is LightCommand.Brightness -> "brightness" to command.value.toString()
            is LightCommand.Mode -> "mode" to encodeMode(command)
            is LightCommand.RetryWifi -> "retrywifi" to "true"
            LightCommand.Identify -> "identify" to "ON"
        }
        return OutgoingMessage(CandelumTopics.command(target, suffix), payload)
    }

    // Returns null when the message is unknown or malformed, so bad data never crashes the app.
    fun decode(topic: String, payload: String): DeviceEvent? {
        val text = payload.trim()
        return when (val parsed = CandelumTopics.parse(topic)) {
            null -> null
            is ParsedTopic.Info -> parseInfo(parsed.deviceId, text)
            is ParsedTopic.Status ->
                if (parsed.isMessage) DeviceEvent.StatusMessage(parsed.deviceId, parsed.field, text)
                else DeviceEvent.Status(parsed.deviceId, parsed.field, text)
        }
    }

    fun encodeMode(command: LightCommand.Mode): String {
        if (command.period == null && command.color == null) return command.name
        return JSONObject().apply {
            put("mode", command.name)
            command.period?.let { put("period", it) }
            command .color?.let { put("color", JSONArray(listOf(it.r, it.g, it.b))) }
        }.toString()
    }

    private fun parseInfo(deviceId: String, payload: String): DeviceEvent.Info? = try {
        val json = JSONObject(payload)
        val caps = json.optJSONObject("capabilities")
        val modesArray = caps?.optJSONArray("modes")
        val modes = if (modesArray == null) emptyList()
        else List(modesArray.length()) { modesArray.getString(it) }

        DeviceEvent.Info(
            deviceId = deviceId,
            firmware = json.optString("fw").ifEmpty { null },
            name = json.optString("name").ifEmpty { null },
            capabilities = LightCapabilities(
                color = caps?.optBoolean("color", false) ?: false,
                brightness = caps?.optBoolean("brightness", false) ?: false,
                modes = modes,
                temperature = caps?.optBoolean("temperature", false) ?: false,
            ),
        )
    } catch (e: JSONException) {
        null
    }
}