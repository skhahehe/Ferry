package app.ferry.settings

import app.ferry.core.FerryJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Check for updates": asks GitHub for the newest published release, only when the
 * person taps the button. This is the only time Ferry goes online on its own.
 */
object Updates {
    const val REPO = "skhahehe/ferry"
    const val REPO_URL = "https://github.com/$REPO"
    const val RELEASES_URL = "$REPO_URL/releases"
    const val DEVELOPER = "skhahehe"
    const val DEVELOPER_URL = "https://github.com/$DEVELOPER"

    sealed interface Result {
        data class UpToDate(val version: String) : Result
        data class Available(val version: String, val url: String) : Result
        data object NoReleases : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun check(current: String): Result = withContext(Dispatchers.IO) {
        val conn = (URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Ferry-Android")
        }
        try {
            when (conn.responseCode) {
                200 -> {
                    val body = conn.inputStream.use { it.readBytes().decodeToString() }
                    val obj = FerryJson.parseToJsonElement(body).jsonObject
                    val tag = obj["tag_name"]?.jsonPrimitive?.content?.removePrefix("v") ?: return@withContext Result.Failed("GitHub sent an odd answer.")
                    val url = obj["html_url"]?.jsonPrimitive?.content ?: RELEASES_URL
                    if (isNewer(tag, current)) Result.Available(tag, url) else Result.UpToDate(current)
                }
                404 -> Result.NoReleases
                403, 429 -> Result.Failed("GitHub is busy. Try again in a few minutes.")
                else -> Result.Failed("GitHub answered ${conn.responseCode}.")
            }
        } catch (e: Exception) {
            Result.Failed("Couldn't reach GitHub. Check your internet connection.")
        } finally {
            conn.disconnect()
        }
    }

    /** "1.2.0" > "1.1.9"; ignores anything after a dash ("1.2.0-beta" counts as 1.2.0). */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
