package app.ferry.net

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.SecureRandom
import kotlin.coroutines.resume

/**
 * A private Wi‑Fi link straight between the two phones: no router, no hotspot to turn on,
 * no internet. The new phone creates a Wi‑Fi Direct group (on 5 GHz when it can), and the
 * group's name and password ride inside the QR code, so the old phone joins without any
 * pairing dialog. Both phones can stay on their normal Wi‑Fi at the same time.
 */
object WifiDirect {
    /** Android always gives the group owner this address. */
    const val OWNER_ADDRESS = "192.168.49.1"

    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null

    data class Group(val ssid: String, val passphrase: String)

    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun available(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 29 &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) &&
            permissions().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun init(context: Context): Pair<WifiP2pManager, WifiP2pManager.Channel>? {
        val m = manager ?: context.getSystemService(WifiP2pManager::class.java) ?: return null
        val c = channel ?: m.initialize(context.applicationContext, Looper.getMainLooper(), null) ?: return null
        manager = m; channel = c
        return m to c
    }

    /** New phone: create the group. Returns null if this phone can't, so we fall back to same Wi‑Fi. */
    @SuppressLint("MissingPermission")
    suspend fun createGroup(context: Context): Group? {
        if (!available(context) || Build.VERSION.SDK_INT < 29) return null
        val (m, c) = init(context) ?: return null
        removeGroup()
        val random = SecureRandom()
        val letters = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        fun rnd(n: Int) = String(CharArray(n) { letters[random.nextInt(letters.length)] })
        // Name must start with DIRECT-xy. The passphrase is random and only lives in the QR code.
        val group = Group("DIRECT-${rnd(2)}-Ferry", rnd(16))
        for (band in listOf(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ, WifiP2pConfig.GROUP_OWNER_BAND_AUTO)) {
            val config = WifiP2pConfig.Builder()
                .setNetworkName(group.ssid)
                .setPassphrase(group.passphrase)
                .setGroupOperatingBand(band)
                .build()
            if (action { l -> m.createGroup(c, config, l) }) {
                // Wait until the group is actually up.
                repeat(20) {
                    val g = groupInfo(m, c)
                    if (g != null && g.isGroupOwner) return group
                    delay(250)
                }
            }
        }
        return null
    }

    /** Old phone: join the group named in the QR code. True once connected. */
    @SuppressLint("MissingPermission")
    suspend fun join(context: Context, ssid: String, passphrase: String): Boolean {
        if (!available(context) || Build.VERSION.SDK_INT < 29) return false
        val (m, c) = init(context) ?: return false
        val config = WifiP2pConfig.Builder()
            .setNetworkName(ssid)
            .setPassphrase(passphrase)
            .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
            .build()
        if (!action { l -> m.connect(c, config, l) }) return false
        repeat(50) { // up to ~20 s: joining includes a Wi‑Fi scan
            val info = connectionInfo(m, c)
            if (info != null && info.groupFormed && !info.isGroupOwner && info.groupOwnerAddress != null) return true
            delay(400)
        }
        return false
    }

    /** Leaves or removes whatever group this phone is in. Safe to call any time. */
    fun removeGroup() {
        val m = manager ?: return
        val c = channel ?: return
        runCatching { m.removeGroup(c, null) }
    }

    private suspend fun action(block: (WifiP2pManager.ActionListener) -> Unit): Boolean =
        suspendCancellableCoroutine { cont ->
            val l = object : WifiP2pManager.ActionListener {
                override fun onSuccess() { if (cont.isActive) cont.resume(true) }
                override fun onFailure(reason: Int) { if (cont.isActive) cont.resume(false) }
            }
            try { block(l) } catch (_: SecurityException) { if (cont.isActive) cont.resume(false) }
        }

    @SuppressLint("MissingPermission")
    private suspend fun groupInfo(m: WifiP2pManager, c: WifiP2pManager.Channel): WifiP2pGroup? =
        suspendCancellableCoroutine { cont ->
            try { m.requestGroupInfo(c) { g -> if (cont.isActive) cont.resume(g) } } catch (_: SecurityException) { cont.resume(null) }
        }

    private suspend fun connectionInfo(m: WifiP2pManager, c: WifiP2pManager.Channel): WifiP2pInfo? =
        suspendCancellableCoroutine { cont ->
            m.requestConnectionInfo(c) { i -> if (cont.isActive) cont.resume(i) }
        }
}
