package mp.android.candelum.ui.addlight

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mp.android.candelum.AppContainer
import mp.android.candelum.CandelumApp
import mp.android.candelum.ble.BleException
import mp.android.candelum.ble.BleLight
import mp.android.candelum.ble.BleLightConnection
import mp.android.candelum.ble.BleScanner
import mp.android.candelum.home.HomeRepository
import mp.android.candelum.hub.DeviceAccounts
import mp.android.candelum.hub.HubException
import mp.android.candelum.hub.ProvisioningPayload
import mp.android.candelum.settings.SettingsRepository
import mp.android.candelum.settings.WifiCredentials

sealed interface AddLightStep {
    data object Scanning : AddLightStep
    data class Connecting(val name: String) : AddLightStep
    data class WifiForm(val light: BleLight, val id: String) : AddLightStep
    data class Sending(val message: String) : AddLightStep
    data class Success(val id: String, val assigned: Boolean = false) : AddLightStep
    data class Failed(val message: String) : AddLightStep
}

class AddLightViewModel(
    private val app: Application,
    private val scanner: BleScanner,
    private val accounts: DeviceAccounts,
    private val home: HomeRepository,
    private val settings: SettingsRepository,
    private val roomId: String?
) : ViewModel() {
    private val tag = "AddLight"
    private val idRegex = Regex("^[0-9a-f]{12}$")

    private val _step = MutableStateFlow<AddLightStep>(AddLightStep.Scanning)
    val step: StateFlow<AddLightStep> = _step

    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError

    val found: StateFlow<List<BleLight>> = scanner.scan()
        .catch { _scanError.value = it.message; emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(2_000), emptyList())

    private var connection: BleLightConnection? = null
    private var job: Job? = null

    fun bluetoothOn() = scanner.isBluetoothOn

    fun select(light: BleLight) {
        job?.cancel()
        job = viewModelScope.launch {
            _step.value = AddLightStep.Connecting(light.name)
            val c = BleLightConnection(app, light.device)
            connection = c
            try {
                c.connect()
                val id = c.readId()
                Log.d(tag, "Light id: '$id'")
                if (!idRegex.matches(id)) {
                    throw BleException("The light reported '$id' instead of its MAC. Update the light firmware.")
                }
                _step.value = AddLightStep.WifiForm(light, id)
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun provision(ssid: String, wifiPassword: String, remember: Boolean) {
        val form = _step.value as? AddLightStep.WifiForm ?: return
        val c = connection ?: return
        job?.cancel()
        job = viewModelScope.launch {
            try {
                _step.value = AddLightStep.Sending("Creating the light account...")
                val creds = accounts.issue(form.id)
                val payload = ProvisioningPayload.from(ssid.trim(), wifiPassword, creds)
                if (!payload.isComplete) throw BleException("Wi-Fi name is required")

                _step.value = AddLightStep.Sending("Sending settings to the light...")
                c.writeProvisioning(payload.toJson())
                c.close()
                connection = null

                _step.value = AddLightStep.Sending("Waiting for the light to join the network...")
                val wasOnline = home.lights.value[form.id]?.online == true
                if (wasOnline) withTimeoutOrNull(15_000) { home.lights.first { it[form.id]?.online != true } }
                val joined = withTimeoutOrNull(60_000) { home.lights.first { it[form.id]?.online == true } }
                if (joined != null) {
                    val assigned = roomId?.let { home.assignLight(form.id, it) } ?: false
                    if (remember) settings.saveWifi(ssid.trim(), wifiPassword) else settings.forgetWifi()
                    _step.value = AddLightStep.Success(form.id, assigned)
                } else {
                    _step.value = AddLightStep.Failed(
                        "The light did not connect. Check the Wi-Fi name and password. " +
                                "It returns to Bluetooth mode on its own, then you can try again."
                    )
                }
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun retry() {
        job?.cancel()
        closeConnection()
        _scanError.value = null
        _step.value = AddLightStep.Scanning
    }

    fun cancel() {
        job?.cancel()
        closeConnection()
        _step.value = AddLightStep.Scanning
    }

    fun savedWifi(): WifiCredentials? = settings.wifi.value

    private fun fail(e: Exception) {
        Log.e(tag, "Failed: ${e.message}", e)
        closeConnection()
        _step.value = AddLightStep.Failed(
            when (e) {
                is HubException -> when (e.kind) {
                    HubException.Kind.Unauthorized -> "The hub rejected this phone. Pair with the hub again in Settings."
                    HubException.Kind.NotPaired -> "Pair with a hub first (Settings)."
                    HubException.Kind.Unreachable -> "Cannot reach the hub."
                    else -> "Hub error. Check its log."
                }
                else -> e.message ?: "Unknown error"
            }
        )
    }

    private fun closeConnection() { connection?.close(); connection = null }

    override fun onCleared() { closeConnection() }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as CandelumApp
                val room = createSavedStateHandle().get<String>("room")
                AddLightViewModel(app, app.container.bleScanner, app.container.deviceAccounts, app.container.home, app.container.settings, room)
            }
        }
    }
}