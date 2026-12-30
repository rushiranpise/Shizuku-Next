@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.manage.PrivateDns
import moe.shizuku.manager.service.PrivateDnsTileService
import moe.shizuku.manager.start.canWriteSecureSettings
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.theme.ShizukuTheme
import moe.shizuku.manager.utils.AppLocale

/**
 * The chooser a tap on the Private DNS tile opens, and the screen the tile's long press goes to.
 *
 * It is a dialog over the shade rather than a page: picking a DNS is a small choice and the phone
 * goes straight back to what it was doing. The same choices live in the app's Private DNS screen;
 * "Manage profiles" opens that screen for adding, editing, importing and exporting.
 */
class PrivateDnsPickerActivity : FragmentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The preferences action is answered for the whole package. A long press on any of the
        // other Shizuku tiles used to open App Info; it still does, and only the Private DNS
        // tile's long press lands in this chooser.
        if (!isPrivateDnsTileRequest(intent)) {
            openAppInfo()
            return
        }

        if (!PrivateDns.isSupported()) {
            Toast.makeText(this, R.string.private_dns_unsupported, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Long press and direct starts can reach this activity from the lock screen. The same
        // secure-tile rule the tile applies to a tap applies to the chooser it opens.
        if (ShizukuSettings.getSecureQuickTiles() && keyguardLocked()) {
            Toast.makeText(this, R.string.lab_switch_locked, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        enableEdgeToEdge()
        setContent {
            ShizukuTheme {
                PrivateDnsPicker()
            }
        }
    }

    private fun isPrivateDnsTileRequest(intent: Intent?): Boolean {
        if (intent == null) return true
        val component = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME)
        }
        val className = component?.className
            ?: intent.getStringExtra(Intent.EXTRA_COMPONENT_NAME)
            ?: return true
        val target = ComponentName(this, PrivateDnsTileService::class.java)
        return className == target.className || className == target.flattenToString()
    }

    private fun openAppInfo() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        finish()
    }

    private fun keyguardLocked(): Boolean =
        (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
}

private fun keyguardLocked(context: Context): Boolean =
    (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true

@Composable
private fun PrivateDnsPicker() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var loaded by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf<PrivateDns.State?>(null) }
    var profiles by remember { mutableStateOf(emptyList<PrivateDns.Profile>()) }
    var canWrite by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }

    LaunchedEffect(version) {
        val read = withContext(Dispatchers.IO) {
            Triple(
                PrivateDns.readState(context),
                PrivateDns.profiles(),
                runCatching { context.canWriteSecureSettings() }.getOrDefault(false)
            )
        }
        state = read.first
        profiles = read.second
        canWrite = read.third
        loaded = true
    }

    fun finish() {
        (context as? FragmentActivity)?.finish()
    }

    fun choose(target: PrivateDns.State, label: String) {
        if (busy) return
        if (ShizukuSettings.getSecureQuickTiles() && keyguardLocked(context)) {
            Toast.makeText(context, R.string.lab_switch_locked, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        scope.launch {
            busy = true
            val ok = withContext(Dispatchers.IO) {
                PrivateDns.applyState(context.applicationContext, target)
            }
            busy = false
            if (ok) {
                Toast.makeText(
                    context,
                    context.getString(R.string.private_dns_applied, label),
                    Toast.LENGTH_SHORT
                ).show()
                finish()
            } else {
                Toast.makeText(
                    context,
                    R.string.private_dns_apply_failed,
                    Toast.LENGTH_SHORT
                ).show()
                version++
            }
        }
    }

    fun manageProfiles() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(AppConstants.EXTRA_OPEN_PRIVATE_DNS, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        context.startActivity(intent)
        finish()
    }

    if (!loaded) {
        AppAlertDialog(
            onDismissRequest = { finish() },
            title = { Text(stringResource(R.string.private_dns_tile_picker_title)) },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingIndicator()
                }
            },
            confirmButton = {}
        )
        return
    }

    val sorted = remember(profiles) { PrivateDns.sortedProfiles(profiles) }

    AppAlertDialog(
        onDismissRequest = { if (!busy) finish() },
        title = { Text(stringResource(R.string.private_dns_tile_picker_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = privateDnsSummary(state, profiles),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )

                if (!canWrite) {
                    Text(
                        text = stringResource(R.string.private_dns_needs_permission),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }

                ChoiceRow(
                    selected = state?.mode == PrivateDns.Mode.OFF,
                    label = stringResource(R.string.private_dns_off),
                    supporting = stringResource(R.string.private_dns_off_summary),
                    enabled = !busy,
                    onClick = {
                        choose(
                            PrivateDns.State(PrivateDns.Mode.OFF),
                            context.getString(R.string.private_dns_off)
                        )
                    }
                )

                ChoiceRow(
                    selected = state?.mode == PrivateDns.Mode.AUTO,
                    label = stringResource(R.string.private_dns_auto),
                    supporting = stringResource(R.string.private_dns_auto_summary),
                    enabled = !busy,
                    onClick = {
                        choose(
                            PrivateDns.State(PrivateDns.Mode.AUTO),
                            context.getString(R.string.private_dns_auto)
                        )
                    }
                )

                if (sorted.isEmpty()) {
                    Text(
                        text = stringResource(R.string.private_dns_picker_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                    )
                } else {
                    sorted.forEach { profile ->
                        ChoiceRow(
                            selected = PrivateDns.isActive(state, profile),
                            label = profile.name,
                            supporting = profile.hostname,
                            enabled = !busy,
                            onClick = {
                                choose(
                                    PrivateDns.State(PrivateDns.Mode.HOSTNAME, profile.hostname),
                                    profile.name
                                )
                            }
                        )
                    }
                }

                SegmentedCard(modifier = Modifier.padding(top = 8.dp)) {
                    SegmentedListItem(
                        headlineContent = {
                            Text(stringResource(R.string.private_dns_picker_manage))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.private_dns_picker_manage_summary))
                        },
                        enabled = !busy,
                        onClick = { manageProfiles() }
                    )
                }
            }
        },
        confirmButton = {
            PillButtonQuiet(
                onClick = { if (!busy) finish() },
                enabled = !busy
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
