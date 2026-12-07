package mp.android.candelum.ble

import mp.android.candelum.mqtt.DeviceEvent
import org.json.JSONException
import org.json.JSONObject

object BleStatusParser {
    fun parse(id: String, raw: String): List<DeviceEvent> {
        val text = raw.trim { it.isWhitespace() || it == '\u0000' }
        if (text.isEmpty()) return emptyList()
        if (text.startsWith("{")) {
            return try {
                val json = JSONObject(text)
                json.keys().asSequence()
                    .map { DeviceEvent.Status(id, it, json.get(it).toString()) }
                    .toList()
            } catch (e: JSONException) { emptyList() }
        }
        return text.split('\n', ';').mapNotNull { part ->
            val i = part.indexOf(':')
            if (i <= 0) null
            else DeviceEvent.Status(id, part.substring(0, i).trim(), part.substring(i + 1).trim())
        }
    }
}