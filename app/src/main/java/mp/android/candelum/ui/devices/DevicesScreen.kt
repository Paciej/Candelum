package mp.android.candelum.ui.devices

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import mp.android.candelum.hub.HubApp
import mp.android.candelum.light.Light
import mp.android.candelum.ui.lights.displayName
import java.text.DateFormat
import java.util.Date

@Composable
fun DevicesScreen(
    vm: DevicesViewModel,
    onBack: () -> Unit,
    onManageRooms: () -> Unit,
    onSelfRevoked: () -> Unit,
) {
    val ui by vm.ui.collectAsState()
    val overview by vm.overview.collectAsState()
    val names by vm.names.collectAsState()
    var removingLight by remember { mutableStateOf<Light?>(null) }
    var revokingPhone by remember { mutableStateOf<HubApp?>(null) }

    LaunchedEffect(ui.selfRevoked) { if (ui.selfRevoked) onSelfRevoked() }

    @Composable
    fun LightRow(light: Light) {
        val hasOwnAccount = light.id in ui.accountIds
        ListItem(
            headlineContent = { Text(displayName(light.id, names)) },
            supportingContent = {
                val state = if (light.online == true) "online" else "offline"
                val account = if (hasOwnAccount) "own account" else "shared test account"
                Text("${light.id}  •  $state  •  $account")
            },
            trailingContent = {
                if (hasOwnAccount) {
                    IconButton(onClick = { removingLight = light }) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove light")
                    }
                }
            },
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Rooms, lights and phones", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
            }
            if (ui.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            OutlinedButton(onClick = onManageRooms, modifier = Modifier.padding(horizontal = 16.dp)) {
                Text("Manage rooms")
            }
        }

        overview.rooms.forEach { entry ->
            item(key = "room-${entry.room.id}") {
                Text(entry.room.name, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp))
                if (entry.lights.isEmpty()) {
                    Text("No lights", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
            items(entry.lights, key = { "l-${it.id}" }) { LightRow(it) }
        }

        if (overview.unassigned.isNotEmpty()) {
            item(key = "unassigned") {
                Text("Unassigned lights", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp))
            }
            items(overview.unassigned, key = { "l-${it.id}" }) { LightRow(it) }
        }

        item(key = "phones") {
            Text("Paired phones", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 16.dp, top = 24.dp, end = 16.dp))
        }
        items(ui.phones, key = { "p-${it.username}" }) { phone ->
            ListItem(
                headlineContent = { Text(phone.name.ifBlank { phone.username } + if (phone.isSelf) " (this phone)" else "") },
                supportingContent = {
                    Text("${phone.username}  •  paired ${DateFormat.getDateInstance().format(Date(phone.created * 1000))}")
                },
                trailingContent = {
                    IconButton(onClick = { revokingPhone = phone }) {
                        Icon(Icons.Default.Delete, contentDescription = "Revoke phone")
                    }
                },
            )
        }
    }

    removingLight?.let { light ->
        AlertDialog(
            onDismissRequest = { removingLight = null },
            title = { Text("Remove ${displayName(light.id, names)}?") },
            text = { Text("Its broker account is revoked. The light loses access and returns to setup mode. You can add it again with +.") },
            confirmButton = { TextButton(onClick = { vm.removeLight(light.id); removingLight = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removingLight = null }) { Text("Cancel") } },
        )
    }
    revokingPhone?.let { phone ->
        AlertDialog(
            onDismissRequest = { revokingPhone = null },
            title = { Text(if (phone.isSelf) "Unpair this phone?" else "Revoke this phone?") },
            text = {
                Text(if (phone.isSelf) "You will need a new pairing code to use the app again."
                else "That phone loses access to your home immediately.")
            },
            confirmButton = { TextButton(onClick = { vm.revokePhone(phone); revokingPhone = null }) { Text("Revoke") } },
            dismissButton = { TextButton(onClick = { revokingPhone = null }) { Text("Cancel") } },
        )
    }
}