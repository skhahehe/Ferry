package app.ferry.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import app.ferry.BuildConfig
import app.ferry.core.Envelope
import app.ferry.core.FerryJson
import app.ferry.transfer.Demo
import app.ferry.transfer.DemoService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku

enum class ShizukuState { NOT_INSTALLED, NOT_RUNNING, NEEDS_PERMISSION, READY }

/** Tracks Shizuku and owns the connection to [BackupUserService]. */
object ShizukuGate {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE = 7301

    private val _state = MutableStateFlow(ShizukuState.NOT_RUNNING)
    val state: StateFlow<ShizukuState> = _state

    private lateinit var appContext: Context
    @Volatile private var service: IBackupService? = null
    private var pending: CompletableDeferred<IBackupService>? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(appContext.packageName, BackupUserService::class.java.name))
            .daemon(false)
            .processNameSuffix("ferry")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                val s = IBackupService.Stub.asInterface(binder)
                service = s
                pending?.complete(s)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { service = null; refresh() }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        refresh()
    }

    fun refresh() {
        _state.value = when {
            Demo.on -> ShizukuState.READY // nothing to unlock: the dummy chats are Ferry's own files
            !isInstalled() -> ShizukuState.NOT_INSTALLED
            !Shizuku.pingBinder() -> ShizukuState.NOT_RUNNING
            Shizuku.isPreV11() -> ShizukuState.NOT_RUNNING
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> ShizukuState.NEEDS_PERMISSION
            else -> ShizukuState.READY
        }
    }

    fun requestPermission() {
        if (Shizuku.pingBinder() && !Shizuku.isPreV11()) Shizuku.requestPermission(REQUEST_CODE)
    }

    fun openShizukuApp(context: Context) {
        val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            ?: android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("https://play.google.com/store/apps/details?id=$SHIZUKU_PACKAGE"),
            )
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    private fun isInstalled(): Boolean = try {
        appContext.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0); true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** Binds the shell-side service if needed. Throws if Shizuku isn't ready. */
    suspend fun service(): IBackupService {
        if (Demo.on) return DemoService()
        service?.let { if (it.asBinder().pingBinder()) return it }
        refresh()
        check(_state.value == ShizukuState.READY) { "Shizuku isn't connected. Open Shizuku and start it, then try again." }
        val d = CompletableDeferred<IBackupService>()
        pending = d
        Shizuku.bindUserService(args, connection)
        return withTimeout(15_000) { d.await() }
    }

    fun unbind() {
        runCatching { Shizuku.unbindUserService(args, connection, true) }
        service = null
    }
}

/** Unwraps the JSON envelope from the service, turning errors into exceptions. */
fun unwrap(json: String): String {
    val env = FerryJson.decodeFromString(Envelope.serializer(), json)
    if (!env.ok) throw ServiceException(env.error ?: "Something went wrong")
    return env.data ?: ""
}

class ServiceException(message: String) : Exception(message)
