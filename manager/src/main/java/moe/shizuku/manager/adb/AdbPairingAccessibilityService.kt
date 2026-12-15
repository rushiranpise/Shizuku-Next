package moe.shizuku.manager.adb

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.start.StartFailureKind
import moe.shizuku.manager.start.StartStatusReporter
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import java.net.ConnectException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pairs wireless debugging without any taps or typing, by reading the code straight out of
 * the system's "Pair with device" dialog.
 *
 * On phones the app opens Developer options with the Wireless debugging row highlighted;
 * this service takes the two taps from there (the service, then "Pair device with pairing
 * code"), reads the code and port out of the dialog, pairs, and starts Shizuku. That removes
 * the taps, the typing, and the race against the pairing dialog's short lifetime, which is
 * what makes the notification flow fail when the code is entered too late.
 *
 * On TV the user walks to the dialog with the remote and the service only reads it. When the
 * service was switched on from the accessibility list, it brings the app back up so the user
 * can carry on from the pairing dialog; when the app switched it on and opened Developer options
 * itself, it stays out of the way, because bringing the app up then covered the very screen the
 * user was about to use (which is what made it look broken on the Google TV Streamer).
 *
 * What it may look at is the settings app that hosts that dialog and nothing else: declared in
 * the service configuration, and applied again to the windows this walks, because an
 * accessibility service that reads whatever is on screen is the shape of the thing scanners are
 * right to warn about.
 */
class AdbPairingAccessibilityService : AccessibilityService() {

    /**
     * What the pairing dialog says. The address is optional because Android 17's dialog does
     * not print one: it shows the device's mDNS hostname, with the addresses folded away behind
     * "Additional device addresses", so the code is all that can be read out of it.
     */
    private data class PairingDialog(val code: String, val host: String?, val port: Int?)

    private val handler = Handler(Looper.getMainLooper())

    /** For what outlives a callback, and ends with the service: a search, a pairing. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** This and [paired] are read on the main thread and written by the pairing's. */
    @Volatile
    private var pairing = false

    /** True once a pair succeeded: the dialog can stay open, but it must not be read again. */
    @Volatile
    private var paired = false

    /** When the windows were last read for the dialog, so a scrolling list is not read per frame. */
    private var lastReadAt = 0L

    /** Last code we attempted, so dialog refreshes don't retry the code we failed on. */
    private var lastAttempt: String? = null

    /** How many reads are left in the burst that follows a touch on Settings. */
    private var readsLeft = 0

    /** How many times the two Settings rows are looked for before leaving it to the user. */
    private var driveAttempts = 0

    /** True once the pairing row was clicked, so the service does not keep tapping Settings. */
    private var driveDone = false

    /** True once the Wireless debugging row was opened, so its page is not clicked again. */
    private var wirelessOpened = false

    private var lastDriveTarget: String? = null
    private var lastDriveAt = 0L

    /** Only TV needs driving; elsewhere the user drives the dialog themselves. */
    private val isTelevision
        get() = EnvironmentUtils.isTelevision() && EnvironmentUtils.isTlsSupported()

    /** Wear OS hides both Settings rows below the fold; a phone shows them at once. */
    private val isWatch
        get() = EnvironmentUtils.isWatch()

    /**
     * Called when Android binds the service.
     *
     * On TV the app may have just enabled the service and opened Developer options. The
     * one-shot mark keeps this connection from covering that screen; otherwise the pairing
     * dialog is brought up and the longer remote timeout starts.
     */
    override fun onServiceConnected() {
        super.onServiceConnected()

        paired = false
        driveDone = false
        wirelessOpened = false
        driveAttempts = 0
        lastDriveTarget = null
        instance = this

        Diag.info(TAG, "Connected, television: $isTelevision")

        if (isTelevision) {
            // The app enabled the service and opened Developer options. Consume the mark on
            // this connection so a slow connect still leaves that screen in front; once
            // consumed, a later manual re-enable gets the usual MainActivity launch.
            val appEnabledIt = serviceEnabledByApp.getAndSet(false)
            if (!appEnabledIt) {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                    putExtra(AppConstants.EXTRA_SHOW_PAIRING_DIALOG, true)
                }
                runCatching { startActivity(intent) }
                    .onFailure { Diag.warn(TAG, "Could not bring Shizuku up", it) }
            }

            // Getting to the dialog with a remote takes longer than a tap or two on a phone.
            handler.postDelayed({
                toast(getString(R.string.toast_pairing_timeout))
                disableSelf()
            }, TV_TIMEOUT_MS)
            return
        }

        armTimeout()

        // On a phone the app has just opened Developer options with the Wireless debugging
        // row highlighted. Take the two taps from there; the reader below handles the dialog.
        handler.postDelayed(driveAgain, DRIVE_INITIAL_DELAY_MS)
    }

    /**
     * Switches the service off when no pairing came of it.
     *
     * Left on, it is handed every change in Settings for as long as the phone is used, and reads
     * the window each time. The app switches it on again for the next pairing.
     */
    private val timeout = object : Runnable {
        override fun run() {
            if (pairing) {
                handler.postDelayed(this, TIMEOUT_BUSY_MS)
                return
            }
            Diag.info(TAG, "No pairing within ${TIMEOUT_MS / 60_000} minutes, switching off")
            disableSelf()
        }
    }

    private fun armTimeout() {
        if (isTelevision) return
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, TIMEOUT_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (pairing || paired || event == null) return

        // The pairing dialog is always hosted by the settings app. Ignore every other
        // window rather than reading content we have no reason to look at.
        if (!hostsPairingDialog(event.packageName?.toString())) return

        // One read per event was enough while the dialog announced itself, but the tap that
        // opens it is the last event Android 17's dialog sends: the code is in the window a
        // moment later, with nothing left to say so, which is why the flow only worked after
        // something else was touched. So a touch on Settings starts a short burst of reads
        // instead, and it stops as soon as there is a code to act on.
        // A screen change is also the cue to take the next tap of the automatic flow.
        // The attempts start over with it: the user may have spent the last ones turning
        // wireless debugging on, and the page that follows that is the one with the row to tap.
        if (!isTelevision && !driveDone) {
            driveAttempts = 0
            handler.removeCallbacks(driveAgain)
            handler.postDelayed(driveAgain, DRIVE_EVENT_DELAY_MS)
        }

        handler.removeCallbacks(readAgain)
        readsLeft = READ_ATTEMPTS
        // A scrolling list sends an event for every frame, and a read walks the whole window. The
        // time is counted from the last read, not from this event, so a window that never stops
        // changing is still read.
        val wait = lastReadAt + READ_MIN_GAP_MS - SystemClock.uptimeMillis()
        if (wait > 0) handler.postDelayed(readAgain, wait) else readAgain.run()
    }

    private val readAgain = object : Runnable {
        override fun run() {
            if (pairing || paired) return

            lastReadAt = SystemClock.uptimeMillis()
            val dialog = readPairingDialog()
            if (dialog != null) {
                val signature = listOfNotNull(dialog.code, dialog.host, dialog.port?.toString())
                    .joinToString(":")
                if (signature != lastAttempt) {
                    lastAttempt = signature
                    pair(dialog)
                }
                return
            }

            if (readsLeft-- > 0) handler.postDelayed(this, READ_INTERVAL_MS)
        }
    }

    /**
     * Walks the two taps between Developer options and the pairing dialog.
     *
     * The user has already chosen automatic pairing; these are the taps that flow used to
     * ask for. It only clicks a row whose text is one of the two it knows, and stops after
     * the pairing row: from there the dialog reader above takes over.
     */
    private val driveAgain = object : Runnable {
        override fun run() {
            if (isTelevision || pairing || paired || driveDone) return

            // If the dialog is already up, there is nothing to open.
            if (readPairingDialog() != null) {
                driveDone = true
                return
            }

            val root = settingsRoot()
            if (root != null) {
                val pairRow = if (isWatch) {
                    findText(root, PAIR_CODE_TEXTS)
                } else {
                    findText(root, PAIR_CODE_TEXT)
                }
                if (pairRow != null) {
                    rememberWirelessPort(root)
                    if (clickRow(pairRow, PAIR_CODE_TARGET)) {
                        driveDone = true
                        return
                    }
                } else if (isWatch &&
                    (wirelessOpened ||
                        findTextAnywhere(root, PAIR_CODE_TEXTS) != null ||
                        findTextAnywhere(root, PAIRED_DEVICES_TEXT) != null)
                ) {
                    // The Wireless debugging page, where the pair row sits below the fold on a
                    // watch. Its own title says "Wireless debugging" too, so it must not be
                    // clicked again: that is the switch row, not a way into the page.
                    scrollForward(root)
                } else {
                    // Developer options. The title's clickable parent is the left side of
                    // the row; the switch beside it is a sibling, so this opens the screen
                    // rather than toggling wireless debugging.
                    val wirelessRow = findText(root, WIRELESS_TEXT)
                    if (wirelessRow != null) {
                        if (clickRow(wirelessRow, WIRELESS_TARGET)) wirelessOpened = true
                    } else if (isWatch) {
                        // Wear OS puts Wireless debugging under the fold of a short watch list.
                        scrollForward(root)
                    }
                }
            }

            if (++driveAttempts < DRIVE_ATTEMPTS) {
                handler.postDelayed(this, DRIVE_INTERVAL_MS)
            } else {
                // Said once, at the end: the pairing screen was open for long enough to be
                // walked, yet neither row was there. Without this line a report of "nothing
                // happened" cannot tell a phone whose Settings calls the rows something else
                // from one where the service never saw Settings at all.
                val packages = runCatching { windows }
                    .getOrNull()
                    ?.map { it?.root?.packageName?.toString() }
                val active = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
                Diag.warn(
                    TAG,
                    "No pairing row found in Settings after $DRIVE_ATTEMPTS attempts; " +
                        "windows=$packages; active=$active"
                )
            }
        }
    }

    /**
     * Remembers the port the Wireless debugging page prints, for the start that follows pairing.
     *
     * On some phones adbd does not announce a connect port over mDNS right after pairing - the
     * pairing service is found and the connect service is not - and the port cannot be read from
     * its property by an app. The page the pairing row sits on prints the same `host:port`, so it
     * is taken from there and the start after pairing has a port to use instead of searching for
     * one that is not announced.
     */
    private fun rememberWirelessPort(root: AccessibilityNodeInfo) {
        val texts = mutableListOf<String>()
        collectText(root, texts)
        val port = texts.asSequence()
            .mapNotNull { HOST_PORT_REGEX.find(it) }
            .mapNotNull { it.groupValues[2].toIntOrNull() }
            .firstOrNull { it in 1..65535 } ?: return
        val boot = EnvironmentUtils.getBootCount()
        if (ShizukuSettings.getLastAdbPort() == port &&
            ShizukuSettings.getLastAdbPortBoot() == boot
        ) {
            return
        }
        ShizukuSettings.setLastAdbPort(port)
        ShizukuSettings.setLastAdbPortBoot(boot)
        Diag.info(TAG, "Wireless debugging page shows port $port; remembering it for the start")
    }

    private fun settingsRoot(): AccessibilityNodeInfo? {
        // The window in front first. The window list can be stale, or hold only the system
        // bars, while the page in front was opened before this service connected; the active
        // root is the page itself and does not come from that list.
        val active = runCatching { rootInActiveWindow }.getOrNull()
        if (active != null && hostsPairingDialog(active.packageName?.toString())) return active

        val openWindows = runCatching { windows }.getOrNull().orEmpty()
        for (window in openWindows.sortedByDescending { it?.isActive == true }) {
            val root = window?.root ?: continue
            if (hostsPairingDialog(root.packageName?.toString())) return root
        }
        return null
    }

    private fun findText(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? =
        findText(node, setOf(text))

    private fun findText(
        node: AccessibilityNodeInfo,
        texts: Set<String>
    ): AccessibilityNodeInfo? {
        if (node.text?.toString() in texts && node.isVisibleToUser) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findText(child, texts)?.let { return it }
        }
        return null
    }

    /** The same walk, for deciding which Settings page is open rather than what to tap. */
    private fun findTextAnywhere(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? =
        findTextAnywhere(node, setOf(text))

    private fun findTextAnywhere(
        node: AccessibilityNodeInfo,
        texts: Set<String>
    ): AccessibilityNodeInfo? {
        if (node.text?.toString() in texts) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findTextAnywhere(child, texts)?.let { return it }
        }
        return null
    }

    /**
     * Scrolls the Settings list once, for the rows a watch puts below the fold.
     *
     * Only a list is scrolled, and only forward: the drive already knows which row it is
     * looking for, and scrolling back would undo the reveal.
     */
    private fun scrollForward(root: AccessibilityNodeInfo): Boolean {
        val scrollable = findScrollable(root) ?: return false
        return runCatching {
            scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }.getOrDefault(false)
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findScrollable(child)?.let { return it }
        }
        return null
    }

    /**
     * Taps the row the way a finger does.
     *
     * A click action on the row's parent is the polite way, but a One UI preference row can
     * take it and do nothing: the row only follows a touch. The tap gesture is the same input
     * the user gives, so it opens the page; the click action stays as a fallback for devices
     * where a gesture cannot be dispatched.
     */
    private fun clickRow(node: AccessibilityNodeInfo, target: String): Boolean {
        val now = System.currentTimeMillis()
        if (target == lastDriveTarget && now - lastDriveAt < CLICK_DEBOUNCE_MS) return false

        if (!tapNode(node)) {
            var clickable: AccessibilityNodeInfo? = node
            while (clickable != null && !clickable.isClickable) {
                clickable = clickable.parent
            }
            val clicked = runCatching {
                clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }.getOrDefault(false)
            if (!clicked) return false
        }

        lastDriveTarget = target
        lastDriveAt = now
        return true
    }

    private fun tapNode(node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.isEmpty) return false

        val tap = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(tap, 0, TAP_DURATION_MS))
            .build()
        return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }

    /**
     * Looks for the pairing dialog in the visible windows and pulls the code and the
     * `host:port` out of it. Reading the whole window (rather than the changed node's
     * own text) is what makes this work on phones, where the code and the port sit in
     * sibling text views.
     */
    private fun readPairingDialog(): PairingDialog? {
        // The window in front first, for the same reason as [settingsRoot]: the list of open
        // windows can be stale and can leave the dialog that is plainly on screen out of it.
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching { rootInActiveWindow }.getOrNull()
            ?.takeIf { hostsPairingDialog(it.packageName?.toString()) }
            ?.let { roots.add(it) }

        // The same test as the events, now applied to what is about to be read: the walk is
        // bounded by the app it is willing to look at, and not only by what the text in the
        // window happens to say. An app open beside the dialog is not read at all.
        val windows = runCatching { windows }.getOrNull().orEmpty()
        roots += windows.mapNotNull { window ->
            val root = window?.root ?: return@mapNotNull null
            root.takeIf { hostsPairingDialog(it.packageName?.toString()) }
        }

        // The usual shape: title, code and address are siblings in one window.
        for (root in roots) {
            val texts = mutableListOf<String>()
            collectText(root, texts)
            parsePairingDialog(texts)?.let { return it }
        }

        // A skin that draws the code in its own popup: neither window has the marker and the
        // code together, which is how a dialog that is plainly on screen is never read. Only
        // tried when a single window did not answer, so the ordinary case stays as strict as it
        // was about what counts as the dialog.
        if (roots.size > 1) {
            val texts = mutableListOf<String>()
            roots.forEach { collectText(it, texts) }
            parsePairingDialog(texts)?.let { return it }
        }

        return null
    }

    private fun parsePairingDialog(texts: List<String>): PairingDialog? {
        // Match the dialog itself, not the wireless-debugging page behind it,
        // which also mentions pairing but shows a different (connect) port.
        if (texts.none {
                it.contains("pairing code", ignoreCase = true) ||
                    it.contains("pair with device", ignoreCase = true)
            }
        ) return null

        val code = texts.firstNotNullOfOrNull { pairingCode(it) } ?: return null

        // Optional, and not a reason to walk away: see [PairingDialog].
        val hostPort = texts.asSequence()
            .mapNotNull { HOST_PORT_REGEX.find(it) }
            .firstOrNull()

        return PairingDialog(
            code = code,
            host = hostPort?.groupValues?.get(1),
            port = hostPort?.groupValues?.get(2)?.toIntOrNull()
        )
    }

    /**
     * The pairing port as the device advertises it, for a dialog that does not print one.
     *
     * Returns null if nothing answers within the timeout, which is the same situation as a
     * dialog whose address cannot be read: the attempt is reported as a failed connection
     * rather than left hanging.
     */
    private suspend fun discoverPairingEndpoint(
        timeoutMs: Long = PAIRING_DISCOVERY_TIMEOUT_MS
    ): Pair<String, Int>? {
        // Wireless pairing arrived with Android 11 (API 30), and so did the mDNS class that
        // locates the pairing port below: on anything older the class does not exist at all,
        // and there is no pairing service to discover either, so "no endpoint" is the honest
        // answer rather than a NoClassDefFoundError.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                lateinit var mdns: AdbMdns
                mdns = AdbMdns(this@AdbPairingAccessibilityService, AdbMdns.TLS_PAIRING) { (host, port) ->
                    if (port > 0 && continuation.isActive) {
                        mdns.stop()
                        continuation.resume(host to port)
                    }
                }
                continuation.invokeOnCancellation { mdns.stop() }
                mdns.start()
            }
        }
    }

    private fun collectText(node: AccessibilityNodeInfo, out: MutableList<String>) {
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        // Some dialogs draw the code and the address as content descriptions instead of text.
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }

        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { collectText(it, out) }
        }
    }

    /**
     * The six digits the dialog shows, however the dialog spaced them.
     *
     * The stock dialog prints `123456`; skins that group it as `123 456` or `123-456` to make it
     * easier to read out were walked past by a bare six-digit match, and the reader then waited
     * on a dialog that was right in front of it.
     */
    private fun pairingCode(text: String): String? {
        CODE_REGEX.find(text)?.let { return it.value }
        SPACED_CODE_REGEX.find(text)?.let { return it.groupValues[1] + it.groupValues[2] }
        return null
    }

    private fun pair(dialog: PairingDialog) {
        // Wireless pairing and the client below both arrived with Android 11 (API 30), and the
        // client's class does not exist before it. A pairing dialog cannot appear on an older
        // platform, so this is only making that explicit rather than reaching for a class that
        // is not there.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            finish(getString(R.string.cannot_connect_port))
            return
        }
        pairing = true

        scope.launch(Dispatchers.IO) {
            // The dialog's own address when it has one, and the port the device advertises when
            // it does not: the pairing service is on `_adb-tls-pairing._tcp` either way, which
            // is how the notification flow finds it. On Android 17 this is the only way to
            // pair without the user unfolding the dialog's address list first.
            Diag.info(
                TAG,
                "Pairing dialog read: host=${dialog.host}, port=${dialog.port}"
            )
            val endpoint = if (dialog.host != null && dialog.port != null && isLocalAddress(dialog.host)) {
                dialog.host to dialog.port
            } else {
                Diag.info(TAG, "Dialog had no local address, asking the device where pairing is listening")
                discoverPairingEndpoint()
            }
            if (endpoint == null) {
                Diag.warn(TAG, "No pairing endpoint found")
                finish(getString(R.string.cannot_connect_port))
                return@launch
            }
            val (host, port) = endpoint

            val key = try {
                AdbKey(PreferenceAdbKeyStore(ShizukuSettings.getSecretsPreferences()), "shizuku")
            } catch (e: Throwable) {
                Diag.warn(TAG, "Failed to load adb key", e)
                finish(getString(R.string.adb_error_key_store))
                return@launch
            }

            runCatching {
                AdbPairingClient(host, port, dialog.code, key).use { it.start() }
            }
                .onFailure { e ->
                    Diag.warn(TAG, "Pair failed", e)
                    finish(
                        when (e) {
                            is ConnectException -> getString(R.string.cannot_connect_port)
                            is AdbInvalidPairingCodeException -> getString(R.string.paring_code_is_wrong)
                            is AdbKeyException -> getString(R.string.adb_error_key_store)
                            else -> e.localizedMessage ?: e.javaClass.simpleName
                        }
                    )
                }
                .onSuccess { success ->
                    if (!success) {
                        finish(getString(R.string.notification_adb_pairing_failed_title))
                        return@onSuccess
                    }

                    Diag.info(TAG, "Paired from the pairing dialog, starting Shizuku")
                    onPaired()
                }
        }
    }

    private fun onPaired() {
        // The device accepted this app's key, so the home screen stops offering a pairing.
        ShizukuSettings.setAdbPaired(true)
        // The notification-driven search has nothing left to find.
        runCatching { startService(AdbPairingService.stopIntent(this)) }

        // Pairing was the only thing standing between the user and a running Shizuku,
        // so start it instead of sending them back to tap Start again.
        StartStatusReporter.clear()
        toast(getString(R.string.notification_adb_pairing_succeed_text))
        // Not userInitiated: nobody tapped for this one, it is the pairing finishing by itself.
        // A completed pairing is still a reason to replace an attempt already under way: that
        // attempt may have been searching since before the phone was paired.
        ShizukuReceiverStarter.start(
            this,
            reason = "pairing-accessibility",
            replaceInFlight = true
        )

        paired = true
        pairing = false
        // Pairing is done. Staying enabled would keep reading and clicking Settings after
        // the dialog has served its purpose; the app switches the service back on when a
        // new pairing is asked for.
        disableSelf()
    }

    private fun finish(message: String) {
        pairing = false
        Diag.warn(TAG, "Pairing failed: $message")
        StartStatusReporter.failed(message, StartFailureKind.PAIRING)
        toast(message)
    }

    private fun toast(message: String) {
        // Not in [scope]: the message that a pairing worked is shown as the service goes away.
        val app = applicationContext
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        }
    }

    override fun onInterrupt() {}

    /**
     * Logs why the service is going away: this line means it was switched off, while a crash
     * entry in the same log means the process died.
     */
    override fun onUnbind(intent: Intent?): Boolean {
        // Logged so the log can tell a service that was switched off (this line) from one whose
        // process died (no line, and a crash entry instead).
        Diag.info(TAG, "Unbound, paired: $paired")
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AdbPairingAccessibility"

        /** How long a TV user has to reach the pairing dialog before the service gives up. */
        private const val TV_TIMEOUT_MS = 3 * 60_000L

        /**
         * The same on a phone or a watch, counted from the last time pairing was asked for. Longer,
         * because the user may be turning on developer options first.
         */
        private const val TIMEOUT_MS = 10 * 60_000L
        private const val TIMEOUT_BUSY_MS = 60_000L

        /**
         * True when the app enabled the service itself and its first connection should leave
         * Developer options in front.
         *
         * Consumed on connect, so it can neither expire while the system is still binding the
         * service nor swallow a later manual re-enable.
         */
        private val serviceEnabledByApp = AtomicBoolean(false)

        /**
         * Called just before the app writes the enabled-services setting, so the connection
         * that follows leaves the Developer options screen in front.
         */
        @JvmStatic
        fun noteAppEnabledService() {
            serviceEnabledByApp.set(true)
        }

        /** Clears a mark left behind when enabling the service did not stick. */
        @JvmStatic
        fun clearAppEnabledService() {
            serviceEnabledByApp.set(false)
        }

        /** How many times a touch on Settings is followed up, and how far apart. */
        private const val READ_ATTEMPTS = 15
        private const val READ_INTERVAL_MS = 400L

        /** The least time between two reads of the window, however many events arrive. */
        private const val READ_MIN_GAP_MS = 250L

        /** The two rows between Developer options and the dialog, and how often to look. */
        private const val WIRELESS_TEXT = "Wireless debugging"
        private const val PAIR_CODE_TEXT = "Pair device with pairing code"

        /**
         * What the pairing row is called. Phones say "Pair device with pairing code"; Wear OS
         * says "Pair new device", and the drive has to know both or automatic pairing never
         * leaves the Wireless debugging page on a watch.
         */
        private val PAIR_CODE_TEXTS = setOf(
            PAIR_CODE_TEXT,
            "Pair new device",
        )
        private const val PAIRED_DEVICES_TEXT = "Paired devices"
        private const val WIRELESS_TARGET = "wireless"
        private const val PAIR_CODE_TARGET = "pairing-code"
        private const val DRIVE_INITIAL_DELAY_MS = 800L
        private const val DRIVE_INTERVAL_MS = 700L
        private const val DRIVE_EVENT_DELAY_MS = 350L
        private const val DRIVE_ATTEMPTS = 20
        private const val CLICK_DEBOUNCE_MS = 1_500L
        private const val TAP_DURATION_MS = 50L

        /** The connected service, so the app can ask it to drive after opening Settings. */
        @Volatile
        private var instance: AdbPairingAccessibilityService? = null

        /**
         * Asks a connected reader to start driving the Settings rows now.
         *
         * The service otherwise only drives when Android binds it, which happens once. If the
         * service was already on from an earlier attempt, tapping Automatic opened Developer
         * options and nothing followed, because no new connection was made and no event from
         * the watch's settings app was delivered to the service.
         */
        @JvmStatic
        fun drive() {
            val service = instance ?: return
            // A fresh run, even if an earlier one had given up or finished its taps.
            service.driveDone = false
            service.wirelessOpened = false
            service.driveAttempts = 0
            service.armTimeout()
            service.handler.removeCallbacks(service.driveAgain)
            service.handler.postDelayed(service.driveAgain, DRIVE_INITIAL_DELAY_MS)
        }

        /** Long enough for discovery to answer, short enough to report a failure. */
        private const val PAIRING_DISCOVERY_TIMEOUT_MS = 8_000L

        /**
         * The name a settings app carries, which is the whole of what this service reads.
         *
         * Matched by that word rather than against a list of exact packages: every Android puts
         * the pairing dialog in `com.android.settings`, TVs in `com.android.tv.settings`, and an
         * OEM that calls its own something else still says "settings" in the name. The service
         * configuration declares the two known ones, and has to be kept in step - a package it
         * does not name never reaches this method at all.
         */
        private val ALLOWED_SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.android.tv.settings",
            "com.google.android.apps.wearable.settings",
        )

        private fun hostsPairingDialog(packageName: String?): Boolean =
            packageName in ALLOWED_SETTINGS_PACKAGES

        private fun isLocalAddress(host: String): Boolean {
            if (host == "127.0.0.1" || host == "::1" || host == "localhost") return true
            return runCatching {
                java.net.NetworkInterface.getNetworkInterfaces()
                    ?.asSequence()
                    ?.flatMap { it.inetAddresses.asSequence() }
                    ?.any { it.hostAddress?.substringBefore('%') == host } == true
            }.getOrDefault(false)
        }

        private val CODE_REGEX = Regex("""(?<!\d)\d{6}(?!\d)""")
        private val SPACED_CODE_REGEX = Regex("""(?<!\d)(\d{3})[ -]?(\d{3})(?!\d)""")
        private val HOST_PORT_REGEX = Regex("""(\d{1,3}(?:\.\d{1,3}){3})\s*:\s*(\d{2,5})""")
    }
}
