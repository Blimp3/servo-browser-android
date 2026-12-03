use serde::Serialize;
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU64, Ordering};

pub struct EngineMetrics {
    pub dev_enabled: AtomicBool,
    pub gl_read_pixels_count: AtomicU64,
    pub active_native_window_count: AtomicI64,
    pub total_surface_attaches: AtomicU64,
    pub total_surface_releases: AtomicU64,
    pub vsync_requests_total: AtomicU64,
    pub frames_presented_total: AtomicU64,
    pub http_requests_checked: AtomicU64,
    pub http_requests_blocked: AtomicU64,
    pub http_requests_redirected: AtomicU64,
    pub ws_requests_checked: AtomicU64,
    pub ws_requests_blocked: AtomicU64,
    pub cosmetic_injections: AtomicU64,
    pub scriptlet_injections: AtomicU64,
    pub filter_lists_loaded: AtomicU64,
    pub resources_loaded: AtomicU64,
    pub tabs_created: AtomicU64,
    pub tabs_closed: AtomicU64,
}

#[derive(Serialize)]
pub struct DiagnosticsSnapshot {
    pub engine_variant: &'static str,
    pub dev_enabled: bool,
    pub gl_read_pixels_count: u64,
    pub active_native_window_count: i64,
    pub total_surface_attaches: u64,
    pub total_surface_releases: u64,
    pub vsync_requests_total: u64,
    pub frames_presented_total: u64,
    pub http_requests_checked: u64,
    pub http_requests_blocked: u64,
    pub http_requests_redirected: u64,
    pub ws_requests_checked: u64,
    pub ws_requests_blocked: u64,
    pub cosmetic_injections: u64,
    pub scriptlet_injections: u64,
    pub filter_lists_loaded: u64,
    pub resources_loaded: u64,
    pub tabs_created: u64,
    pub tabs_closed: u64,
}

impl EngineMetrics {
    pub const fn new() -> Self {
        Self {
            dev_enabled: AtomicBool::new(false),
            gl_read_pixels_count: AtomicU64::new(0),
            active_native_window_count: AtomicI64::new(0),
            total_surface_attaches: AtomicU64::new(0),
            total_surface_releases: AtomicU64::new(0),
            vsync_requests_total: AtomicU64::new(0),
            frames_presented_total: AtomicU64::new(0),
            http_requests_checked: AtomicU64::new(0),
            http_requests_blocked: AtomicU64::new(0),
            http_requests_redirected: AtomicU64::new(0),
            ws_requests_checked: AtomicU64::new(0),
            ws_requests_blocked: AtomicU64::new(0),
            cosmetic_injections: AtomicU64::new(0),
            scriptlet_injections: AtomicU64::new(0),
            filter_lists_loaded: AtomicU64::new(0),
            resources_loaded: AtomicU64::new(0),
            tabs_created: AtomicU64::new(0),
            tabs_closed: AtomicU64::new(0),
        }
    }

    pub fn engine_variant() -> &'static str {
        #[cfg(feature = "patched-servo")]
        {
            "patched"
        }
        #[cfg(not(feature = "patched-servo"))]
        {
            "unpatched"
        }
    }

    pub fn snapshot(&self) -> DiagnosticsSnapshot {
        DiagnosticsSnapshot {
            engine_variant: Self::engine_variant(),
            dev_enabled: self.dev_enabled.load(Ordering::Relaxed),
            gl_read_pixels_count: self.gl_read_pixels_count.load(Ordering::Relaxed),
            active_native_window_count: self.active_native_window_count.load(Ordering::Relaxed),
            total_surface_attaches: self.total_surface_attaches.load(Ordering::Relaxed),
            total_surface_releases: self.total_surface_releases.load(Ordering::Relaxed),
            vsync_requests_total: self.vsync_requests_total.load(Ordering::Relaxed),
            frames_presented_total: self.frames_presented_total.load(Ordering::Relaxed),
            http_requests_checked: self.http_requests_checked.load(Ordering::Relaxed),
            http_requests_blocked: self.http_requests_blocked.load(Ordering::Relaxed),
            http_requests_redirected: self.http_requests_redirected.load(Ordering::Relaxed),
            ws_requests_checked: self.ws_requests_checked.load(Ordering::Relaxed),
            ws_requests_blocked: self.ws_requests_blocked.load(Ordering::Relaxed),
            cosmetic_injections: self.cosmetic_injections.load(Ordering::Relaxed),
            scriptlet_injections: self.scriptlet_injections.load(Ordering::Relaxed),
            filter_lists_loaded: self.filter_lists_loaded.load(Ordering::Relaxed),
            resources_loaded: self.resources_loaded.load(Ordering::Relaxed),
            tabs_created: self.tabs_created.load(Ordering::Relaxed),
            tabs_closed: self.tabs_closed.load(Ordering::Relaxed),
        }
    }
}

pub static METRICS: EngineMetrics = EngineMetrics::new();
