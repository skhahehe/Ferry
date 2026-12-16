package app.ferry.net

import android.net.Uri
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * How Ferry pairs two phones without any server.
 *
 * The new (receiving) phone makes two fresh secrets each time the Receive screen opens:
 *  - a 128-bit QR secret, put in the QR code with the phone's local IP and port;
 *  - an 8-character typed code (40 bits) for when the camera can't be used.
 *
 * Either secret is used as the password for a J-PAKE handshake, so it never crosses
 * the network, even in hashed form. Someone on the same Wi‑Fi can't learn it or guess it
 * offline. Typed codes allow 5 wrong tries, then a new code is made.
 */
object Pairing {
    /** Crockford base32: no I, L, O or U, so codes are hard to misread. */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val SERVICE_TYPE = "_ferry._tcp."
    const val MAX_CODE_ATTEMPTS = 5

    private val random = SecureRandom()

    fun newTypedCode(): String = randomBase32(8)

    fun newQrSecret(): String = randomBase32(26) // 130 bits

    /** "7Q4KM2XP" → "7Q4K · M2XP" for display. */
    fun displayCode(code: String): String = code.take(4) + " · " + code.drop(4)

    /** Accepts what people actually type: lower case, spaces, dots, O for 0, I/L for 1. */
    fun normalizeCode(input: String): String? {
        val cleaned = input.uppercase()
            .filter { it.isLetterOrDigit() }
            .map { c ->
                when (c) {
                    'O' -> '0'
                    'I', 'L' -> '1'
                    else -> c
                }
            }.joinToString("")
        return cleaned.takeIf { it.length == 8 && it.all { c -> c in ALPHABET } }
    }

    /**
     * Short hint advertised on the local network so the sending phone can tell which
     * receiver a typed code belongs to. 16 bits only: it narrows the search without
     * helping a guesser, because every guess still needs a live handshake.
     */
    fun codeHint(code: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest("ferry-code-hint:$code".toByteArray())
        return "%02x%02x".format(d[0], d[1])
    }

    /**
     * v2: the new phone's private Wi‑Fi Direct group (name n, password k) plus, if it's on
     * Wi‑Fi, its local address h as a fallback. Either way, s is the pairing secret.
     */
    fun qrPayload(host: String?, port: Int, secret: String, direct: WifiDirect.Group?): String = buildString {
        append("ferry://pair?v=2&p=").append(port).append("&s=").append(secret)
        if (host != null) append("&h=").append(host)
        if (direct != null) append("&n=").append(Uri.encode(direct.ssid)).append("&k=").append(Uri.encode(direct.passphrase))
    }

    data class QrTicket(val host: String?, val port: Int, val secret: String, val direct: WifiDirect.Group?)

    fun parseQr(text: String): QrTicket? = runCatching {
        val uri = Uri.parse(text)
        if (uri.scheme != "ferry" || uri.host != "pair" || uri.getQueryParameter("v") !in setOf("1", "2")) return null
        val port = uri.getQueryParameter("p")?.toInt() ?: return null
        if (port !in 1024..65535) return null
        val secret = uri.getQueryParameter("s")?.takeIf { s -> s.length == 26 && s.all { it in ALPHABET } } ?: return null
        val host = uri.getQueryParameter("h")?.takeIf { h ->
            // IP literal only (no DNS), and only private-network addresses: Ferry never connects out to the internet.
            h.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) && java.net.InetAddress.getByName(h).let { it.isSiteLocalAddress || it.isLinkLocalAddress }
        }
        val ssid = uri.getQueryParameter("n")
        val key = uri.getQueryParameter("k")
        val direct = if (ssid != null && key != null && ssid.startsWith("DIRECT-") && ssid.length <= 32 && key.length in 8..63) {
            WifiDirect.Group(ssid, key)
        } else null
        if (host == null && direct == null) return null
        QrTicket(host, port, secret, direct)
    }.getOrNull()

    /** Two words from the shared session key. Both phones show the same pair only if no one is in the middle. */
    fun sasWords(sasBytes: ByteArray): Pair<String, String> =
        SAS_WORDS[sasBytes[0].toInt() and 0xff] to SAS_WORDS[sasBytes[1].toInt() and 0xff]

    private fun randomBase32(n: Int): String {
        val sb = StringBuilder(n)
        repeat(n) { sb.append(ALPHABET[random.nextInt(32)]) }
        return sb.toString()
    }
}
