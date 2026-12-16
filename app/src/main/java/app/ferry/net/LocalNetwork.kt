package app.ferry.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.NetworkInterface

object LocalNetwork {

    /**
     * The address the other phone can reach us on: Wi‑Fi first, then a hotspot this
     * phone is hosting. Mobile data addresses are never used.
     */
    fun localIpv4(): String? {
        val candidates = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("p2p") } // p2p = our own Wi‑Fi Direct group
            .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().map { nif.name to it } }
            .filter { (_, a) -> a.isSiteLocalAddress }
        val preferred = listOf("wlan", "swlan", "ap", "softap", "eth")
        // Only Wi‑Fi, hotspot and Ethernet. Mobile data interfaces (rmnet, ccmni on MediaTek) also
        // use 10.x addresses, so they'd pass the private-address check if not excluded here.
        return (candidates.filter { (name, _) -> preferred.any { name.startsWith(it) } }.sortedBy { (name, _) -> preferred.indexOfFirst { name.startsWith(it) }.let { if (it < 0) 99 else it } })
            .firstOrNull()?.second?.hostAddress
    }

    class Advertisement(private val nsd: NsdManager, private val listener: NsdManager.RegistrationListener) {
        fun stop() {
            runCatching { nsd.unregisterService(listener) }
        }
    }

    /** Lets a sender with a typed code find this phone on the local network. */
    fun advertise(context: Context, port: Int, hint: String): Advertisement {
        val nsd = context.getSystemService(NsdManager::class.java)
        val info = NsdServiceInfo().apply {
            serviceName = "Ferry-" + (1000..9999).random()
            serviceType = Pairing.SERVICE_TYPE
            setPort(port)
            setAttribute("h", hint)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        return Advertisement(nsd, listener)
    }

    /** Finds the receiver advertising [hint]. Returns host to port, or null after [timeoutMs]. */
    @Suppress("DEPRECATION")
    suspend fun find(context: Context, hint: String, timeoutMs: Long = 12_000): Pair<String, Int>? {
        val nsd = context.getSystemService(NsdManager::class.java)
        val result = CompletableDeferred<Pair<String, Int>>()
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceName.startsWith("Ferry-")) return
                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val h = info.attributes["h"]?.decodeToString()
                        val host = (info.host as? Inet4Address)?.hostAddress
                        if (h == hint && host != null) result.complete(host to info.port)
                    }
                })
            }
        }
        nsd.discoverServices(Pairing.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
        return try {
            withTimeoutOrNull(timeoutMs) { result.await() }
        } finally {
            runCatching { nsd.stopServiceDiscovery(discovery) }
        }
    }
}
