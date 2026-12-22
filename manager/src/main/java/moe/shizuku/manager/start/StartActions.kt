package moe.shizuku.manager.start

import android.content.Context
import kotlinx.coroutines.CancellationException
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbPairingRequiredException
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.service.LockedBootStartService
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku

/**
 * The one-tap repair behind the "no ADB port" card: open the port and then start over
 * it, so the user doesn't have to go and run a command on a computer.
 *
 * The port can only be created over a live connection and the only one the app can
 * raise by itself is the wireless one, which needs Wi-Fi so when there is no network
 * this reports back with the Wi-Fi kind, which turns the card's action into "Connect"
 * and leaves the user one tap from the actual fix.
 */
/**
 * Stops the server the way the app's own stop button does.
 *
 * The stop is marked as deliberate before the server goes, because the watchdog's whole job is to
 * bring a server back and an intentional stop is the one case where it must not. Whatever was
 * queued to start it is dropped for the same reason: a start sitting in WorkManager would undo
 * this a moment later.
 *
 * Here rather than only in the broadcast receiver that used to hold it, so a tile or a widget can
 * stop the service by the same rules instead of a second copy of them.
 *
 * @return whether the server is gone, or never was there.
 */
fun stopShizuku(context: Context): Boolean {
    cancelPendingStart(context, "stopped by the user")

    // A restart sets STARTING while the old server may still answer, so a Stop then must
    // exit it too rather than trusting the state alone.
    if (!ShizukuStateMachine.isRunning() && !Shizuku.pingBinder()) return true

    ShizukuStateMachine.set(ShizukuStateMachine.State.STOPPING)
    return runCatching { Shizuku.exit() }.isSuccess
}

/**
 * Ends the progress a start put on the screen.
 *
 * Every route that calls a start off needs this: no worker is left to report an end, and
 * while the screen still shows a start in flight, Start stays unusable.
 */
internal fun cancelPendingStart(context: Context, reason: String) {
    ShizukuSettings.setManuallyStopped(true)
    ShizukuReceiverStarter.cancelRequest()
    // Before the first unlock WorkManager has not been set up and asking for it throws.
    ShizukuReceiverStarter.cancelAdbStart(context)
    // And the start the foreground service began before the unlock, if it is still going.
    LockedBootStartService.cancelRun(reason) {}
    if (StartStatusReporter.status.value is StartStatus.Starting) {
        StartStatusReporter.clear()
    }
}

suspend fun openAdbPortAndStart(context: Context) {
    val generation = ShizukuReceiverStarter.beginRequest()
    StartStatusReporter.starting(ShizukuSettings.StartMethod.USB)

    val result = runCatching {
        AdbStarter.openTcpPort(context, ShizukuSettings.getTcpPort())
    }.onFailure {
        if (it is CancellationException) {
            if (ShizukuReceiverStarter.isCurrentRequest(generation)) StartStatusReporter.clear()
            throw it
        }
    }
    if (!ShizukuReceiverStarter.isCurrentRequest(generation)) return

    if (result.getOrDefault(false)) {
        ShizukuReceiverStarter.start(
            context,
            userInitiated = true,
            startMethod = ShizukuSettings.StartMethod.USB,
            reason = "start-actions"
        )
        return
    }

    val message = context.usbStartNoPortMessage()
    when {
        result.exceptionOrNull() is AdbPairingRequiredException ->
            StartStatusReporter.failed(
                context.getString(R.string.start_failed_pairing_required),
                StartFailureKind.PAIRING
            )

        // Nothing to borrow: connecting is the fix, so offer that.
        !EnvironmentUtils.isWifiConnected() ->
            StartStatusReporter.failed(message, StartFailureKind.WIFI)

        // Wi-Fi is there and it still didn't work offer the same fix again.
        else -> StartStatusReporter.failed(message, StartFailureKind.PORT)
    }
}
