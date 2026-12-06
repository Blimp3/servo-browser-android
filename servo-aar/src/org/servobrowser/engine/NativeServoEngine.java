package org.servobrowser.engine;

import android.view.Surface;

public final class NativeServoEngine {
    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("servo_browser");
    }

    public interface Callbacks {
        void onWakeup();
        void onRequestVsync();
        void onUrlChanged(long tabId, String url);
        void onTitleChanged(long tabId, String title);
        void onLoadStatusChanged(long tabId, int statusCode);
        void onHistoryChanged(long tabId, boolean canGoBack, boolean canGoForward);
        void onFullscreenChanged(long tabId, boolean isFullscreen);
        void onImeChanged(long tabId, boolean show, String text, boolean multiline);
        void onBlockedRequest(long tabId, String url, boolean isWebSocket);
        void onNewTabRequested(long sourceTabId, String url);
        void onCrashed(long tabId, String reason);
    }

    private NativeServoEngine() {}

    public static native void nativeInit(
        String configDir,
        boolean temporaryStorage,
        boolean isDevBuild,
        String filtersDir,
        Callbacks callbacks
    );

    public static native boolean nativeAttachSurface(
        Surface surface,
        int width,
        int height,
        float dpiScale
    );

    public static native void nativeDetachSurface();

    public static native void nativeResize(int width, int height, float dpiScale);

    public static native void nativeCreateTab(long tabId, String initialUrl);

    public static native void nativeDestroyTab(long tabId);

    public static native void nativeSetActiveTab(long tabId);

    public static native void nativeLoadUrl(long tabId, String url);

    public static native void nativeReload(long tabId);

    public static native void nativeStop(long tabId);

    public static native void nativeGoBack(long tabId);

    public static native void nativeGoForward(long tabId);

    public static native void nativeSetTheme(boolean isDark);

    public static native void nativeExitFullscreen(long tabId);

    public static native void nativeSetAdblockEnabled(boolean enabled);

    public static native void nativeSetSiteAdblockAllowed(String host, boolean allowed);

    public static native void nativeOnTouch(int action, int pointerId, float x, float y);

    public static native void nativeOnScroll(float dx, float dy, float x, float y);

    public static native void nativeOnPinchZoom(float delta, float cx, float cy);

    public static native void nativeOnImeCommit(String text);

    public static native void nativeOnImeCompose(String text);

    public static native void nativeOnImeDismiss();

    public static native void nativeOnKey(int keyCode, int unicodeChar, boolean isDown);

    public static native void nativePerformUpdates();

    public static native void nativeOnVsync();

    public static native String nativeGetDiagnosticsJson();

    public static native String nativeEngineVariant();
}
