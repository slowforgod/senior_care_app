package carefull.qa.platform

import kotlin.concurrent.AtomicInt
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_get_global_queue

/**
 * Whether the device has a usable network path (NWPathMonitor). Until the first update arrives the answer is
 * "online", so a slow first callback never blocks a question; a real outage then shows the offline notice instead of
 * a relay timeout. Only the path status is read: no host is contacted.
 */
class IosNetworkMonitor {
    private val state = AtomicInt(UNKNOWN)
    private val monitor = nw_path_monitor_create()

    init {
        nw_path_monitor_set_update_handler(monitor) { path ->
            state.value = if (nw_path_get_status(path) == nw_path_status_satisfied) ONLINE else OFFLINE
        }
        nw_path_monitor_set_queue(monitor, dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u))
        nw_path_monitor_start(monitor)
    }

    fun isOnline(): Boolean = state.value != OFFLINE

    private companion object {
        const val UNKNOWN = 0
        const val ONLINE = 1
        const val OFFLINE = 2
    }
}
