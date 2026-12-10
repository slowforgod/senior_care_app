package carefull.qa.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether the device has a usable network (the default network has internet). Until the first answer the result is
 * "online", so a slow first callback never blocks a question; a real outage then shows the offline notice instead of a
 * relay timeout. Only the network state is read: no host is contacted.
 */
class AndroidNetworkMonitor(context: Context) {
    private val state = AtomicInteger(UNKNOWN)

    init {
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        runCatching {
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = update(manager.getNetworkCapabilities(network))
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = update(capabilities)
                override fun onLost(network: Network) { state.set(OFFLINE) }
                override fun onUnavailable() { state.set(OFFLINE) }
            })
        }
    }

    private fun update(capabilities: NetworkCapabilities?) {
        state.set(if (capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) ONLINE else OFFLINE)
    }

    fun isOnline(): Boolean = state.get() != OFFLINE

    private companion object {
        const val UNKNOWN = 0
        const val ONLINE = 1
        const val OFFLINE = 2
    }
}
