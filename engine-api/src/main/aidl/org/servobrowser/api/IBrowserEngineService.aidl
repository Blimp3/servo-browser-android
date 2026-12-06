package org.servobrowser.api;

import android.view.Surface;
import org.servobrowser.api.IBrowserEngineCallback;

interface IBrowserEngineService {
    void registerCallback(IBrowserEngineCallback callback);
    void unregisterCallback(IBrowserEngineCallback callback);
    boolean initEngine(boolean isDevBuild, boolean adblockEnabled);
    boolean attachSurface(in Surface surface, int width, int height, float dpiScale);
    void detachSurface();
    void resizeSurface(int width, int height, float dpiScale);
    void createTab(long tabId, String initialUrl);
    void destroyTab(long tabId);
    void setActiveTab(long tabId);
    void loadUrl(long tabId, String url);
    void reload(long tabId);
    void stop(long tabId);
    void goBack(long tabId);
    void goForward(long tabId);
    void setTheme(boolean isDark);
    void exitFullscreen(long tabId);
    void setAdblockEnabled(boolean enabled);
    void setSiteAdblockAllowed(String host, boolean allowed);
    void onTouch(int action, int pointerId, float x, float y);
    void onScroll(float dx, float dy, float x, float y);
    void onPinchZoom(float delta, float cx, float cy);
    void onImeCommit(String text);
    void onImeCompose(String text);
    void onImeDismiss();
    void onKey(int keyCode, int unicodeChar, boolean isDown);
    String getDiagnosticsJson();
    String getEngineVariant();
    int getProcessPid();
    String getConfigDirPath();
    void shutdownAndWipe();
}
