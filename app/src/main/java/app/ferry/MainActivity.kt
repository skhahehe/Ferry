package app.ferry

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import app.ferry.shizuku.ShizukuGate
import app.ferry.ui.AppViewModel
import app.ferry.ui.FerryRoot
import app.ferry.ui.theme.FerryTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Ask for the highest refresh rate the screen offers (90/120 Hz on many G99 phones).
        window.attributes = window.attributes.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val best = display?.supportedModes?.maxByOrNull { it.refreshRate }
                if (best != null) preferredDisplayModeId = best.modeId
            }
        }
        val prefs = getSharedPreferences("ferry", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("askedNotifications", false)) {
            prefs.edit().putBoolean("askedNotifications", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            FerryTheme {
                // Status bar icons follow the theme: light icons on dusk, dark icons on dawn.
                val dark = app.ferry.ui.theme.isFerryDark()
                androidx.compose.runtime.LaunchedEffect(dark) {
                    val style = if (dark) {
                        androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }
                FerryRoot(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the Shizuku app: pick up its new state straight away.
        ShizukuGate.refresh()
    }
}
