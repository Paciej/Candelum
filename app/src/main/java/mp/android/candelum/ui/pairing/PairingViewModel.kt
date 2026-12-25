package mp.android.candelum.ui.pairing

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mp.android.candelum.CandelumApp
import mp.android.candelum.home.HomeRepository
import mp.android.candelum.hub.HubApi
import mp.android.candelum.hub.HubDiscovery
import mp.android.candelum.hub.HubEndpoint
import mp.android.candelum.hub.HubException
import mp.android.candelum.hub.Tls
import mp.android.candelum.hub.userMessage
import mp.android.candelum.mqtt.MqttSettings
import mp.android.candelum.settings.SettingsRepository

data class PairingState(
    val busy: Boolean = false,
    val error: String? = null,
    val done: Boolean = false,
    val pinned: HubEndpoint? = null,
    val fingerprint: String? = null
)

class PairingViewModel(
    private val settings: SettingsRepository,
    private val api: HubApi,
    private val home: HomeRepository,
    discovery: HubDiscovery,
) : ViewModel() {

    val hubs: StateFlow<List<HubEndpoint>> = discovery.discover()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _state = MutableStateFlow(PairingState())
    val state: StateFlow<PairingState> = _state

    fun inspect(hub: HubEndpoint) {
        if (_state.value.busy) return
        _state.value = PairingState(busy = true)
        viewModelScope.launch {
            try {
                val pem = api.fetchCa(hub)
                _state.value = PairingState(pinned = hub.copy(caPem = pem), fingerprint = Tls.fingerprint(pem))
            } catch (e: HubException) {
                _state.value = PairingState(error = e.userMessage())
            }
        }
    }

    fun pair(code: String) {
        val hub = _state.value.pinned ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val result = api.pair(hub, code, Build.MODEL)
                settings.savePairing(
                    MqttSettings(result.host, result.mqttPort, result.username, result.password, hub.caPem),
                    hub,
                )
                home.forgetHome()
                home.reconnect()
                _state.value = PairingState(done = true)
            } catch (e: HubException) {
                val message = when (e.kind) {
                    HubException.Kind.InvalidCode -> "Invalid or expired code. Check the hub log for the current one."
                    HubException.Kind.Locked -> "Too many attempts. Wait a minute and use the new code."
                    else -> e.userMessage()
                }
                _state.update { it.copy(busy = false, error = message) }
            }
        }
    }

    fun restart() { _state.value = PairingState() }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as CandelumApp
                PairingViewModel(
                    app.container.settings,
                    app.container.hubApi,
                    app.container.home,
                    app.container.hubDiscovery,
                )
            }
        }
    }
}