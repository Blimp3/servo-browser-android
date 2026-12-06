-keep class org.servobrowser.api.** { *; }
-keep interface org.servobrowser.api.** { *; }
-keep class org.servobrowser.engine.NativeServoEngine { *; }
-keep interface org.servobrowser.engine.NativeServoEngine$Callbacks { *; }
-keep class org.servobrowser.engine.NormalEngineService { *; }
-keep class org.servobrowser.engine.PrivateEngineService { *; }

# Strip all debug logging in release builds.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
