package org.servobrowser.api;

oneway interface IBrowserEngineCallback {
    void onUrlChanged(long tabId, String url);
    void onTitleChanged(long tabId, String title);
    void onLoadStatusChanged(long tabId, int statusCode);
    void onHistoryChanged(long tabId, boolean canGoBack, boolean canGoForward);
    void onFullscreenChanged(long tabId, boolean isFullscreen);
    void onImeChanged(long tabId, boolean show, String text, boolean multiline);
    void onBlockedRequest(long tabId, String url, boolean isWebSocket);
    void onNewTabRequested(long sourceTabId, String url);
    void onEngineCrashed(long tabId, String reason);
}
