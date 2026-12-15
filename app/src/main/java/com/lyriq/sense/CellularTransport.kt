package com.lyriq.sense

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/**
 * Restricts app-created sockets and DNS to cellular while live MQTT is enabled.
 * A lost cellular network stops transmission; Wi-Fi is never used as fallback.
 */
class CellularTransport(
    context: Context,
    private val onReady: () -> Unit,
    private val onLost: (String) -> Unit
) {
    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var activeNetwork: Network? = null
    private var requested = false

    fun request() {
        check(!requested)
        requested = true
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!requested) return
                if (!manager.bindProcessToNetwork(network)) {
                    onLost("Rede móvel indisponível")
                    return
                }
                activeNetwork = network
                onReady()
            }

            override fun onLost(network: Network) {
                if (network != activeNetwork) return
                activeNetwork = null
                onLost("Rede móvel perdida; MQTT interrompido")
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (network == activeNetwork && requested) onReady()
            }

            override fun onUnavailable() {
                onLost("Sem rede móvel com internet")
            }
        }
        callback = listener
        try {
            manager.requestNetwork(request, listener)
        } catch (error: Exception) {
            requested = false
            callback = null
            onLost("Não foi possível solicitar dados móveis: ${error.localizedMessage}")
        }
    }

    fun stop() {
        requested = false
        callback?.let { try { manager.unregisterNetworkCallback(it) } catch (_: Exception) {} }
        callback = null
        activeNetwork = null
        manager.bindProcessToNetwork(null)
    }
}
