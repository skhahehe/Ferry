package app.ferry.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeChoice { AUTO, LIGHT, DARK }

/**
 * Everything in Settings, kept on the phone. Each value is Compose state, so changing it
 * redraws whatever reads it, and saving happens straight away.
 */
object Prefs {
    private lateinit var sp: SharedPreferences

    var theme by mutableStateOf(ThemeChoice.AUTO); private set
    /** 0 = clearest glass, 1 = most frosted. */
    var glassStrength by mutableFloatStateOf(0.5f); private set
    var reduceTransparency by mutableStateOf(false); private set
    var reduceMotion by mutableStateOf(false); private set
    var haptics by mutableStateOf(true); private set

    var developerMode by mutableStateOf(false); private set
    /** Parallel data connections the old phone opens (1–4). */
    var dataStreams by mutableIntStateOf(3); private set
    /** Try the same Wi‑Fi network before making a Wi‑Fi Direct link. */
    var preferSameWifi by mutableStateOf(false); private set
    /** Test builds only: move dummy data instead of WhatsApp. Read it through Demo.on. */
    var demoMode by mutableStateOf(false); private set

    fun init(context: Context) {
        sp = context.getSharedPreferences("ferry_settings", Context.MODE_PRIVATE)
        theme = runCatching { ThemeChoice.valueOf(sp.getString("theme", "AUTO")!!) }.getOrDefault(ThemeChoice.AUTO)
        glassStrength = sp.getFloat("glass", 0.5f)
        reduceTransparency = sp.getBoolean("solid", false)
        reduceMotion = sp.getBoolean("reduceMotion", false)
        haptics = sp.getBoolean("haptics", true)
        developerMode = sp.getBoolean("developer", false)
        dataStreams = sp.getInt("streams", 3).coerceIn(1, 4)
        preferSameWifi = sp.getBoolean("preferLan", false)
        demoMode = sp.getBoolean("demo", false)
    }

    fun saveTheme(v: ThemeChoice) { theme = v; sp.edit().putString("theme", v.name).apply() }
    fun saveGlassStrength(v: Float) { glassStrength = v.coerceIn(0f, 1f); sp.edit().putFloat("glass", glassStrength).apply() }
    fun saveReduceTransparency(v: Boolean) { reduceTransparency = v; sp.edit().putBoolean("solid", v).apply() }
    fun saveReduceMotion(v: Boolean) { reduceMotion = v; sp.edit().putBoolean("reduceMotion", v).apply() }
    fun saveHaptics(v: Boolean) { haptics = v; sp.edit().putBoolean("haptics", v).apply() }
    fun saveDeveloperMode(v: Boolean) { developerMode = v; sp.edit().putBoolean("developer", v).apply() }
    fun saveDataStreams(v: Int) { dataStreams = v.coerceIn(1, 4); sp.edit().putInt("streams", dataStreams).apply() }
    fun savePreferSameWifi(v: Boolean) { preferSameWifi = v; sp.edit().putBoolean("preferLan", v).apply() }
    fun saveDemoMode(v: Boolean) { demoMode = v; sp.edit().putBoolean("demo", v).apply() }
}
