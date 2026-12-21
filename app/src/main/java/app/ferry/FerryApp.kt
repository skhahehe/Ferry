package app.ferry

import android.app.Application
import app.ferry.shizuku.ShizukuGate
import app.ferry.transfer.TransferEngine

class FerryApp : Application() {
    override fun onCreate() {
        super.onCreate()
        app.ferry.settings.Prefs.init(this)
        ShizukuGate.init(this)
        TransferEngine.init(this)
    }
}
