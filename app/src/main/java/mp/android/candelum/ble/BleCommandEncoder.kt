package mp.android.candelum.ble

import mp.android.candelum.light.LightCommand
import mp.android.candelum.mqtt.CandelumProtocol

object BleCommandEncoder {
    fun encode(command: LightCommand): String = when (command) {
        is LightCommand.Power -> "power:" + if (command.on) "ON" else "OFF"
        is LightCommand.Color -> "color:${command.color.r},${command.color.g},${command.color.b}"
        is LightCommand.Brightness -> "brightness:${command.value}"
        is LightCommand.Mode -> "mode:" + CandelumProtocol.encodeMode(command)
        is LightCommand.RetryWifi -> "retrywifi:true"
        LightCommand.Identify -> "identify:ON"
    }
}