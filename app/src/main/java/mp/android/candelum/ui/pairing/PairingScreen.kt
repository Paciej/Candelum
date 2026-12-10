package mp.android.candelum.ui.pairing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import mp.android.candelum.hub.HubEndpoint

private const val DEFAULT_API_PORT = 8443

private fun parseManual(text: String): HubEndpoint? {
    val parts = text.trim().split(":")
    val host = parts.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
    val port = if (parts.size > 1) parts[1].toIntOrNull() ?: return null else DEFAULT_API_PORT
    return HubEndpoint(host, port)
}

@Composable
fun PairingScreen(
    hubs: List<HubEndpoint>,
    state: PairingState,
    onInspect: (HubEndpoint) -> Unit,
    onPair: (String) -> Unit,
    onRestart: () -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    var selected by remember { mutableStateOf<HubEndpoint?>(null) }
    var manual by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    LaunchedEffect(state.done) { if (state.done) onDone() }

    val manualHub = parseManual(manual)
    val target = manualHub ?: selected ?: hubs.singleOrNull()
    val digits = code.filter(Char::isDigit)
    val pinned = state.pinned

    Column(modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Pair with a hub", style = MaterialTheme.typography.titleLarge)
        }
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (pinned == null) {
                Text("Hubs on your network", style = MaterialTheme.typography.titleMedium)
                if (hubs.isEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Searching...")
                    }
                }
                hubs.forEach { hub ->
                    val isSelected = target == hub && manualHub == null
                    ListItem(
                        modifier = Modifier.clickable { selected = hub; manual = "" },
                        headlineContent = { Text("Candelum Hub") },
                        supportingContent = { Text("${hub.host}:${hub.apiPort}") },
                        trailingContent = {
                            if (isSelected) Icon(Icons.Default.Check, contentDescription = "Selected")
                        },
                    )
                }
                OutlinedTextField(
                    value = manual,
                    onValueChange = { manual = it },
                    label = { Text("Hub address (optional, e.g. 192.168.1.10)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    enabled = target != null && !state.busy,
                    onClick = { target?.let(onInspect) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text("Connect")
                }
            } else {
                Text("Verify the hub", style = MaterialTheme.typography.titleMedium)
                Text("The fingerprint below must match the one in the hub log:")
                Text(
                    state.fingerprint.orEmpty().split(":").chunked(8).joinToString("\n") { it.joinToString(":") },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "journalctl -u candelum-manager | grep fingerprint",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter { c -> c.isDigit() || c == '-' }.take(9) },
                    label = { Text("Pairing code (from the hub log)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    enabled = digits.length == 8 && !state.busy,
                    onClick = { onPair(digits) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text("The fingerprints match - pair")
                }
                TextButton(onClick = onRestart) { Text("Choose another hub") }
            }
        }
    }
}