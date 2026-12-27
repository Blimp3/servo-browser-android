# Servo Browser

Native Android browser in Kotlin and Jetpack Compose powered by the Servo engine (`v0.8.0`). No Android WebView or Chromium fallback is used.

## Architecture

- **Engine and UI process separation.** The Jetpack Compose application runs in the main Android process without loading native Servo binaries. Servo runs in two bound Android Service processes (`:engine_normal` and on-demand `:engine_private`) behind a typed AIDL contract (`:engine-api`).
- **Zero-readback GPU presentation.** Compose hosts a `SurfaceView` and passes its `Parcelable` `android.view.Surface` over Binder to the active engine process. The Rust engine binds the `ANativeWindow` directly to `WindowRenderingContext` (`surfman` EGL) so WebRender draws to FBO 0 and calls `eglSwapBuffers` with zero CPU pixel readback and balanced `ANativeWindow_release`.
- **Adaptive 0Hz, 60Hz, and 120Hz frame pacing.** A custom `RefreshDriver` requests Android `Choreographer` frames only while observers are active (0Hz when idle) and pairs with `Surface.setFrameRate` plus display mode selection for 60Hz and 120Hz scrolling.
- **Offline ad, tracker, and WebSocket blocking.** `adblock-rust` runs inside Rust `WebViewDelegate::load_web_resource` across all 20 bundled `imputnet/helium-filters` mobile lists and `resources.json` (`PermissionMask(1)` for vetted scriptlets), intercepting HTTP, HTTPS, and WebSocket handshakes before network connection.
- **Local pages.** "Open file" in the menu and "Open with" in other apps copy an HTML file to the cache and open it as a `file://` page. Such a page can use WebAssembly and WebGL 2 without a server, when the file itself contains its scripts, its styles and its WebAssembly. The copy lasts until the app closes, a private one until the last private tab closes. Neither history nor bookmarks keep its address.
- **Private browsing.** Opening a private tab spawns `:engine_private` with `temporary_storage = true` and a fresh UUID directory under `cacheDir`. Closing the last private tab deletes the temporary directory and terminates `:engine_private` with `Process.killProcess`.

## Build variants

- `unpatchedDev`: imports `engine-service/libs/servo-browser-unpatched.aar` (unmodified crates.io `servo = "=0.8.0"`) with local `dev` diagnostics and telemetry.
- `patchedDev`: imports `engine-service/libs/servo-browser-patched.aar` (`servo/servo` `v0.8.0` plus `patches/servo-v0.8.0-browser.patch` adding full `WebView::stop()`, synchronous `document-start` cosmetic/scriptlet injection and WebGL 2 corrections) with local `dev` diagnostics and telemetry.
- `patchedRelease`: production release APK built from `servo-browser-patched.aar` with R8 minification, zero telemetry classes, and zero outbound cold-start network requests.

## Known upstream Servo v0.8.0 Android limits

- HTML5 `<video>`, `<audio>`, and WebAudio use `servo_media_dummy::DummyBackend` on Android, and Media Source Extensions (MSE) is not yet implemented upstream.
- WebGL 2 is on here and off by default upstream. `texSubImage3D`, `copyTexSubImage3D` and compressed 3D uploads are missing. Upstream skips about 820 of its 1,180 WebGL 2 conformance pages, and about 170 of the others have a known failure. The patched engine accepts every sampler type, gives no false error for `gl_VertexID` and `gl_InstanceID`, and finishes a canvas picture before the renderer reads it.
- `LoadStatus` reports four discrete load stages rather than a numeric percentage.

## Verification

Run `scripts/verify-all.sh` after building all three APKs to check DEX symbols (`apkanalyzer`), multi-process isolation, 0Hz idle vsync behavior, live HTTP/WebSocket blocking, scroll frame stats, and engine `SIGKILL` recovery on a connected `arm64-v8a` device.

## Mobile baseline

[Mobile baseline](docs/mobile-baseline.md) has the results of the mobile Web Platform Tests, the count of unsafe code and the frame times at 60 Hz and 120 Hz on a Galaxy A53 5G. The harness is in [`bench/`](bench/README.md).

## License

The code of this repository is under the GNU General Public License, version 3 (`GPL-3.0-only`). The text is in `LICENSE`.

Parts from other projects keep their own license:

| Part | Source | License |
| --- | --- | --- |
| Engine | `servo/servo` `v0.8.0` | MPL-2.0 |
| `patches/` | Changes to Servo source files | MPL-2.0 |
| Request blocking | `brave/adblock-rust` | MPL-2.0 |
| `resources.json` | Scriptlets and redirect resources of uBlock Origin | GPL-3.0 |
| `ublock-*.txt`, `adguard-spyware-url.txt` | `uBlockOrigin/uAssets` | GPL-3.0 |
| `adguard-cookies.txt`, `adguard-generic.txt`, `adguard-mobile.txt` | `AdguardTeam/AdguardFilters` | GPL-3.0 |
| `easylist*.txt`, `easyprivacy.txt`, `fanboy-cookiemonster.txt` | EasyList | GPL-3.0 or CC BY-SA 3.0 |
| `helium-*.txt` | `imputnet/helium-services` | AGPL-3.0 |
| `urlhaus-1.txt` | `malware-filter/urlhaus-filter` | CC0-1.0 and MIT |
| `plowe-0.txt` | Peter Lowe's list | McRae GPL, no commercial use |

The files in `engine-service/src/main/assets/helium-filters/` are unmodified copies from `imputnet/helium-filters`. `manifest.json` holds their SHA-256 digests.
