package com.taptap.ping

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.taptap.ping.engine.core.DnsResolver
import com.taptap.ping.engine.core.TunnelState
import com.taptap.ping.engine.core.proto.Transport

/**
 * Direct dial for the checker.
 *
 * TaptapNG's own protect mechanism only bypasses ITS OWN TUN
 * (`VpnService.protect`), and only while its `TunnelState.up` is
 * true — a plain app cannot call `VpnService.protect()` at all, and
 * NG has no code for bypassing a FOREIGN VPN. So this helper does
 * the equivalent with the platform API:
 *
 * - No VPN active: nothing to do — plain sockets go direct already
 *   (same as NG's pre-TUN probe dials).
 * - A foreign VPN IS active: pick the best non-VPN network
 *   (INTERNET, no TRANSPORT_VPN) and bind every dial socket to it
 *   via `Network.bindSocket`, through the engine's existing
 *   `protectSocket` / `protectUdp` hooks. The engine only consults
 *   those hooks while `TunnelState.up` is true, so the flag is set
 *   for the duration of the check run (and cleared after).
 *
 * The operator resolver hook is installed always: the proxy host is
 * resolved first through the physical (non-VPN) network, with the
 * direct-UDP and system resolvers as fallbacks (NG v1.0.4 pattern).
 */
object NetworkBypass {
    fun install(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return
        DnsResolver.operatorResolve = { host, timeoutMs ->
            DnsResolver.networkResolveAll(cm, host, timeoutMs)
        }
        val networks = try {
            cm.allNetworks
        } catch (_: Exception) {
            emptyArray()
        }
        val hasVpn = networks.any { net ->
            cm.getNetworkCapabilities(net)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
        if (!hasVpn) return
        val physical = bestPhysicalNetwork(cm, networks) ?: return
        Transport.protectSocket = { socket ->
            try {
                physical.bindSocket(socket)
                true
            } catch (_: Exception) {
                false
            }
        }
        DnsResolver.protectUdp = { socket ->
            try {
                physical.bindSocket(socket)
                true
            } catch (_: Exception) {
                false
            }
        }
        TunnelState.up = true
        TunnelState.appBypass = false
    }

    fun uninstall() {
        Transport.protectSocket = null
        DnsResolver.protectUdp = null
        DnsResolver.operatorResolve = null
        TunnelState.up = false
        TunnelState.appBypass = false
    }

    /** Best non-VPN network with INTERNET (cellular first, then Wi-Fi). */
    fun bestPhysicalNetwork(
        cm: ConnectivityManager,
        networks: Array<Network>,
    ): Network? {
        var fallback: Network? = null
        for (net in networks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return net
            if (fallback == null) fallback = net
        }
        return fallback
    }
}
