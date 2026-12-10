package mp.android.candelum.ui.home

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import mp.android.candelum.light.Light
import kotlin.math.roundToInt

private const val MAX = 255f
private const val THROTTLE_MS = 120L
private const val HOLD_MS = 2_000L

internal fun scaleBrightness(base: Int, start: Float, target: Float): Int {
    val scaled = if (target >= start) {
        val ratio = if (MAX - start <= 0f) 1f else (target - start) / (MAX - start)
        base + (MAX - base) * ratio
    } else {
        base * (target / start)
    }
    return scaled.roundToInt().coerceIn(0, 255)
}

@Composable
fun RoomBrightnessSlider(
    lights: List<Light>,
    onLightBrightness: (Light, Int) -> Unit,
    modifier: Modifier = Modifier
)   {
     val participants = lights.filter {
         it.online == true && it.power == true &&
                 it.capabilities?.brightness == true && it.brightness != null
     }
     val average = if (participants.isEmpty()) 0f
     else participants.map { it.brightness!! }.average().toFloat()

     var dragging by remember { mutableStateOf(false) }
     var holding by remember { mutableStateOf(false) }
     var holdToken by remember { mutableIntStateOf(0) }
     var position by remember { mutableFloatStateOf(average) }
     var startPos by remember { mutableFloatStateOf(0f) }
     var base by remember { mutableStateOf<List<Pair<Light, Int>>>(emptyList()) }
     var lastSent by remember { mutableLongStateOf(0L) }
     val sentLevels = remember { HashMap<String, Int>() }

     LaunchedEffect(holdToken) {
         if (holdToken > 0) {
             delay(HOLD_MS)
             holding = false
             sentLevels.clear()
         }
     }

     fun push(value: Float) {
         base.forEach { (light, b) ->
             val target = scaleBrightness(b, startPos, value)
             if (sentLevels[light.id] != target) {
                 sentLevels[light.id] = target
                 onLightBrightness(light, target)
             }
         }
     }

     val shown = if (dragging || holding) position else average

     Column(modifier = modifier.fillMaxWidth()) {
         Text(
             "Brightness: ${(shown / MAX * 100).roundToInt()}%",
             style = MaterialTheme.typography.titleSmall,
         )
         Slider(
             value = shown.coerceIn(0f, MAX),
             enabled = participants.isNotEmpty() || dragging,
             onValueChange = { v ->
                 if (!dragging) {
                     dragging = true
                     holding = false
                     // Latest known level per light: what we just sent, else what it reported.
                     base = participants.map { it to (sentLevels[it.id] ?: it.brightness!!) }
                     startPos =
                         if (base.isEmpty()) 0f else base.map { it.second }.average().toFloat()
                 }
                 position = v
                 val now = SystemClock.elapsedRealtime()
                 if (now - lastSent >= THROTTLE_MS) {
                     lastSent = now
                     push(v)
                 }
             },
             onValueChangeFinished = {
                 push(position)
                 dragging = false
                 holding = true
                 holdToken++
             },
             valueRange = 0f..MAX,
         )
     }
}
