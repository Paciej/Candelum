package mp.android.candelum.light

sealed interface LightCommand {
    data class Power(val on: Boolean) : LightCommand
    data class Color(val color: RgbColor) : LightCommand
    data class Brightness(val value: Int) : LightCommand {
        init { require(value in 0..255) { "Brightness must be 0..255" } }
    }
    data class Mode(
        val name: String,
        val period: Int? = null,
        val color: RgbColor? = null
    ) : LightCommand {
        init { require(period == null || period > 0) {"Period must be positive"} }
    }
    data object Identify : LightCommand
    data object RetryWifi : LightCommand
}