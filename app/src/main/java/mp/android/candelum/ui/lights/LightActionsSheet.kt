package mp.android.candelum.ui.lights

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LightActionsSheet(
    lightLabel: String,
    showRetryWifi: Boolean,
    onRename: () -> Unit,
    onAssignRoom: () -> Unit,
    onRetryWifi: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            lightLabel,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        ListItem(
            headlineContent = { Text("Rename") },
            modifier = Modifier.clickable(onClick = onRename),
        )
        ListItem(
            headlineContent = { Text("Assign to room") },
            modifier = Modifier.clickable(onClick = onAssignRoom),
        )
        if (showRetryWifi) {
            ListItem(
                headlineContent = { Text("Retry Wi-Fi connection") },
                modifier = Modifier.clickable(onClick = onRetryWifi)
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}