package mp.android.candelum.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mp.android.candelum.CandelumApp
import mp.android.candelum.home.HomeRepository
import mp.android.candelum.hub.DeviceAccounts
import mp.android.candelum.hub.HubApp
import mp.android.candelum.hub.HubException
import mp.android.candelum.hub.userMessage

data class DevicesUi(
    val loading: Boolean = true,
    val error: String? = null,
    val phones: List<HubApp> = emptyList(),
    val accountIds: Set<String> = emptySet(),
    val selfRevoked: Boolean = false,
)

class DevicesViewModel(
    private val home: HomeRepository,
    private val accounts: DeviceAccounts,
) : ViewModel() {
    val overview = home.overview
    val names: StateFlow<Map<String, String>> = home.layout
        .map { l -> l.devices.associate { it.id to it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _ui = MutableStateFlow(DevicesUi())
    val ui: StateFlow<DevicesUi> = _ui

    init { refresh() }

    fun refresh() = run {
        val ids = accounts.listLights().map { it.id }.toSet()
        val phones = accounts.listPhones()
        _ui.update { it.copy(accountIds = ids, phones = phones) }
    }

    fun removeLight(id: String) = run {
        accounts.revoke(id)
        home.removeLight(id)
        val ids = accounts.listLights().map { it.id }.toSet()
        _ui.update { it.copy(accountIds = ids) }
    }

    fun revokePhone(app: HubApp) = run {
        if (app.isSelf) {
            accounts.revokeThisPhone()
            home.disconnect()
            home.forgetHome()
            _ui.update { it.copy(selfRevoked = true) }
        } else {
            accounts.revokePhone(app.username)
            val phones = accounts.listPhones()
            _ui.update { it.copy(phones = phones) }
        }
    }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(loading = true, error = null) }
            try {
                block()
            } catch (e: HubException) {
                _ui.update { it.copy(error = e.userMessage()) }
            } finally {
                _ui.update { it.copy(loading = false) }
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as CandelumApp
                DevicesViewModel(app.container.home, app.container.deviceAccounts)
            }
        }
    }
}