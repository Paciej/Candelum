package mp.android.candelum.ui.lights

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import mp.android.candelum.light.Light

fun displayName(id: String, names: Map<String, String>): String =
    names[id]?.takeIf { it != id } ?: id.takeLast(4)

fun Light.glowColor(fallback: Color): Color =
    if (online == true && power == true) Color(color?.r ?: 0x0000, color?.g ?: 0x0000, color?.b ?: 0x0000) else fallback

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LightTile(
    light: Light,
    label: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPowerChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val glow = light.glowColor(MaterialTheme.colorScheme.outlineVariant)
    val status = when {
        light.online != true -> "Offline"
        light.power == true -> "On"
        else -> "Off"
    }
    Card(
        modifier = modifier
            .alpha(if (light.online == true) 1f else 0.5f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Column {
            Box(modifier = Modifier.fillMaxSize().height(48.dp).background(glow), contentAlignment = Alignment.TopEnd) {
                if (light.viaBle) {
                    Box(modifier = Modifier.padding(8.dp)) { BleBadge() }
                }
            }
            Column(modifier = Modifier.padding(12.dp)) {
               Text(label, style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(status, style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = light.power == true,
                        onCheckedChange = onPowerChange,
                        modifier = Modifier.scale(0.75f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BleBadge() {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            "BLE",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}