package org.servobrowser.browser.diagnostics

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.servobrowser.api.RefreshRateMode
import org.servobrowser.browser.BuildConfig
import java.io.File

object DiagnosticsFactory {
    fun create(): DiagnosticsBridge = DevDiagnosticsImpl()
}

class DevDiagnosticsImpl : DiagnosticsBridge {
    override val isDevEnabled: Boolean = true

    private val _state = MutableStateFlow(
        DevTelemetryState(
            enabled = true,
            engineFlavor = BuildConfig.ENGINE_FLAVOR,
        ),
    )
    override val state: StateFlow<DevTelemetryState> = _state.asStateFlow()

    private var installed = false
    private var appContext: Context? = null
    private var dumpProvider: (() -> String)? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_DUMP_METRICS) {
                val payload = dumpProvider?.invoke() ?: "{}"
                Log.i(TAG, "DEV_METRICS_JSON=$payload")
                runCatching {
                    val outFile = File(context.cacheDir, "dev_metrics_latest.json")
                    outFile.writeText(payload)
                }
            }
        }
    }

    override fun install(context: Context, dumpProvider: () -> String) {
        if (installed) return
        installed = true
        this.appContext = context.applicationContext
        this.dumpProvider = dumpProvider
        val filter = IntentFilter(ACTION_DUMP_METRICS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.applicationContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.applicationContext.registerReceiver(receiver, filter)
        }
        Log.i(TAG, "Dev diagnostics telemetry initialized flavor=${BuildConfig.ENGINE_FLAVOR}")
    }

    override fun recordProcessInfo(normalPid: Int, privatePid: Int, privateConfigDir: String, variant: String) {
        _state.update {
            it.copy(
                engineFlavor = variant.ifBlank { it.engineFlavor },
                normalEnginePid = normalPid,
                privateEnginePid = privatePid,
                privateConfigDir = privateConfigDir,
            )
        }
        Log.i(TAG, "Engine processes normalPid=$normalPid privatePid=$privatePid variant=$variant")
    }

    override fun recordRefreshRate(mode: RefreshRateMode, observedHz: Float) {
        _state.update { it.copy(selectedRefreshMode = mode, observedDisplayHz = observedHz) }
        Log.i(TAG, "RefreshMode=${mode.name} observedDisplayHz=$observedHz")
    }

    override fun recordBlockedRequest(url: String, isWebSocket: Boolean) {
        val tag = if (isWebSocket) "[WS]" else "[HTTP]"
        val entry = "$tag $url"
        _state.update { current ->
            current.copy(recentBlockedEvents = (listOf(entry) + current.recentBlockedEvents).take(40))
        }
        Log.i(TAG, "Blocked $entry")
    }

    override fun recordSurfaceAttach() {
        _state.update { it.copy(surfaceAttachCalls = it.surfaceAttachCalls + 1) }
    }

    override fun recordSurfaceDetach() {
        _state.update { it.copy(surfaceDetachCalls = it.surfaceDetachCalls + 1) }
    }

    override fun recordCrashRecovery(reason: String) {
        _state.update { it.copy(crashRecoveries = it.crashRecoveries + 1) }
        Log.w(TAG, "Engine crash recovery count=${_state.value.crashRecoveries} reason=$reason")
    }

    override fun updateNativeDiagnosticsJson(json: String) {
        _state.update { it.copy(lastNativeJson = json) }
    }

    companion object {
        const val TAG = "ServoBrowserDev"
        const val ACTION_DUMP_METRICS = "org.servobrowser.DEV_DUMP_METRICS"
    }
}
