package mp.android.candelum.ui.modes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import mp.android.candelum.home.RoomWithLights
import mp.android.candelum.light.Light
import mp.android.candelum.light.LightCommand
import mp.android.candelum.light.LightTarget
import mp.android.candelum.light.RgbColor
import mp.android.candelum.ui.lights.ColorWheelPicker
import mp.android.candelum.ui.lights.ModeSelector

private val PERIOD_RANGE = 500f..20_000f
private val MODES_WITH_PERIOD = setOf("Wave", "Pulse")
private val MODES_WITH_COLOR = setOf("Pulse")

@Composable
fun ModesScreen(
    scopeTitle: String,
    target: LightTarget,
    lights: List<Light>,
    onCommand: (LightTarget, LightCommand) -> Unit,
    modifier: Modifier = Modifier
) {
    val available = lights.flatMap { it.capabilities?.modes.orEmpty() }.distinct()
    val activeModes = lights.mapNotNull { it.mode }.distinct()

    var selectedMode by remember { mutableStateOf<String?>(null) }
    var period by remember { mutableFloatStateOf(6000f) }
    var color by remember { mutableStateOf<RgbColor?>(null) }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Target: $scopeTitle (${lights.size} lights)", style = MaterialTheme.typography.titleMedium)
        Text("Topic target: $target", style = MaterialTheme.typography.bodySmall)
        Text(
            when (activeModes.size) {
                0 -> "Active mode: unknown"
                1 -> "Active mode: ${activeModes.first()}"
                else -> "Active mode: mixed (${activeModes.joinToString()})"
            },
            style = MaterialTheme.typography.bodyMedium,
        )

        if (available.isEmpty()) {
            Text("No modes reported by lights yet.")
        } else {
            ModeSelector(
                modes = available,
                currentMode = selectedMode,
                onModeSelected = { selectedMode = it },
            )
        }

        val mode = selectedMode
        if (mode != null && mode in MODES_WITH_PERIOD) {
            Text("Period: ${period.toInt()} ms")
            Slider(value = period, onValueChange = { period = it }, valueRange = PERIOD_RANGE)
        }
        if (mode != null && mode in MODES_WITH_COLOR) {
            ColorWheelPicker(color = color, onColorSelected = { color = it })
        }

        Button(
            enabled = mode != null,
            onClick = {
                if (mode == null) return@Button
                onCommand(
                    target,
                    LightCommand.Mode(
                        name = mode,
                        period = if (mode in MODES_WITH_PERIOD) period.toInt() else null,
                        color = if (mode in MODES_WITH_COLOR) color else null,
                    ),
                )
            },
        ) { Text("Apply to $scopeTitle") }
    }
}