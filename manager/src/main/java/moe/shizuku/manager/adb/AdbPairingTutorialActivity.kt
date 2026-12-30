@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package moe.shizuku.manager.adb

import android.app.AppOpsManager
import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import moe.shizuku.manager.ui.component.ExpressiveTopAppBar
import moe.shizuku.manager.ui.component.IconButton
import moe.shizuku.manager.ui.component.expressiveTopAppBarScroll
import moe.shizuku.manager.ui.component.rememberExpressiveTopAppBarFlexible
import moe.shizuku.manager.ui.component.rememberExpressiveTopAppBarScrollBehavior
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.home.AdbPairDialogFragment
import moe.shizuku.manager.start.localHotspotPermission
import moe.shizuku.manager.start.localNetworkPermission
import moe.shizuku.manager.start.needsLocalHotspotPermissionFor
import moe.shizuku.manager.ui.theme.ShizukuTheme
import moe.shizuku.manager.utils.SettingsHelper
import moe.shizuku.manager.utils.SettingsPage
import rikka.compatibility.DeviceCompatibility

@RequiresApi(Build.VERSION_CODES.R)
class AdbPairingTutorialActivity : AppActivity() {

    companion object {
        private const val EXTRA_PAIR_IN_APP = "moe.shizuku.manager.extra.PAIR_IN_APP"
        private const val PAIR_DIALOG_TAG = "in_app_pair_dialog"

        /** The manual choice with legacy pairing on: the code is typed in a dialog here. */
        fun inAppPairingIntent(context: Context): Intent =
            Intent(context, AdbPairingTutorialActivity::class.java)
                .putExtra(EXTRA_PAIR_IN_APP, true)
    }

    private var notificationEnabled by mutableStateOf(false)
    private var pairInApp = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val context = this

        pairInApp = intent.getBooleanExtra(EXTRA_PAIR_IN_APP, false)
        if (pairInApp) {
            // The tutorial describes the notification flow, which this mode exists to avoid.
            // The permissions are still needed for discovery, so ask for them first and then
            // go straight to the code dialog.
            startInAppPairing()
            return
        }

        enableEdgeToEdge()
        notificationEnabled = isNotificationEnabled()

        if (notificationEnabled) {
            startPairingService()
        }

        setContent {
            ShizukuTheme {
                AdbPairingTutorialScreen(
                    notificationEnabled = notificationEnabled,
                    miui = DeviceCompatibility.isMiui(),
                    onBack = { finish() },
                    onDeveloperOptions = {
                        SettingsHelper.launchOrHighlightWirelessDebugging(context)
                    },
                    onNotificationSettings = {
                        SettingsPage.Notifications.NotificationSettings.launch(context)
                    }
                )
            }
        }
    }

    private fun isNotificationEnabled(): Boolean {
        val context = this

        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = nm.getNotificationChannel(AdbPairingService.NOTIFICATION_CHANNEL)
        return nm.areNotificationsEnabled() &&
                (channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE)
    }

    override fun onResume() {
        super.onResume()
        if (pairInApp) return

        val newNotificationEnabled = isNotificationEnabled()
        if (newNotificationEnabled != notificationEnabled) {
            notificationEnabled = newNotificationEnabled

            if (newNotificationEnabled) {
                startPairingService()
            }
        }
    }

    private val startPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // Start pairing whether or not the grants succeeded; a denial simply means
            // discovery/connect will fail and the service surfaces the error.
            if (pairInApp) showPairDialog() else doStartPairingService()
        }

    private fun startPairingService() {
        val missing = missingPairingPermissions()
        if (missing.isEmpty()) {
            doStartPairingService()
        } else {
            startPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    /**
     * Shared with the permissions page, which can grant them before pairing is reached.
     * Pairing always discovers over the local network; the hotspot is needed only for a
     * following no-network (or forced-wireless) start, and asking here means that start does
     * not have to wait for an activity later.
     */
    private fun missingPairingPermissions(): List<String> {
        val method = ShizukuSettings.getStartMethod()
        return listOfNotNull(
            localNetworkPermission()?.takeIf {
                checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            },
            localHotspotPermission()?.takeIf { needsLocalHotspotPermissionFor(method) }
        ).distinct()
    }

    private fun startInAppPairing() {
        val missing = missingPairingPermissions()
        if (missing.isEmpty()) {
            showPairDialog()
        } else {
            startPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun showPairDialog() {
        if (isFinishing || supportFragmentManager.isStateSaved) return

        // After a configuration change the fragment manager restores the dialog, and the
        // callback held by the old instance is gone. Reuse that instance instead of showing
        // a second dialog on top of it, and attach the callback again so closing it still
        // finishes the activity.
        val restored = supportFragmentManager
            .findFragmentByTag(PAIR_DIALOG_TAG) as? AdbPairDialogFragment
        val dialog = restored ?: AdbPairDialogFragment()
        dialog.dismissAction = { finish() }
        if (restored == null) {
            dialog.show(supportFragmentManager, PAIR_DIALOG_TAG)
        }
    }

    private fun doStartPairingService() {
        val intent = AdbPairingService.startIntent(this)
        try {
            startForegroundService(intent)
        } catch (e: Throwable) {
            Log.e(AppConstants.TAG, "startForegroundService", e)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && e is ForegroundServiceStartNotAllowedException
            ) {
                val mode = getSystemService(AppOpsManager::class.java)
                    .noteOpNoThrow("android:start_foreground", android.os.Process.myUid(), packageName, null, null)
                if (mode == AppOpsManager.MODE_ERRORED) {
                    Toast.makeText(this, "OP_START_FOREGROUND is denied. What are you doing?", Toast.LENGTH_LONG).show()
                }
                startService(intent)
            }
        }
    }
}

@Composable
private fun AdbPairingTutorialScreen(
    notificationEnabled: Boolean,
    miui: Boolean,
    onBack: () -> Unit,
    onDeveloperOptions: () -> Unit,
    onNotificationSettings: () -> Unit
) {
    val topBarFlexible = rememberExpressiveTopAppBarFlexible()
    val topBarScrollBehavior = rememberExpressiveTopAppBarScrollBehavior()
    Scaffold(
        modifier = Modifier.expressiveTopAppBarScroll(topBarScrollBehavior, topBarFlexible),
        topBar = {
            ExpressiveTopAppBar(
                flexible = topBarFlexible,
                scrollBehavior = topBarScrollBehavior,
                title = { Text(stringResource(R.string.adb_pairing)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (notificationEnabled) {
                TutorialCard(
                    icon = R.drawable.ic_outline_notifications_active_24,
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Text(
                        stringResource(R.string.adb_pairing_tutorial_content_notification),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                TutorialCard(
                    icon = R.drawable.ic_outline_info_24,
                    container = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ) {
                    Text(
                        stringResource(R.string.adb_pairing_tutorial_content_notification_blocked),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onNotificationSettings,
                        shapes = ButtonDefaults.shapes(shape = CircleShape),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_outline_open_in_new_24),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.notification_settings))
                    }
                }
            }

            if (notificationEnabled) {
                TutorialCard(
                    icon = R.drawable.ic_help_outline_24dp,
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Text(
                        stringResource(R.string.adb_pairing_tutorial_content_network),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.adb_pairing_tutorial_content_network_limation_not_foreground),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (miui) {
                TutorialCard(
                    icon = R.drawable.ic_warning_24,
                    container = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ) {
                    Text(
                        stringResource(R.string.adb_pairing_tutorial_content_miui),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.adb_pairing_tutorial_content_miui_2),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (notificationEnabled) {
                TutorialStep(
                    icon = R.drawable.ic_numeric_1_circle_outline_24,
                    text = stringResource(R.string.adb_pairing_tutorial_content_steps)
                ) {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onDeveloperOptions,
                        shapes = ButtonDefaults.shapes(shape = CircleShape)
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_outline_open_in_new_24),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.adb_pairing_developer_options))
                    }
                }
                TutorialStep(
                    icon = R.drawable.ic_numeric_2_circle_outline_24,
                    text = stringResource(R.string.adb_pairing_tutorial_content_enter_pairing_code)
                )
                TutorialStep(
                    icon = R.drawable.ic_numeric_3_circle_outline_24,
                    text = stringResource(R.string.adb_pairing_tutorial_content_finish)
                )
            }
        }
    }
}

@Composable
private fun TutorialCard(
    @DrawableRes icon: Int,
    container: Color,
    contentColor: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = container,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), content = content)
        }
    }
}

@Composable
private fun TutorialStep(
    @DrawableRes icon: Int,
    text: String,
    extra: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(32.dp)
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            extra?.invoke()
        }
    }
}
