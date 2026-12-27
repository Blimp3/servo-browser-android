use crate::adblock_engine::{AdblockRuntime, FilterDecision};
use crate::metrics::METRICS;
use crate::refresh_driver::AndroidRefreshDriver;
use crate::render_surface::SurfaceRenderHost;
use euclid::Scale;
use http::header::{CONTENT_TYPE, HeaderName, HeaderValue, UPGRADE};
use http::HeaderMap;
use log::{debug, info, warn};
use servo::{
    CompositionEvent, CompositionState, DeviceIndependentPixel, DevicePixel, DevicePoint,
    DeviceVector2D, EmbedderControl, EventLoopWaker, ImeEvent, InputEvent, KeyboardEvent, KeyState,
    LoadStatus, Modifiers, Opts, Preferences, Scroll, Servo, ServoBuilder, Theme, TouchEvent,
    TouchEventType, TouchId, TouchPointerType, UserContentManager, WebResourceLoad,
    WebResourceResponse, WebView, WebViewBuilder, WebViewDelegate, WebViewPoint, WebViewVector,
};
#[cfg(not(feature = "patched-servo"))]
use servo::UserScript;
use std::cell::{Cell, RefCell};
use std::collections::HashMap;
use std::path::PathBuf;
use std::rc::Rc;
use std::sync::Arc;
use std::sync::atomic::Ordering;
use url::Url;

pub trait EngineCallbacks: Send + Sync + 'static {
    fn on_wakeup(&self);
    fn on_request_vsync(&self);
    fn on_url_changed(&self, tab_id: i64, url: &str);
    fn on_title_changed(&self, tab_id: i64, title: &str);
    fn on_load_status_changed(&self, tab_id: i64, status: i32);
    fn on_history_changed(&self, tab_id: i64, can_go_back: bool, can_go_forward: bool);
    fn on_fullscreen_changed(&self, tab_id: i64, is_fullscreen: bool);
    fn on_ime_changed(&self, tab_id: i64, show: bool, text: &str, multiline: bool);
    fn on_blocked_request(&self, tab_id: i64, url: &str, is_websocket: bool);
    fn on_new_tab_requested(&self, source_tab_id: i64, url: &str);
    fn on_crashed(&self, tab_id: i64, reason: &str);
}

struct WakeBridge {
    callbacks: Arc<dyn EngineCallbacks>,
}

impl EventLoopWaker for WakeBridge {
    fn clone_box(&self) -> Box<dyn EventLoopWaker> {
        Box::new(Self {
            callbacks: self.callbacks.clone(),
        })
    }

    fn wake(&self) {
        self.callbacks.on_wakeup();
    }
}

struct TabEntry {
    id: i64,
    webview: WebView,
    user_content_manager: Rc<UserContentManager>,
    current_url: Rc<RefCell<String>>,
    first_document: Rc<RefCell<FirstDocument>>,
}

/// Servo drops a load for a tab that has no document yet, so the address waits for the first one.
enum FirstDocument {
    Expected { next: Option<Url> },
    Shown,
}

struct TabDelegate {
    tab_id: i64,
    callbacks: Arc<dyn EngineCallbacks>,
    adblock: Arc<AdblockRuntime>,
    current_url: Rc<RefCell<String>>,
    needs_paint: Rc<Cell<bool>>,
    active_tab_id: Rc<Cell<i64>>,
    pending_ime_control: Rc<RefCell<Option<servo::EmbedderControlId>>>,
    first_document: Rc<RefCell<FirstDocument>>,
    is_patched_build: bool,
}

impl WebViewDelegate for TabDelegate {
    fn notify_url_changed(&self, webview: WebView, url: Url) {
        let url_str = url.as_str().to_owned();
        *self.current_url.borrow_mut() = url_str.clone();
        self.callbacks.on_url_changed(self.tab_id, &url_str);

        // In the unpatched crates.io variant, inject per-URL cosmetic/scriptlet bundle
        // when URL commits so both variants provide active cosmetic hiding.
        if !self.is_patched_build {
            let bundle = self.adblock.cosmetic_bundle_for_url(&url_str);
            if !bundle.script.is_empty() {
                webview.evaluate_javascript(bundle.script, |_| {});
            }
        }
    }

    fn notify_page_title_changed(&self, _webview: WebView, title: Option<String>) {
        self.callbacks
            .on_title_changed(self.tab_id, title.as_deref().unwrap_or(""));
    }

    fn notify_load_status_changed(&self, webview: WebView, status: LoadStatus) {
        let code = match status {
            LoadStatus::Started => 0,
            LoadStatus::HeadParsed => 1,
            LoadStatus::Complete => 2,
            LoadStatus::Stopped => 3,
        };
        if matches!(status, LoadStatus::HeadParsed | LoadStatus::Complete) && !self.is_patched_build {
            let url_str = self.current_url.borrow().clone();
            if !url_str.is_empty() {
                let bundle = self.adblock.cosmetic_bundle_for_url(&url_str);
                if !bundle.script.is_empty() {
                    webview.evaluate_javascript(bundle.script, |_| {});
                }
            }
        }
        self.callbacks.on_load_status_changed(self.tab_id, code);
    }

    fn notify_history_changed(&self, webview: WebView, entries: Vec<Url>, current: usize) {
        let can_back = current > 0;
        let can_forward = current + 1 < entries.len();
        self.callbacks
            .on_history_changed(self.tab_id, can_back, can_forward);
        let before = self.first_document.replace(FirstDocument::Shown);
        if let FirstDocument::Expected { next: Some(url) } = before {
            webview.load(url);
        }
    }

    fn notify_new_frame_ready(&self, _webview: WebView) {
        if self.active_tab_id.get() == self.tab_id {
            self.needs_paint.set(true);
            self.callbacks.on_request_vsync();
        }
    }

    fn notify_fullscreen_state_changed(&self, _webview: WebView, is_fullscreen: bool) {
        self.callbacks
            .on_fullscreen_changed(self.tab_id, is_fullscreen);
    }

    fn notify_crashed(&self, _webview: WebView, reason: String, _backtrace: Option<String>) {
        self.callbacks.on_crashed(self.tab_id, &reason);
    }

    fn show_embedder_control(&self, _webview: WebView, control: EmbedderControl) {
        match control {
            EmbedderControl::InputMethod(ime) => {
                *self.pending_ime_control.borrow_mut() = Some(ime.id());
                let text = ime.text();
                let multiline = ime.multiline();
                self.callbacks.on_ime_changed(self.tab_id, true, &text, multiline);
            }
            EmbedderControl::SimpleDialog(dialog) => {
                // Auto-dismiss modal dialogs cleanly without blocking the Servo event loop.
                match dialog {
                    servo::SimpleDialog::Alert(a) => a.confirm(),
                    servo::SimpleDialog::Confirm(c) => c.dismiss(),
                    servo::SimpleDialog::Prompt(p) => p.dismiss(),
                }
            }
            _ => {}
        }
    }

    fn hide_embedder_control(&self, _webview: WebView, control_id: servo::EmbedderControlId) {
        let mut pending = self.pending_ime_control.borrow_mut();
        if pending.as_ref() == Some(&control_id) {
            *pending = None;
            self.callbacks.on_ime_changed(self.tab_id, false, "", false);
        }
    }

    fn load_web_resource(&self, webview: WebView, load: WebResourceLoad) {
        let req = load.request();
        let is_websocket = is_websocket_request(&req.headers);
        let url_str = req.url.as_str().to_owned();
        let source_url = req
            .referrer_url
            .as_ref()
            .map(|u| u.as_str().to_owned())
            .or_else(|| webview.url().map(|u| u.as_str().to_owned()))
            .unwrap_or_else(|| self.current_url.borrow().clone());
        let dest_name = format!("{:?}", req.destination);
        let method_name = req.method.as_str();

        match self.adblock.check_network(
            &url_str,
            &source_url,
            is_websocket,
            req.is_for_main_frame,
            &dest_name,
            method_name,
        ) {
            FilterDecision::Allow { .. } => {}
            FilterDecision::Block { rule } => {
                debug!("Blocked (ws={is_websocket}) {url_str} rule={rule:?}");
                self.callbacks
                    .on_blocked_request(self.tab_id, &url_str, is_websocket);
                let resp = WebResourceResponse::new(req.url.clone().into_url());
                load.intercept(resp).cancel();
            }
            FilterDecision::Redirect { mime, body, rule } => {
                debug!("Redirected (ws={is_websocket}) {url_str} -> {mime} rule={rule:?}");
                self.callbacks
                    .on_blocked_request(self.tab_id, &url_str, is_websocket);
                let mut headers = HeaderMap::new();
                if let Ok(val) = HeaderValue::from_str(&mime) {
                    headers.insert(CONTENT_TYPE, val);
                }
                let resp = WebResourceResponse::new(req.url.clone().into_url()).headers(headers);
                let mut intercepted = load.intercept(resp);
                intercepted.send_body_data(body);
                intercepted.finish();
            }
        }
    }
}

fn is_websocket_request(headers: &HeaderMap) -> bool {
    if let Some(upgrade) = headers.get(UPGRADE) {
        if let Ok(val) = upgrade.to_str() {
            if val.eq_ignore_ascii_case("websocket") {
                return true;
            }
        }
    }
    headers.contains_key(HeaderName::from_static("sec-websocket-key"))
}

pub struct BrowserEngine {
    servo: Servo,
    callbacks: Arc<dyn EngineCallbacks>,
    adblock: Arc<AdblockRuntime>,
    refresh_driver: Rc<AndroidRefreshDriver>,
    surface_host: SurfaceRenderHost,
    tabs: HashMap<i64, TabEntry>,
    active_tab_id: Rc<Cell<i64>>,
    needs_paint: Rc<Cell<bool>>,
    pending_ime_control: Rc<RefCell<Option<servo::EmbedderControlId>>>,
    dpi_scale: f32,
    is_dark_theme: bool,
    pending_tabs: Vec<(i64, String)>,
}

impl BrowserEngine {
    pub fn new(
        config_dir: PathBuf,
        temporary_storage: bool,
        is_dev_build: bool,
        filters_dir: Option<PathBuf>,
        callbacks: Arc<dyn EngineCallbacks>,
    ) -> Self {
        let _ = rustls::crypto::aws_lc_rs::default_provider().install_default();
        METRICS.dev_enabled.store(is_dev_build, Ordering::Relaxed);

        if !temporary_storage {
            let _ = std::fs::create_dir_all(&config_dir);
        }

        let adblock = match filters_dir {
            Some(dir) if dir.exists() => AdblockRuntime::load_from_dir(&dir, is_dev_build),
            _ => AdblockRuntime::empty(),
        };

        #[cfg(feature = "patched-servo")]
        {
            let adblock_for_hook = adblock.clone();
            servo::user_contents::set_document_start_provider(Arc::new(move |url: &str| {
                let bundle = adblock_for_hook.cosmetic_bundle_for_url(url);
                if bundle.script.is_empty() {
                    Vec::new()
                } else {
                    vec![bundle.script]
                }
            }));
        }

        let mut opts = Opts::default();
        opts.config_dir = Some(config_dir);
        opts.temporary_storage = temporary_storage;
        opts.multiprocess = false;

        let mut prefs = Preferences::default();
        prefs.dom_webgpu_enabled = false;
        prefs.dom_webgl2_enabled = true;
        prefs.network_http_cache_disabled = temporary_storage;

        let waker = Box::new(WakeBridge {
            callbacks: callbacks.clone(),
        });

        let servo = ServoBuilder::default()
            .opts(opts)
            .preferences(prefs)
            .event_loop_waker(waker)
            .build();

        let cb_for_vsync = callbacks.clone();
        let refresh_driver = Rc::new(AndroidRefreshDriver::new(Arc::new(move || {
            cb_for_vsync.on_request_vsync();
        })));

        info!(
            "Initialized Servo Browser engine variant={} temp_storage={} dev={}",
            crate::metrics::EngineMetrics::engine_variant(),
            temporary_storage,
            is_dev_build
        );

        Self {
            servo,
            callbacks,
            adblock,
            refresh_driver,
            surface_host: SurfaceRenderHost::new(),
            tabs: HashMap::new(),
            active_tab_id: Rc::new(Cell::new(-1)),
            needs_paint: Rc::new(Cell::new(false)),
            pending_ime_control: Rc::new(RefCell::new(None)),
            dpi_scale: 2.8125,
            is_dark_theme: true,
            pending_tabs: Vec::new(),
        }
    }

    pub unsafe fn attach_surface(
        &mut self,
        raw_env: *mut jni::sys::JNIEnv,
        surface: jni::sys::jobject,
        width: u32,
        height: u32,
        dpi_scale: f32,
    ) -> Result<(), String> {
        self.dpi_scale = dpi_scale.max(0.5);
        let rc = unsafe {
            self.surface_host.attach_surface(
                raw_env,
                surface,
                width,
                height,
                self.refresh_driver.clone(),
            )?
        };

        let pending = std::mem::take(&mut self.pending_tabs);
        for (tab_id, url) in pending {
            self.create_tab_with_rc(tab_id, &url, rc.clone());
        }

        let phys = self.surface_host.size();
        let scale = Scale::<f32, DeviceIndependentPixel, DevicePixel>::new(self.dpi_scale);
        for entry in self.tabs.values() {
            entry.webview.set_hidpi_scale_factor(scale);
            entry.webview.resize(phys);
        }

        self.needs_paint.set(true);
        self.callbacks.on_request_vsync();
        Ok(())
    }

    pub fn detach_surface(&mut self) {
        self.surface_host.detach_surface();
    }

    pub fn resize(&mut self, width: u32, height: u32, dpi_scale: f32) {
        self.dpi_scale = dpi_scale.max(0.5);
        self.surface_host.resize(width, height);
        let phys = self.surface_host.size();
        let scale = Scale::<f32, DeviceIndependentPixel, DevicePixel>::new(self.dpi_scale);
        for entry in self.tabs.values() {
            entry.webview.set_hidpi_scale_factor(scale);
            entry.webview.resize(phys);
        }
        self.needs_paint.set(true);
        self.callbacks.on_request_vsync();
    }

    pub fn create_tab(&mut self, tab_id: i64, initial_url: &str) {
        if let Some(rc) = self.surface_host.rendering_context() {
            self.create_tab_with_rc(tab_id, initial_url, rc);
        } else {
            self.pending_tabs.push((tab_id, initial_url.to_owned()));
        }
    }

    fn create_tab_with_rc(
        &mut self,
        tab_id: i64,
        initial_url: &str,
        rc: Rc<servo::WindowRenderingContext>,
    ) {
        if self.tabs.contains_key(&tab_id) {
            return;
        }
        let parsed = Url::parse(initial_url)
            .unwrap_or_else(|_| Url::parse("about:blank").expect("valid about:blank"));
        let current_url = Rc::new(RefCell::new(parsed.as_str().to_owned()));
        let first_document = Rc::new(RefCell::new(FirstDocument::Expected { next: None }));
        let ucm = Rc::new(UserContentManager::new(&self.servo));

        // Add lightweight baseline anti-ping bootstrap script for unpatched variant.
        #[cfg(not(feature = "patched-servo"))]
        {
            ucm.add_script(Rc::new(UserScript::from(
                "(function(){try{Object.defineProperty(navigator,'sendBeacon',{value:function(){return true;},configurable:true});}catch(_){}})();",
            )));
        }

        let delegate = Rc::new(TabDelegate {
            tab_id,
            callbacks: self.callbacks.clone(),
            adblock: self.adblock.clone(),
            current_url: current_url.clone(),
            needs_paint: self.needs_paint.clone(),
            active_tab_id: self.active_tab_id.clone(),
            pending_ime_control: self.pending_ime_control.clone(),
            first_document: first_document.clone(),
            is_patched_build: cfg!(feature = "patched-servo"),
        });

        let scale = Scale::<f32, DeviceIndependentPixel, DevicePixel>::new(self.dpi_scale);
        let webview = WebViewBuilder::new(&self.servo, rc)
            .url(parsed)
            .hidpi_scale_factor(scale)
            .delegate(delegate)
            .user_content_manager(ucm.clone())
            .build();

        webview.resize(self.surface_host.size());
        webview.notify_theme_change(if self.is_dark_theme {
            Theme::Dark
        } else {
            Theme::Light
        });

        let should_show = self.active_tab_id.get() == -1 || self.active_tab_id.get() == tab_id;
        if should_show {
            self.active_tab_id.set(tab_id);
            webview.show();
            webview.set_focused(true);
        } else {
            webview.hide();
        }

        self.tabs.insert(
            tab_id,
            TabEntry {
                id: tab_id,
                webview,
                user_content_manager: ucm,
                current_url,
                first_document,
            },
        );
        METRICS.tabs_created.fetch_add(1, Ordering::Relaxed);
        self.servo.spin_event_loop();
        self.needs_paint.set(true);
        self.callbacks.on_request_vsync();
    }

    pub fn destroy_tab(&mut self, tab_id: i64) {
        self.pending_tabs.retain(|(id, _)| *id != tab_id);
        if let Some(entry) = self.tabs.remove(&tab_id) {
            entry.webview.hide();
            drop(entry);
            METRICS.tabs_closed.fetch_add(1, Ordering::Relaxed);
            if self.active_tab_id.get() == tab_id {
                self.active_tab_id.set(-1);
            }
            self.servo.spin_event_loop();
        }
    }

    pub fn set_active_tab(&mut self, tab_id: i64) {
        let prev = self.active_tab_id.get();
        if prev != tab_id {
            if let Some(old_entry) = self.tabs.get(&prev) {
                old_entry.webview.set_focused(false);
                old_entry.webview.hide();
            }
            self.active_tab_id.set(tab_id);
            if let Some(new_entry) = self.tabs.get(&tab_id) {
                new_entry.webview.show();
                new_entry.webview.set_focused(true);
                new_entry.webview.resize(self.surface_host.size());
            }
            self.servo.spin_event_loop();
            self.needs_paint.set(true);
            self.callbacks.on_request_vsync();
        }
    }

    pub fn load_url(&mut self, tab_id: i64, raw_url: &str) {
        let Ok(url) = Url::parse(raw_url) else {
            warn!("Ignored invalid URL: {raw_url}");
            return;
        };
        if let Some((_, initial)) = self.pending_tabs.iter_mut().find(|(id, _)| *id == tab_id) {
            *initial = url.into();
            return;
        }
        if let Some(entry) = self.tabs.get(&tab_id) {
            if let FirstDocument::Expected { next } = &mut *entry.first_document.borrow_mut() {
                *next = Some(url);
                return;
            }
            entry.webview.load(url);
            self.servo.spin_event_loop();
        }
    }

    pub fn reload(&mut self, tab_id: i64) {
        if let Some(entry) = self.tabs.get(&tab_id) {
            entry.webview.reload();
            self.servo.spin_event_loop();
        }
    }

    pub fn stop(&mut self, tab_id: i64) {
        if let Some(entry) = self.tabs.get(&tab_id) {
            #[cfg(feature = "patched-servo")]
            {
                entry.webview.stop();
            }
            #[cfg(not(feature = "patched-servo"))]
            {
                entry.webview.evaluate_javascript("window.stop()", |_| {});
            }
            self.servo.spin_event_loop();
        }
    }

    pub fn go_back(&mut self, tab_id: i64) {
        if let Some(entry) = self.tabs.get(&tab_id) {
            if entry.webview.can_go_back() {
                entry.webview.go_back(1);
                self.servo.spin_event_loop();
            }
        }
    }

    pub fn go_forward(&mut self, tab_id: i64) {
        if let Some(entry) = self.tabs.get(&tab_id) {
            if entry.webview.can_go_forward() {
                entry.webview.go_forward(1);
                self.servo.spin_event_loop();
            }
        }
    }

    pub fn set_theme(&mut self, is_dark: bool) {
        self.is_dark_theme = is_dark;
        let theme = if is_dark { Theme::Dark } else { Theme::Light };
        for entry in self.tabs.values() {
            entry.webview.notify_theme_change(theme);
        }
        self.servo.spin_event_loop();
    }

    pub fn exit_fullscreen(&mut self, tab_id: i64) {
        if let Some(entry) = self.tabs.get(&tab_id) {
            entry.webview.exit_fullscreen();
            self.servo.spin_event_loop();
        }
    }

    pub fn set_adblock_enabled(&self, enabled: bool) {
        self.adblock.set_enabled(enabled);
    }

    pub fn set_site_adblock_allowed(&self, host: &str, allowed: bool) {
        self.adblock.set_site_allowed(host, allowed);
    }

    pub fn on_touch(&mut self, action: i32, pointer_id: i32, x: f32, y: f32) {
        let Some(entry) = self.active_tab() else {
            return;
        };
        let event_type = match action {
            0 => TouchEventType::Down,
            1 => TouchEventType::Move,
            2 => TouchEventType::Up,
            _ => TouchEventType::Cancel,
        };
        let touch = TouchEvent::new(
            event_type,
            TouchId(pointer_id),
            WebViewPoint::Device(DevicePoint::new(x, y)),
            TouchPointerType::Touch,
        );
        entry.webview.notify_input_event(InputEvent::Touch(touch));
        self.servo.spin_event_loop();
    }

    pub fn on_scroll(&mut self, dx: f32, dy: f32, x: f32, y: f32) {
        let Some(entry) = self.active_tab() else {
            return;
        };
        entry.webview.notify_scroll_event(
            Scroll::Delta(WebViewVector::Device(DeviceVector2D::new(dx, dy))),
            WebViewPoint::Device(DevicePoint::new(x, y)),
        );
        self.servo.spin_event_loop();
    }

    pub fn on_pinch_zoom(&mut self, delta: f32, cx: f32, cy: f32) {
        let Some(entry) = self.active_tab() else {
            return;
        };
        entry
            .webview
            .adjust_pinch_zoom(delta, DevicePoint::new(cx, cy));
        self.servo.spin_event_loop();
    }

    pub fn on_ime_commit(&mut self, text: &str) {
        let Some(entry) = self.active_tab() else {
            return;
        };
        let event = CompositionEvent {
            state: CompositionState::End,
            data: text.to_owned(),
        };
        entry
            .webview
            .notify_input_event(InputEvent::Ime(ImeEvent::Composition(event)));
        self.servo.spin_event_loop();
    }

    pub fn on_ime_compose(&mut self, text: &str) {
        let Some(entry) = self.active_tab() else {
            return;
        };
        let event = CompositionEvent {
            state: CompositionState::Update,
            data: text.to_owned(),
        };
        entry
            .webview
            .notify_input_event(InputEvent::Ime(ImeEvent::Composition(event)));
        self.servo.spin_event_loop();
    }

    pub fn on_ime_dismiss(&mut self) {
        let Some(entry) = self.active_tab() else {
            return;
        };
        entry
            .webview
            .notify_input_event(InputEvent::Ime(ImeEvent::Dismissed));
        self.servo.spin_event_loop();
    }

    pub fn on_key(&mut self, key_code: i32, unicode_char: i32, is_down: bool) {
        let Some(entry) = self.active_tab() else {
            return;
        };
        let key = match key_code {
            66 => servo::Key::Named(servo::NamedKey::Enter),
            67 => servo::Key::Named(servo::NamedKey::Backspace),
            112 => servo::Key::Named(servo::NamedKey::Delete),
            61 => servo::Key::Named(servo::NamedKey::Tab),
            111 => servo::Key::Named(servo::NamedKey::Escape),
            19 => servo::Key::Named(servo::NamedKey::ArrowUp),
            20 => servo::Key::Named(servo::NamedKey::ArrowDown),
            21 => servo::Key::Named(servo::NamedKey::ArrowLeft),
            22 => servo::Key::Named(servo::NamedKey::ArrowRight),
            _ => match char::from_u32(unicode_char as u32) {
                Some(ch) if !ch.is_control() => servo::Key::Character(ch.to_string()),
                _ => return,
            },
        };
        let state = if is_down { KeyState::Down } else { KeyState::Up };
        let kb = KeyboardEvent::new_without_event(
            state,
            key,
            servo::Code::Unidentified,
            servo::Location::Standard,
            Modifiers::empty(),
            false,
            false,
        );
        entry.webview.notify_input_event(InputEvent::Keyboard(kb));
        self.servo.spin_event_loop();
    }

    pub fn perform_updates(&mut self) {
        self.servo.spin_event_loop();
        self.paint_if_needed();
    }

    pub fn on_vsync(&mut self) {
        self.refresh_driver.on_vsync();
        self.servo.spin_event_loop();
        self.paint_if_needed();
    }

    fn paint_if_needed(&self) {
        if !self.surface_host.has_surface() {
            return;
        }
        if self.needs_paint.replace(false) {
            if let Some(entry) = self.active_tab() {
                entry.webview.paint();
                self.surface_host.present();
            }
        }
    }

    fn active_tab(&self) -> Option<&TabEntry> {
        let id = self.active_tab_id.get();
        self.tabs.get(&id)
    }

    pub fn diagnostics_json(&self) -> String {
        serde_json::to_string(&METRICS.snapshot()).unwrap_or_else(|_| "{}".to_owned())
    }
}
