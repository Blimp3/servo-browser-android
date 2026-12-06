package org.servobrowser.browser.diagnostics

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.servobrowser.api.RefreshRateMode

object DiagnosticsFactory {
    fun create(): DiagnosticsBridge = ReleaseDiagnosticsImpl
}

private object ReleaseDiagnosticsImpl : DiagnosticsBridge {
    override val isDevEnabled: Boolean = false
    override val state: StateFlow<DevTelemetryState> = MutableStateFlow(DevTelemetryState(enabled = false))

    override fun install(context: Context, dumpProvider: () -> String) {}
    override fun recordProcessInfo(normalPid: Int, privatePid: Int, privateConfigDir: String, variant: String) {}
    override fun recordRefreshRate(mode: RefreshRateMode, observedHz: Float) {}
    override fun recordBlockedRequest(url: String, isWebSocket: Boolean) {}
    override fun recordSurfaceAttach() {}
    override fun recordSurfaceDetach() {}
    override fun recordCrashRecovery(reason: String) {}
    override fun updateNativeDiagnosticsJson(json: String) {}
}
