#![allow(non_snake_case)]

mod adblock_engine;
mod engine;
mod metrics;
mod refresh_driver;
mod render_surface;

// Use jemalloc on Android ARM64 to avoid tagged-pointer crashes in SpiderMonkey.
use servo_allocator as _;

use crate::engine::{BrowserEngine, EngineCallbacks};
use android_logger::{Config, FilterBuilder};
use jni::errors::Error;
use jni::objects::{Global, JClass, JObject, JString, JValue, JValueOwned};
use jni::sys::{jboolean, jfloat, jint, jlong, jobject, jstring};
use jni::{Env, EnvUnowned, JavaVM, jni_sig, jni_str};
use log::{LevelFilter, warn};
use std::cell::RefCell;
use std::path::PathBuf;
use std::sync::{Arc, OnceLock};

thread_local! {
    static ENGINE: RefCell<Option<BrowserEngine>> = const { RefCell::new(None) };
}

static CALLBACK_OBJECT: OnceLock<Global<JObject<'static>>> = OnceLock::new();

#[unsafe(no_mangle)]
pub extern "C" fn android_main() {}

struct JniCallbacks {
    jvm: JavaVM,
}

fn new_jstring<'local>(env: &mut Env<'local>, value: &str) -> Result<JValueOwned<'local>, Error> {
    Ok(JValueOwned::Object(env.new_string(value)?.into()))
}

impl JniCallbacks {
    fn callback(&self) -> Option<&'static JObject<'static>> {
        CALLBACK_OBJECT.get().map(|g| g.as_ref())
    }
}

impl EngineCallbacks for JniCallbacks {
    fn on_wakeup(&self) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| {
            env.call_method(cb, jni_str!("onWakeup"), jni_sig!("()V"), &[])
                .map(|_| ())
        });
    }

    fn on_request_vsync(&self) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| {
            env.call_method(cb, jni_str!("onRequestVsync"), jni_sig!("()V"), &[])
                .map(|_| ())
        });
    }

    fn on_url_changed(&self, tab_id: i64, url: &str) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            let s = new_jstring(env, url)?;
            env.call_method(
                cb,
                jni_str!("onUrlChanged"),
                jni_sig!("(JLjava/lang/String;)V"),
                &[JValue::Long(tab_id), (&s).into()],
            )?;
            Ok(())
        });
    }

    fn on_title_changed(&self, tab_id: i64, title: &str) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            let s = new_jstring(env, title)?;
            env.call_method(
                cb,
                jni_str!("onTitleChanged"),
                jni_sig!("(JLjava/lang/String;)V"),
                &[JValue::Long(tab_id), (&s).into()],
            )?;
            Ok(())
        });
    }

    fn on_load_status_changed(&self, tab_id: i64, status: i32) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            env.call_method(
                cb,
                jni_str!("onLoadStatusChanged"),
                jni_sig!("(JI)V"),
                &[JValue::Long(tab_id), JValue::Int(status)],
            )?;
            Ok(())
        });
    }

    fn on_history_changed(&self, tab_id: i64, can_go_back: bool, can_go_forward: bool) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            env.call_method(
                cb,
                jni_str!("onHistoryChanged"),
                jni_sig!("(JZZ)V"),
                &[
                    JValue::Long(tab_id),
                    JValue::Bool(can_go_back as jboolean),
                    JValue::Bool(can_go_forward as jboolean),
                ],
            )?;
            Ok(())
        });
    }

    fn on_fullscreen_changed(&self, tab_id: i64, is_fullscreen: bool) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            env.call_method(
                cb,
                jni_str!("onFullscreenChanged"),
                jni_sig!("(JZ)V"),
                &[JValue::Long(tab_id), JValue::Bool(is_fullscreen as jboolean)],
            )?;
            Ok(())
        });
    }

    fn on_ime_changed(&self, tab_id: i64, show: bool, text: &str, multiline: bool) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            let s = new_jstring(env, text)?;
            env.call_method(
                cb,
                jni_str!("onImeChanged"),
                jni_sig!("(JZLjava/lang/String;Z)V"),
                &[
                    JValue::Long(tab_id),
                    JValue::Bool(show as jboolean),
                    (&s).into(),
                    JValue::Bool(multiline as jboolean),
                ],
            )?;
            Ok(())
        });
    }

    fn on_blocked_request(&self, tab_id: i64, url: &str, is_websocket: bool) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            let s = new_jstring(env, url)?;
            env.call_method(
                cb,
                jni_str!("onBlockedRequest"),
                jni_sig!("(JLjava/lang/String;Z)V"),
                &[
                    JValue::Long(tab_id),
                    (&s).into(),
                    JValue::Bool(is_websocket as jboolean),
                ],
            )?;
            Ok(())
        });
    }

    fn on_new_tab_requested(&self, source_tab_id: i64, url: &str) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            let s = new_jstring(env, url)?;
            env.call_method(
                cb,
                jni_str!("onNewTabRequested"),
                jni_sig!("(JLjava/lang/String;)V"),
                &[JValue::Long(source_tab_id), (&s).into()],
            )?;
            Ok(())
        });
    }

    fn on_crashed(&self, tab_id: i64, reason: &str) {
        let Some(cb) = self.callback() else { return };
        let _ = self.jvm.attach_current_thread(|env| -> Result<(), Error> {
            let s = new_jstring(env, reason)?;
            env.call_method(
                cb,
                jni_str!("onCrashed"),
                jni_sig!("(JLjava/lang/String;)V"),
                &[JValue::Long(tab_id), (&s).into()],
            )?;
            Ok(())
        });
    }
}

fn with_engine<R, F: FnOnce(&mut BrowserEngine) -> R>(f: F) -> Option<R> {
    ENGINE.with(|cell| cell.borrow_mut().as_mut().map(f))
}

fn jstring_to_rust(env: &mut Env<'_>, s: JString<'_>) -> Option<String> {
    if s.is_null() {
        return None;
    }
    s.try_to_string(env).ok()
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeInit<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    config_dir: JString<'local>,
    temporary_storage: jboolean,
    is_dev_build: jboolean,
    filters_dir: JString<'local>,
    callbacks_obj: JObject<'local>,
) {
    let _ = env.with_env(|env| -> Result<(), Error> {
        let max_level = if is_dev_build {
            LevelFilter::Info
        } else {
            LevelFilter::Warn
        };
        let mut filter = FilterBuilder::new();
        filter.filter_level(max_level);
        android_logger::init_once(
            Config::default()
                .with_max_level(max_level)
                .with_tag("ServoBrowser")
                .with_filter(filter.build()),
        );

        let config_path = jstring_to_rust(env, config_dir)
            .map(PathBuf::from)
            .unwrap_or_else(|| PathBuf::from("/data/local/tmp/servo_browser"));
        let filters_path = jstring_to_rust(env, filters_dir)
            .filter(|s| !s.is_empty())
            .map(PathBuf::from);

        let global_cb = env.new_global_ref(callbacks_obj)?;
        let _ = CALLBACK_OBJECT.set(global_cb);
        let jvm = env.get_java_vm()?;
        let callbacks = Arc::new(JniCallbacks { jvm });

        ENGINE.with(|cell| {
            let mut slot = cell.borrow_mut();
            if slot.is_none() {
                *slot = Some(BrowserEngine::new(
                    config_path,
                    temporary_storage,
                    is_dev_build,
                    filters_path,
                    callbacks,
                ));
            }
        });
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeAttachSurface<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    surface: JObject<'local>,
    width: jint,
    height: jint,
    dpi_scale: jfloat,
) -> jboolean {
    let mut ok = false;
    let _ = env.with_env(|env| -> Result<(), Error> {
        let raw_env = env.get_raw();
        let raw_surface: jobject = surface.as_raw();
        if let Some(res) = with_engine(|eng| unsafe {
            eng.attach_surface(
                raw_env,
                raw_surface,
                width.max(1) as u32,
                height.max(1) as u32,
                dpi_scale,
            )
        }) {
            match res {
                Ok(()) => ok = true,
                Err(err) => warn!("attach_surface failed: {err}"),
            }
        }
        Ok(())
    });
    ok as jboolean
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeDetachSurface<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.detach_surface());
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeResize<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    width: jint,
    height: jint,
    dpi_scale: jfloat,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.resize(width.max(1) as u32, height.max(1) as u32, dpi_scale));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeCreateTab<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
    initial_url: JString<'local>,
) {
    let _ = env.with_env(|env| -> Result<(), Error> {
        let url = jstring_to_rust(env, initial_url).unwrap_or_else(|| "about:blank".to_owned());
        with_engine(|eng| eng.create_tab(tab_id, &url));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeDestroyTab<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.destroy_tab(tab_id));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeSetActiveTab<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.set_active_tab(tab_id));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeLoadUrl<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
    url: JString<'local>,
) {
    let _ = env.with_env(|env| -> Result<(), Error> {
        if let Some(u) = jstring_to_rust(env, url) {
            with_engine(|eng| eng.load_url(tab_id, &u));
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeReload<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.reload(tab_id));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeStop<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.stop(tab_id));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeGoBack<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.go_back(tab_id));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeGoForward<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.go_forward(tab_id));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeSetTheme<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    is_dark: jboolean,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.set_theme(is_dark));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeExitFullscreen<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    tab_id: jlong,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.exit_fullscreen(tab_id));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeSetAdblockEnabled<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    enabled: jboolean,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.set_adblock_enabled(enabled));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeSetSiteAdblockAllowed<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    host: JString<'local>,
    allowed: jboolean,
) {
    let _ = env.with_env(|env| -> Result<(), Error> {
        if let Some(h) = jstring_to_rust(env, host) {
            with_engine(|eng| eng.set_site_adblock_allowed(&h, allowed));
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeOnTouch<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    action: jint,
    pointer_id: jint,
    x: jfloat,
    y: jfloat,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.on_touch(action, pointer_id, x, y));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeOnScroll<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    dx: jfloat,
    dy: jfloat,
    x: jfloat,
    y: jfloat,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.on_scroll(dx, dy, x, y));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeOnPinchZoom<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    delta: jfloat,
    cx: jfloat,
    cy: jfloat,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.on_pinch_zoom(delta, cx, cy));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeOnImeCommit<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    text: JString<'local>,
) {
    let _ = env.with_env(|env| -> Result<(), Error> {
        if let Some(t) = jstring_to_rust(env, text) {
            with_engine(|eng| eng.on_ime_commit(&t));
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeOnImeCompose<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    text: JString<'local>,
) {
    let _ = env.with_env(|env| -> Result<(), Error> {
        if let Some(t) = jstring_to_rust(env, text) {
            with_engine(|eng| eng.on_ime_compose(&t));
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeOnImeDismiss<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.on_ime_dismiss());
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeOnKey<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
    key_code: jint,
    unicode_char: jint,
    is_down: jboolean,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.on_key(key_code, unicode_char, is_down));
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativePerformUpdates<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.perform_updates());
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeOnVsync<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
) {
    let _ = env.with_env(|_| -> Result<(), Error> {
        with_engine(|eng| eng.on_vsync());
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeGetDiagnosticsJson<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
) -> jstring {
    let mut out: jstring = std::ptr::null_mut();
    let _ = env.with_env(|env| -> Result<(), Error> {
        let json = with_engine(|eng| eng.diagnostics_json()).unwrap_or_else(|| "{}".to_owned());
        if let Ok(s) = env.new_string(json) {
            out = s.into_raw();
        }
        Ok(())
    });
    out
}

#[unsafe(no_mangle)]
pub extern "C" fn Java_org_servobrowser_engine_NativeServoEngine_nativeEngineVariant<'local>(
    mut env: EnvUnowned<'local>,
    _: JClass<'local>,
) -> jstring {
    let mut out: jstring = std::ptr::null_mut();
    let _ = env.with_env(|env| -> Result<(), Error> {
        if let Ok(s) = env.new_string(crate::metrics::EngineMetrics::engine_variant()) {
            out = s.into_raw();
        }
        Ok(())
    });
    out
}
