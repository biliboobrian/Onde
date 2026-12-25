package app.onde.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class NetworkState(val online: Boolean, val metered: Boolean)

class NetworkMonitor(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val state = MutableStateFlow(read(manager.getNetworkCapabilities(manager.activeNetwork)))
    val flow: StateFlow<NetworkState> = state
    val online get() = state.value.online

    init {
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { state.value = read(caps) }
            override fun onLost(network: Network) { state.value = NetworkState(online = false, metered = true) }
        })
    }

    private fun read(caps: NetworkCapabilities?) = NetworkState(
        online = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        metered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true,
    )
}
