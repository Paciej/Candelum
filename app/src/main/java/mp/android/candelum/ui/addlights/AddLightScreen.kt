package mp.android.candelum.ui.addlight

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import mp.android.candelum.ble.BleLight
import mp.android.candelum.settings.WifiCredentials

@Composable
fun AddLightRoute(vm: AddLightViewModel, onBack: () -> Unit, onDone: () -> Unit) {
    val step by vm.step.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Add a light", style = MaterialTheme.typography.titleLarge)
        }
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val s = step) {
                AddLightStep.Scanning -> ScanStep(vm)
                is AddLightStep.Connecting -> Busy("Connecting to ${s.name}...")
                is AddLightStep.WifiForm -> WifiForm(s, saved = vm.savedWifi(), onSend = vm::provision)
                is AddLightStep.Sending -> Busy(s.message)
                is AddLightStep.Success -> {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(if (s.assigned) "The light is connected and added to the room." else "The light is connected. It now shows up as unassigned on the Home screen.")
                    Button(onClick = onDone) { Text("Done") }
                }
                is AddLightStep.Failed -> {
                    Text(s.message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = vm::retry) { Text("Try again") }
                }
            }
        }
    }
}

@Composable
private fun ScanStep(vm: AddLightViewModel) {
    val context = LocalContext.current
    val permissions = remember {
        if (Build.VERSION.SDK_INT >= 31)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    fun granted() = permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    var hasPermission by remember { mutableStateOf(granted()) }
    var bluetoothOn by remember { mutableStateOf(vm.bluetoothOn()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPermission = granted()
    }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(permissions) }

    when {
        !hasPermission -> {
            Text("Bluetooth permission is needed to find lights nearby.")
            Button(onClick = { launcher.launch(permissions) }) { Text("Grant permission") }
        }
        !bluetoothOn -> {
            Text("Turn on Bluetooth, then check again.")
            Button(onClick = { bluetoothOn = vm.bluetoothOn() }) { Text("Check again") }
        }
        else -> LightList(vm)
    }
}

@Composable
private fun LightList(vm: AddLightViewModel) {
    val found by vm.found.collectAsState()
    val error by vm.scanError.collectAsState()

    Text("Lights in setup mode", style = MaterialTheme.typography.titleMedium)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (found.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Searching...")
        }
        Text(
            "A new light starts in setup mode. To reset a configured one, switch it off and on 5 times quickly.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    found.forEach { light -> LightRow(light) { vm.select(light) } }
}

@Composable
private fun LightRow(light: BleLight, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(light.name) },
        supportingContent = { Text("${light.address}  •  ${light.rssi} dBm") },
    )
}

@Composable
private fun WifiForm(
    step: AddLightStep.WifiForm,
    saved: WifiCredentials?,
    onSend: (String, String, Boolean) -> Unit,
) {
    var ssid by remember { mutableStateOf(saved?.ssid.orEmpty()) }
    var password by remember { mutableStateOf(saved?.password.orEmpty()) }
    var visible by remember { mutableStateOf(false) }
    var rememberWifi by remember { mutableStateOf(true) }

    Text("Wi-Fi for ${step.light.name}", style = MaterialTheme.typography.titleMedium)
    Text("ID: ${step.id}", style = MaterialTheme.typography.bodySmall)
    Text(
        "Use the same network as the broker. The light supports 2.4 GHz networks only.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedTextField(
        value = ssid, onValueChange = { ssid = it }, label = { Text("Wi-Fi name (SSID)") },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password, onValueChange = { password = it }, label = { Text("Wi-Fi password") },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = "Show or hide password",
                )
            }
        },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = rememberWifi, onCheckedChange = { rememberWifi = it })
        Text("Remember this Wi-Fi on this phone (stored encrypted)")
    }
    Button(
        enabled = ssid.isNotBlank(),
        onClick = { onSend(ssid, password, rememberWifi) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Send to the light") }
}

@Composable
private fun Busy(message: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(message)
    }
}