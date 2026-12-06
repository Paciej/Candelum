package mp.android.candelum.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import mp.android.candelum.light.Light
import mp.android.candelum.ui.lights.LightTile
import mp.android.candelum.ui.lights.displayName
import kotlin.math.roundToInt

private const val MAX_BRIGHTNESS = 255f

@Composable
fun RoomScreen(
    lights: List<Light>,
    names: Map<String, String>,
    onOpenLight: (Light) -> Unit,
    onLightPower: (Light, Boolean) -> Unit,
    onAddLight: () -> Unit,
    onAssign: (Light) -> Unit,
    onRoomPower: (Boolean) -> Unit,
    onRoomBrightness: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val anyOn = lights.any { it.online == true && it.power == true }
    val dimmable = lights.filter { it.capabilities?.brightness == true }
    val average = dimmable.mapNotNull { it.brightness }.let { if (it.isEmpty()) 0f else it.average().toFloat() }
    var slider by remember(average.roundToInt()) { mutableFloatStateOf(average) }

    Column(modifier = modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Room lights", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onAddLight) { Icon(Icons.Default.Add, contentDescription = "Add light") }
                Switch(checked = anyOn, onCheckedChange = onRoomPower)
            }
        }
        if (dimmable.isNotEmpty()) {
            Slider(
                value = slider,
                onValueChange = { slider = it },
                onValueChangeFinished = { onRoomBrightness(slider.roundToInt()) },
                valueRange = 0f..MAX_BRIGHTNESS,
            )
        }
        if (lights.isEmpty()) {
            Text("No lights in this room. Assign lights from the Home view.")
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(lights, key = { it.id }) { light ->
                LightTile(
                    light = light,
                    label = displayName(light.id, names),
                    onClick = { onOpenLight(light) },
                    onLongClick = { onAssign(light) },
                    onPowerChange = { onLightPower(light, it) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}