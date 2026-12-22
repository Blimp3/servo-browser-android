package org.servobrowser.browser.diagnostics

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.system.Os
import android.view.WindowManager
import org.servobrowser.browser.BrowserApplication
import java.io.File

class DevBrowserApplication : BrowserApplication() {
    override fun onCreate() {
        super.onCreate()
        val hosts = File(filesDir, "wpt-hosts")
        if (!hosts.exists()) return
        // Android has no per-app hosts file, and the Web Platform Tests need web-platform.test
        // to reach the test server. Servo reads HOST_FILE when it resolves its first host.
        Os.setenv("HOST_FILE", hosts.path, true)
        registerActivityLifecycleCallbacks(KeepScreenOn)
    }
}

private object KeepScreenOn : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
