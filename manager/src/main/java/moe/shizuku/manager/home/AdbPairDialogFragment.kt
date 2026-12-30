@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package moe.shizuku.manager.home

import android.annotation.SuppressLint
import android.app.Application
import android.app.Dialog
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build.VERSION_CODES
import android.os.Bundle
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentDialog
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.*
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.ui.theme.ShizukuTheme
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.SettingsHelper
import java.net.ConnectException

@RequiresApi(VERSION_CODES.R)
class AdbPairDialogFragment : DialogFragment() {

    /** Run when the dialog closes, including a successful pairing. */
    var dismissAction: (() -> Unit)? = null

    private val viewModel: ViewModel by activityViewModels()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        // A ComponentDialog owns the lifecycle, so the ComposeView inside it can live in the
        // dialog window without looking for owners on an activity view tree.
        val dialog = ComponentDialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val content = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            setContent {
                ShizukuTheme {
                    AdbPairDialogPanel(
                        viewModel = viewModel,
                        onDismiss = { dismissAllowingStateLoss() }
                    )
                }
            }
        }
        dialog.setContentView(content)
        return dialog
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (EnvironmentUtils.isWatch()) {
                val metrics = resources.displayMetrics
                val side = (minOf(metrics.widthPixels, metrics.heightPixels) - 48 * metrics.density).toInt()
                setGravity(Gravity.CENTER)
                setLayout(side, side)
            } else {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            }
        }
    }

    fun show(fragmentManager: FragmentManager) {
        if (fragmentManager.isStateSaved) return
        show(fragmentManager, javaClass.simpleName)
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        dismissAction?.invoke()
    }
}

/** Marker for a LiveData that has not produced a pairing result yet. */
private val NoResult = Any()

@Composable
private fun AdbPairDialogPanel(
    viewModel: ViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val watch = LocalWatch.current

    var pairingCode by rememberSaveable { mutableStateOf("") }
    var portText by rememberSaveable { mutableStateOf("") }
    var codeError by remember { mutableStateOf<String?>(null) }
    var portError by remember { mutableStateOf<String?>(null) }

    // Discovery normally fills the port in. When it finds nothing, the port shown in the
    // system pairing dialog can be typed instead, so the field stays usable either way.
    val discoveredPort by viewModel.port.observeAsState()
    LaunchedEffect(discoveredPort) {
        val port = discoveredPort
        if (port != null && port > 0 && portText.isEmpty()) {
            portText = port.toString()
        }
    }

    // A null result means pairing succeeded and the dialog can close; an error is shown on
    // the field it belongs to. NoResult is the state before OK was ever pressed.
    val result: Any? by viewModel.result.observeAsState(initial = NoResult)
    LaunchedEffect(result) {
        when (val value = result) {
            NoResult -> Unit
            null -> onDismiss()
            is ConnectException -> portError = context.getString(R.string.cannot_connect_port)
            is AdbInvalidPairingCodeException -> codeError = context.getString(R.string.paring_code_is_wrong)
            is AdbKeyException -> Toast.makeText(
                context,
                context.getString(R.string.adb_error_key_store),
                Toast.LENGTH_LONG
            ).apply { setGravity(Gravity.CENTER, 0, 0) }.show()
        }
    }

    fun submit() {
        val port = portText.toIntOrNull() ?: -1
        if (port > 65535 || port < 1) {
            portError = context.getString(R.string.dialog_adb_invalid_port)
            return
        }
        viewModel.run(port, pairingCode)
    }

    val content: @Composable (Modifier) -> Unit = { scrollModifier ->
        Text(
            stringResource(R.string.dialog_adb_pairing_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(16.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(scrollModifier)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.dialog_adb_pairing_message_manual),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = { SettingsHelper.launchOrHighlightWirelessDebugging(context) },
                shapes = ButtonDefaults.shapes()
            ) {
                Text(stringResource(R.string.adb_pairing_developer_options))
            }
            // The label shrinks to fit the field when the translation is long.
            OutlinedTextField(
                shape = OutlinedTextFieldDefaults.roundedShape,
                value = pairingCode,
                onValueChange = { value ->
                    codeError = null
                    pairingCode = value.filter { it.isDigit() }.take(6)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.dialog_adb_pairing_paring_code)) },
                supportingText = codeError?.let { message -> { Text(message) } },
                isError = codeError != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            OutlinedTextField(
                shape = OutlinedTextFieldDefaults.roundedShape,
                value = portText,
                onValueChange = { value ->
                    portError = null
                    portText = value.filter { it.isDigit() }.take(5)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.dialog_adb_port)) },
                supportingText = portError?.let { message -> { Text(message) } },
                isError = portError != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
            PillButton(onClick = { submit() }) {
                Text(stringResource(android.R.string.ok))
            }
        }
    }

    if (watch) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = MaterialTheme.shapes.largeIncreased,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Let the fields scroll while the buttons stay pinned at the bottom.
                content(Modifier.weight(1f))
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    // Wrap the fields when there is room and scroll them when there is not.
                    content(Modifier.weight(1f, fill = false))
                }
            }
        }
    }
}

@SuppressLint("NewApi")
class ViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = getApplication<Application>().applicationContext

    private val _result = MutableLiveData<Throwable?>()
    val result = _result as LiveData<Throwable?>

    private val _port = MutableLiveData<Int>()
    val port = _port as LiveData<Int>

    @Volatile
    private var resolvedHost: String = "127.0.0.1"

    private val adbMdns: AdbMdns = AdbMdns(appContext, AdbMdns.TLS_PAIRING) {
        if (it.second > 0) resolvedHost = it.first
        _port.postValue(it.second)
    }

    init {
        adbMdns.start()
    }

    fun run(port: Int, password: String) {
        // Tied to the view model: a dialog that closes takes its pairing attempt with it, so a
        // late success cannot start the server after the user gave up.
        viewModelScope.launch(Dispatchers.IO) {
            val host = resolvedHost

            val key = try {
                AdbKey(PreferenceAdbKeyStore(ShizukuSettings.getPreferences()), AdbKey.KEY_NAME)
            } catch (e: Throwable) {
                e.printStackTrace()
                _result.postValue(AdbKeyException(e))
                return@launch
            }

            runCatching {
                AdbPairingClient(host, port, password, key).use { it.start() }
            }.onFailure {
                _result.postValue(it)
                it.printStackTrace()
            }.onSuccess {
                if (!it) return@onSuccess

                // The device accepted this app's key, so a pairing there is no longer offered.
                ShizukuSettings.setAdbPaired(true)
                // And the pairing was the last thing between the user and a start, so start
                // instead of sending them back to tap Start again.
                ShizukuReceiverStarter.start(
                    appContext,
                    reason = "pairing-dialog",
                    startMethod = ShizukuSettings.StartMethod.WIRELESS,
                    replaceInFlight = true
                )
                _result.postValue(null)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        adbMdns.stop()
    }
}
