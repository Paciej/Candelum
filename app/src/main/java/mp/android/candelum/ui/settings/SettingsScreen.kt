package mp.android.candelum.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import mp.android.candelum.mqtt.ConnectionStatus
import mp.android.candelum.mqtt.MqttSettings

@Composable
fun SettingsScreen(
    current: MqttSettings,
    connection: ConnectionStatus,
    onSave: (MqttSettings) -> Unit,
    onPair: () -> Unit,
    onOpenDevices: () -> Unit,
    onDisconnect: () -> Unit,
    onBack: () -> Unit,
    onAddLight: () -> Unit
) {
    var host by remember(current) { mutableStateOf(current.host) }
    var port by remember(current) { mutableStateOf(current.port.toString()) }
    var user by remember(current) { mutableStateOf(current.username) }
    var pass by remember(current) { mutableStateOf(current.password) }

    val portValue = port.toIntOrNull()?.takeIf { it in 1..65535 }
    val valid = host.isNotBlank() && portValue != null

    Column(modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.padding(12.dp)) {
                Button(onClick = onAddLight) { Text("Add a light") }
                Button(onClick = onPair) { Text("Pair with a hub") }
                Button(onClick = onOpenDevices) { Text("Rooms, lights and phones") }
            }
            Text("Or enter the broker details manually:", style = MaterialTheme.typography.bodySmall)
            Text("MQTT broker", style = MaterialTheme.typography.titleMedium)
            Text("Status: $connection", style = MaterialTheme.typography.bodyMedium)
            Text(if (current.caPem != null) "Connection: encrypted" else "Connection not encrypted")
            OutlinedTextField(
                value = host, onValueChange = { host = it }, label = { Text("Broker IP / host") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            OutlinedTextField(
                value = port, onValueChange = { port = it.filter(Char::isDigit) }, label = { Text("Port") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), isError = portValue == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            OutlinedTextField(
                value = user, onValueChange = { user = it }, label = { Text("Username") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pass, onValueChange = { pass = it }, label = { Text("Password") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = valid,
                    onClick = { onSave(MqttSettings(host, portValue!!, user, pass)) },
                ) { Text("Save and connect") }
                OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
            }
        }
    }
}