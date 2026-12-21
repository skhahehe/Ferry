package app.ferry.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.ferry.net.WifiDirect
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ferry.shizuku.ShizukuState
import app.ferry.transfer.Phase
import app.ferry.ui.components.HarbourBackground
import app.ferry.ui.screens.ConnectedScreen
import app.ferry.ui.screens.ConnectingScreen
import app.ferry.ui.screens.DoneScreen
import app.ferry.ui.screens.FailedScreen
import app.ferry.ui.screens.HomeScreen
import app.ferry.ui.screens.MovingScreen
import app.ferry.ui.screens.OnboardingScreen
import app.ferry.ui.screens.ReceiveScreen
import app.ferry.ui.screens.RestoreScreen
import app.ferry.ui.screens.SaveDriveScreen
import app.ferry.ui.screens.ScanScreen
import app.ferry.ui.screens.SetupScreen
import app.ferry.ui.screens.SettingsScreen

/** What to draw: a transfer in progress always wins over the screen the person picked. */
private sealed interface Shown {
    data class Plain(val screen: Screen) : Shown
    data object Connecting : Shown
    data object Connected : Shown
    data object Moving : Shown
    data object Done : Shown
    data object Failed : Shown
}

private val Ease = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

@Composable
fun FerryRoot(vm: AppViewModel) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val phase by vm.phase.collectAsStateWithLifecycle()
    val shizuku by vm.shizuku.collectAsStateWithLifecycle()
    val app by vm.selectedApp.collectAsStateWithLifecycle()
    val apps by vm.installedApps.collectAsStateWithLifecycle()
    val scan by vm.localScan.collectAsStateWithLifecycle()
    val arrival by vm.pipArrivalAt.collectAsStateWithLifecycle()
    val preflight by vm.receivePreflight.collectAsStateWithLifecycle()
    val drive by vm.driveChoice.collectAsStateWithLifecycle()
    val backup by vm.backupChoice.collectAsStateWithLifecycle()
    val gzip by vm.gzip.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    LaunchedEffect(shizuku) { if (shizuku == ShizukuState.READY) vm.refreshHome() }

    // Wi‑Fi Direct needs "Nearby devices" (Android 13+) or location (older). If the person
    // says no, Ferry still works over the same Wi‑Fi, so we go on either way.
    var afterPermission by remember { mutableStateOf<Screen?>(null) }
    val askNearby = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        afterPermission?.let(vm::go); afterPermission = null
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun goWithDirect(target: Screen) {
        val missing = WifiDirect.permissions().any { context.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (missing) { afterPermission = target; askNearby.launch(WifiDirect.permissions()) } else vm.go(target)
    }

    val shown: Shown = when (phase) {
        is Phase.Connecting -> Shown.Connecting
        is Phase.Connected -> Shown.Connected
        is Phase.Moving -> Shown.Moving
        is Phase.Done -> Shown.Done
        is Phase.Failed -> Shown.Failed
        else -> Shown.Plain(screen)
    }

    if (shown is Shown.Plain && screen !in setOf(Screen.HOME, Screen.WELCOME)) {
        BackHandler { if (screen == Screen.RECEIVE) vm.cancelTransfer() else vm.go(Screen.HOME) }
    }

    HarbourBackground {
        AnimatedContent(
            targetState = shown,
            transitionSpec = {
                // Short, transform-only transitions: a 24dp slide and a fade.
                (slideInHorizontally(tween(320, easing = Ease)) { it / 16 } + fadeIn(tween(220)))
                    .togetherWith(slideOutHorizontally(tween(320, easing = Ease)) { -it / 16 } + fadeOut(tween(160)))
            },
            label = "screens",
            modifier = Modifier,
        ) { s ->
            when (s) {
                is Shown.Plain -> when (s.screen) {
                    Screen.WELCOME -> OnboardingScreen(shizuku, vm::finishOnboarding)
                    Screen.SETUP -> SetupScreen(shizuku) { vm.go(Screen.HOME) }
                    Screen.HOME -> HomeScreen(
                        shizuku, apps, app, scan,
                        onSelect = vm::selectApp,
                        onSend = { if (shizuku == ShizukuState.READY) goWithDirect(Screen.SCAN) else vm.go(Screen.SETUP) },
                        onReceive = { if (shizuku == ShizukuState.READY) goWithDirect(Screen.RECEIVE) else vm.go(Screen.SETUP) },
                        onSave = { vm.go(if (shizuku == ShizukuState.READY) Screen.SAVE_DRIVE else Screen.SETUP) },
                        onRestore = { vm.go(if (shizuku == ShizukuState.READY) Screen.RESTORE else Screen.SETUP) },
                        onFixShizuku = { vm.go(Screen.SETUP) },
                        onSettings = { vm.go(Screen.SETTINGS) },
                    )
                    Screen.SETTINGS -> SettingsScreen(shizuku) { vm.go(Screen.HOME) }
                    Screen.SCAN -> ScanScreen(onBack = { vm.go(Screen.HOME) }, onScanned = vm::onScanned, onCode = vm::onTypedCode)
                    Screen.RECEIVE -> ReceiveScreen(phase as? Phase.Listening, preflight, onBack = vm::cancelTransfer)
                    Screen.SAVE_DRIVE -> SaveDriveScreen(
                        app, scan, drive, gzip,
                        onGzip = { vm.gzip.value = it }, onPicked = vm::onDrivePicked, onSave = vm::saveToDrive, onBack = { vm.go(Screen.HOME) },
                    )
                    Screen.RESTORE -> RestoreScreen(backup, vm::onBackupFolderPicked, vm::restore, onBack = { vm.backupChoice.value = null; vm.message.value = null; vm.go(Screen.HOME) }, message)
                }
                Shown.Connecting -> ConnectingScreen((phase as? Phase.Connecting)?.note ?: "Connecting…", vm::cancelTransfer)
                Shown.Connected -> (phase as? Phase.Connected)?.let {
                    ConnectedScreen(it, arrival, vm::pipDeparting, vm::confirmStart, vm::cancelTransfer)
                }
                Shown.Moving -> (phase as? Phase.Moving)?.let { MovingScreen(it, vm::cancelTransfer) }
                Shown.Done -> (phase as? Phase.Done)?.let { DoneScreen(it, vm::leaveTransfer) }
                Shown.Failed -> (phase as? Phase.Failed)?.let { FailedScreen(it, vm::leaveTransfer) }
            }
        }
    }
}
