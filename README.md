# Helium Servo Browser

Native Android browser in Kotlin and Jetpack Compose powered by the Servo engine (`v0.8.0`). No Android WebView or Chromium fallback is used.

## Architecture

- **Engine and UI process separation.** The Jetpack Compose application runs in the main Android process without loading native Servo binaries. Servo runs in two bound Android Service processes (`:engine_normal` and on-demand `:engine_private`) behind a typed AIDL contract (`:engine-api`).
- **Zero-readback GPU presentation.** Compose hosts a `SurfaceView` and passes its `Parcelable` `android.view.Surface` over Binder to the active engine process. The Rust engine binds the `ANativeWindow` directly to `WindowRenderingContext` (`surfman` EGL) so WebRender draws to FBO 0 and calls `eglSwapBuffers` with zero CPU pixel readback and balanced `ANativeWindow_release`.
- **Adaptive 0Hz, 60Hz, and 120Hz frame pacing.** A custom `RefreshDriver` requests Android `Choreographer` frames only while observers are active (0Hz when idle) and pairs with `Surface.setFrameRate` plus display mode selection for 60Hz and 120Hz scrolling.
- **Offline ad, tracker, and WebSocket blocking.** `adblock-rust` runs inside Rust `WebViewDelegate::load_web_resource` across all 20 bundled `imputnet/helium-filters` mobile lists and `resources.json` (`PermissionMask(1)` for vetted scriptlets), intercepting HTTP, HTTPS, and WebSocket handshakes before network connection.
- **Private browsing.** Opening a private tab spawns `:engine_private` with `temporary_storage = true` and a fresh UUID directory under `cacheDir`. Closing the last private tab deletes the temporary directory and terminates `:engine_private` with `Process.killProcess`.

## Build variants

- `unpatchedDev`: imports `engine-service/libs/helium-servo-unpatched.aar` (unmodified crates.io `servo = "=0.8.0"`) with local `dev` diagnostics and telemetry.
- `patchedDev`: imports `engine-service/libs/helium-servo-patched.aar` (`servo/servo` `v0.8.0` plus `patches/servo-v0.8.0-helium.patch` adding full `WebView::stop()` and synchronous `document-start` cosmetic/scriptlet injection) with local `dev` diagnostics and telemetry.
- `patchedRelease`: production release APK built from `helium-servo-patched.aar` with R8 minification, zero telemetry classes, and zero outbound cold-start network requests.

## Known upstream Servo v0.8.0 Android limits

- HTML5 `<video>`, `<audio>`, and WebAudio use `servo_media_dummy::DummyBackend` on Android, and Media Source Extensions (MSE) is not yet implemented upstream.
- `LoadStatus` reports four discrete load stages rather than a numeric percentage.

## Verification

Run `scripts/verify-all.sh` after building all three APKs to check DEX symbols (`apkanalyzer`), multi-process isolation, 0Hz idle vsync behavior, live HTTP/WebSocket blocking, scroll frame stats, and engine `SIGKILL` recovery on a connected `arm64-v8a` device.
