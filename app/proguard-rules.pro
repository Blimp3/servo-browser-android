-keep class org.heliumservo.api.** { *; }
-keep interface org.heliumservo.api.** { *; }
-keep class org.heliumservo.engine.NativeServoEngine { *; }
-keep interface org.heliumservo.engine.NativeServoEngine$Callbacks { *; }
-keep class org.heliumservo.engine.NormalEngineService { *; }
-keep class org.heliumservo.engine.PrivateEngineService { *; }

# Strip all debug logging in release builds.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
