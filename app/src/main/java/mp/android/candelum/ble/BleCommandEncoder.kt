package mp.android.candelum.ble

import mp.android.candelum.light.LightCommand

object BleCommandEncoder {
    // Returns null when the command has no BLE equivalent (e.g. Identify, mode period/color).
    fun encode(command: LightCommand): String? = when (command) {
        is LightCommand.Power -> "power:" + if (command.on) "ON" else "OFF"
        is LightCommand.Color -> "color:${command.color.r},${command.color.g},${command.color.b}"
        is LightCommand.Brightness -> "brightness:${command.value}"
        is LightCommand.Mode -> "mode:${command.name}"
        LightCommand.Identify -> null
    }
}