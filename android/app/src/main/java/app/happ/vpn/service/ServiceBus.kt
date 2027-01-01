package app.happ.vpn.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide bridge between [BoxService] and the UI.
 *
 * A bound/started service can be recreated by the system at any time, so the UI must not
 * capture an instance reference: it observes these flows instead and the service publishes
 * into them while it lives.
 */
object ServiceBus {

    private val _status = MutableStateFlow(BoxService.ConnectionStatus.STOPPED)
    val status: StateFlow<BoxService.ConnectionStatus> = _status.asStateFlow()

    private val _traffic = MutableStateFlow(BoxService.Traffic())
    val traffic: StateFlow<BoxService.Traffic> = _traffic.asStateFlow()

    private val _groups = MutableStateFlow<List<BoxService.GroupState>>(emptyList())
    val groups: StateFlow<List<BoxService.GroupState>> = _groups.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _activeProfileId = MutableStateFlow<String?>(null)
    val activeProfileId: StateFlow<String?> = _activeProfileId.asStateFlow()

    /** Wall-clock millis when the tunnel reached CONNECTED; null while it is down. */
    private val _connectedSince = MutableStateFlow<Long?>(null)
    val connectedSince: StateFlow<Long?> = _connectedSince.asStateFlow()

    /** Last start failure, shown once by the UI and then cleared. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _boundService = MutableStateFlow<BoxService?>(null)
    val boundService: StateFlow<BoxService?> = _boundService.asStateFlow()

    /** Called from MainActivity while the UI is bound to the service. */
    fun attach(service: BoxService) {
        _boundService.value = service
        publishStatus(service.status.value)
        publishTraffic(service.traffic.value)
        publishGroups(service.groups.value)
        publishLogs(service.logs.value)
        publishActiveProfile(service.activeProfileId)
        publishConnectedSince(service.connectedSince)
    }

    fun detach(service: BoxService? = null) {
        if (service == null || _boundService.value === service) {
            _boundService.value = null
        }
    }

    fun publishStatus(value: BoxService.ConnectionStatus) {
        _status.value = value
    }

    fun publishTraffic(value: BoxService.Traffic) {
        _traffic.value = value
    }

    fun publishGroups(value: List<BoxService.GroupState>) {
        _groups.value = value
    }

    fun publishLogs(value: List<String>) {
        _logs.value = value
    }

    fun publishActiveProfile(id: String?) {
        _activeProfileId.value = id
    }

    fun publishConnectedSince(value: Long?) {
        _connectedSince.value = value
    }

    fun publishError(value: String?) {
        _lastError.value = value
    }

    fun reset() {
        _status.value = BoxService.ConnectionStatus.STOPPED
        _traffic.value = BoxService.Traffic()
        _groups.value = emptyList()
        _activeProfileId.value = null
        _connectedSince.value = null
        _lastError.value = null
    }
}
