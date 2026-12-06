use crate::metrics::METRICS;
use servo::RefreshDriver;
use std::sync::{
    Arc, Mutex,
    atomic::{AtomicBool, Ordering},
};

pub type VsyncRequester = Arc<dyn Fn() + Send + Sync>;

pub struct AndroidRefreshDriver {
    observers: Mutex<Vec<Box<dyn Fn() + Send + 'static>>>,
    vsync_scheduled: AtomicBool,
    request_vsync: VsyncRequester,
}

impl AndroidRefreshDriver {
    pub fn new(request_vsync: VsyncRequester) -> Self {
        Self {
            observers: Mutex::new(Vec::new()),
            vsync_scheduled: AtomicBool::new(false),
            request_vsync,
        }
    }

    pub fn on_vsync(&self) {
        self.vsync_scheduled.store(false, Ordering::SeqCst);
        let callbacks = {
            let mut guard = self.observers.lock().unwrap_or_else(|e| e.into_inner());
            std::mem::take(&mut *guard)
        };
        for callback in callbacks {
            callback();
        }
    }

    pub fn has_pending_observers(&self) -> bool {
        let guard = self.observers.lock().unwrap_or_else(|e| e.into_inner());
        !guard.is_empty()
    }
}

impl RefreshDriver for AndroidRefreshDriver {
    fn observe_next_frame(&self, start_frame_callback: Box<dyn Fn() + Send + 'static>) {
        let should_request = {
            let mut guard = self.observers.lock().unwrap_or_else(|e| e.into_inner());
            guard.push(start_frame_callback);
            !self.vsync_scheduled.swap(true, Ordering::SeqCst)
        };
        if should_request {
            METRICS.vsync_requests_total.fetch_add(1, Ordering::Relaxed);
            (self.request_vsync)();
        }
    }
}
