package org.servobrowser.browser.diagnostics

import android.content.Context
import kotlinx.coroutines.flow.StateFlow
import org.servobrowser.api.RefreshRateMode

data class DevTelemetryState(
    val enabled: Boolean = false,
    val engineFlavor: String = "",
    val normalEnginePid: Int = -1,
    val privateEnginePid: Int = -1,
    val privateConfigDir: String = "",
    val selectedRefreshMode: RefreshRateMode = RefreshRateMode.AUTO,
    val observedDisplayHz: Float = 0f,
    val recentBlockedEvents: List<String> = emptyList(),
    val lastNativeJson: String = "{}",
    val crashRecoveries: Int = 0,
    val surfaceAttachCalls: Int = 0,
    val surfaceDetachCalls: Int = 0,
)

interface DiagnosticsBridge {
    val isDevEnabled: Boolean
    val state: StateFlow<DevTelemetryState>

    fun install(context: Context, dumpProvider: () -> String)
    fun recordProcessInfo(normalPid: Int, privatePid: Int, privateConfigDir: String, variant: String)
    fun recordRefreshRate(mode: RefreshRateMode, observedHz: Float)
    fun recordBlockedRequest(url: String, isWebSocket: Boolean)
    fun recordSurfaceAttach()
    fun recordSurfaceDetach()
    fun recordCrashRecovery(reason: String)
    fun updateNativeDiagnosticsJson(json: String)
}
