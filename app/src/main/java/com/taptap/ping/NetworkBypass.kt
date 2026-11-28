package com.taptap.ping

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.taptap.ping.engine.core.DnsResolver
import com.taptap.ping.engine.core.TunnelState
import com.taptap.ping.engine.core.proto.Transport
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Direct dial for the checker — explicit mechanism, decided before
 * the engine was wired (see README).
 *
 * The trap: TaptapNG's `protectSocket` hook only works because the
 * app runs its own `VpnService` — the hook is set by the service
 * while its tunnel is up and cleared on stop; a checker APK with no
 * `VpnService` has no `protect()` to call, and with no tunnel up the
 * tester dials direct only by accident. So this helper does NOT
 * rely on `VpnService.protect()` at all. It uses the platform API
 * directly:
 *
 * (a) PRIMARY — bind every dial socket to the cellular network:
 * `ConnectivityManager.requestNetwork(TRANSPORT_CELLULAR)` +
 * `Network.bindSocket(socket)`, through the engine's existing
 * `protectSocket` / `protectUdp` hooks. The engine only consults
 * those hooks while `TunnelState.up` is true, so the flag is set
 * for the duration of the check run (and cleared after). Cellular
 * is requested explicitly because the check must run over the
 * operator network (XL) — the same network the module's check
 * used (physical `rmnet_data` interface), not Wi-Fi.
 * Fallback inside (a): best non-VPN network already up
 * (from `allNetworks`) when the cellular request times out.
 *
 * (c) FALLBACK — if a VPN (TB/TC) is active AND no physical
 * network can be bound, `install()` returns false and the caller
 * MUST NOT start the check: the dials would go through the tunnel
 * and every IP would look "working" (the same false-positive shape
 * as the v1.6.1 interface-name failure, 2026-11-14 09:27). The
 * user then turns TB/TC off first (proven 2026-11-14: TB off →
 * Cek VMess OK, TB on → 0 OK) and checks again.
 *
 * The operator resolver hook is installed always: the proxy host is
 * resolved first through the physical (non-VPN) network, with the
 * direct-UDP and system resolvers as fallbacks (NG v1.0.4 pattern).
 *
 * `install()` must be called OFF the main thread — the cellular
 * request waits up to 8 s.
 */
object NetworkBypass {
    private var cmRef: ConnectivityManager? = null
    private var cellularCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * Returns true when it is safe to check (no VPN, or a bypass was
     * installed). Returns false when a VPN is active and no physical
     * network could be bound — do not start the check.
     */
    fun install(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return true
        cmRef = cm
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
        if (!hasVpn) return true

        // (a) cellular first, then any non-VPN network already up.
        val physical = requestCellularNetwork(cm, 8_000)
            ?: bestPhysicalNetwork(cm, networks)
        if (physical == null) {
            DnsResolver.operatorResolve = null
            return false
        }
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
        return true
    }

    fun uninstall() {
        cellularCallback?.let { cb ->
            runCatching { cmRef?.unregisterNetworkCallback(cb) }
        }
        cellularCallback = null
        cmRef = null
        Transport.protectSocket = null
        DnsResolver.protectUdp = null
        DnsResolver.operatorResolve = null
        TunnelState.up = false
        TunnelState.appBypass = false
    }

    /**
     * Request a cellular network and wait for it (up to [timeoutMs]).
     * The callback stays registered for the check run (unregistered
     * in [uninstall]) so the network stays available for binding.
     */
    private fun requestCellularNetwork(cm: ConnectivityManager, timeoutMs: Long): Network? {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val latch = CountDownLatch(1)
        var found: Network? = null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                found = network
                latch.countDown()
            }

            override fun onUnavailable() {
                latch.countDown()
            }
        }
        try {
            cm.requestNetwork(request, callback)
        } catch (_: Exception) {
            return null
        }
        cellularCallback = callback
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        if (found == null) {
            runCatching { cm.unregisterNetworkCallback(callback) }
            cellularCallback = null
        }
        return found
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
