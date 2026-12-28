package app.ferry

import android.app.Application
import app.ferry.shizuku.ShizukuGate
import app.ferry.transfer.TransferEngine

class FerryApp : Application() {
    override fun onCreate() {
        super.onCreate()
        app.ferry.settings.Prefs.init(this)
        // Android must create this folder before demo mode can write there; mkdirs() alone is refused.
        if (BuildConfig.DEBUG) getExternalFilesDir(null)
        ShizukuGate.init(this)
        TransferEngine.init(this)
    }
}
