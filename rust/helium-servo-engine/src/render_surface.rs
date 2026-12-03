use crate::metrics::METRICS;
use dpi::PhysicalSize;
use log::{error, info, warn};
use raw_window_handle::{
    AndroidDisplayHandle, AndroidNdkWindowHandle, DisplayHandle, RawDisplayHandle, RawWindowHandle,
    WindowHandle,
};
use servo::{RefreshDriver, RenderingContext, WindowRenderingContext};
use std::os::raw::c_void;
use std::ptr::NonNull;
use std::rc::Rc;
use std::sync::atomic::Ordering;

unsafe extern "C" {
    fn ANativeWindow_fromSurface(env: *mut jni::sys::JNIEnv, surface: jni::sys::jobject) -> *mut c_void;
    fn ANativeWindow_release(window: *mut c_void);
}

pub struct SurfaceRenderHost {
    rendering_context: Option<Rc<WindowRenderingContext>>,
    native_window: Option<NonNull<c_void>>,
    size: PhysicalSize<u32>,
}

impl SurfaceRenderHost {
    pub fn new() -> Self {
        Self {
            rendering_context: None,
            native_window: None,
            size: PhysicalSize::new(1, 1),
        }
    }

    pub fn rendering_context(&self) -> Option<Rc<WindowRenderingContext>> {
        self.rendering_context.clone()
    }

    pub fn has_surface(&self) -> bool {
        self.native_window.is_some()
    }

    pub fn size(&self) -> PhysicalSize<u32> {
        self.size
    }

    pub unsafe fn attach_surface(
        &mut self,
        raw_env: *mut jni::sys::JNIEnv,
        surface: jni::sys::jobject,
        width: u32,
        height: u32,
        refresh_driver: Rc<dyn RefreshDriver>,
    ) -> Result<Rc<WindowRenderingContext>, String> {
        let clamped_w = width.max(1);
        let clamped_h = height.max(1);
        let new_size = PhysicalSize::new(clamped_w, clamped_h);

        if self.native_window.is_some() {
            self.detach_surface();
        }

        let ptr = unsafe { ANativeWindow_fromSurface(raw_env, surface) };
        let native_window = NonNull::new(ptr)
            .ok_or_else(|| "ANativeWindow_fromSurface returned null".to_owned())?;
        METRICS.active_native_window_count.fetch_add(1, Ordering::SeqCst);
        METRICS.total_surface_attaches.fetch_add(1, Ordering::Relaxed);

        let raw_display = RawDisplayHandle::Android(AndroidDisplayHandle::new());
        let raw_window = RawWindowHandle::AndroidNdk(AndroidNdkWindowHandle::new(native_window));
        let display_handle = unsafe { DisplayHandle::borrow_raw(raw_display) };
        let window_handle = unsafe { WindowHandle::borrow_raw(raw_window) };

        let result = match &self.rendering_context {
            None => WindowRenderingContext::new_with_refresh_driver(
                display_handle,
                window_handle,
                new_size,
                refresh_driver,
            )
            .map(Rc::new)
            .map_err(|err| format!("WindowRenderingContext::new failed: {err:?}")),
            Some(existing) => existing
                .set_window(window_handle, new_size)
                .map(|()| {
                    existing.resize(new_size);
                    existing.clone()
                })
                .map_err(|err| format!("WindowRenderingContext::set_window failed: {err:?}")),
        };

        match result {
            Ok(rc) => {
                self.native_window = Some(native_window);
                self.size = new_size;
                self.rendering_context = Some(rc.clone());
                info!("Attached ANativeWindow surface ({clamped_w}x{clamped_h})");
                Ok(rc)
            }
            Err(err) => {
                unsafe { ANativeWindow_release(native_window.as_ptr()) };
                METRICS.active_native_window_count.fetch_sub(1, Ordering::SeqCst);
                METRICS.total_surface_releases.fetch_add(1, Ordering::Relaxed);
                error!("{err}");
                Err(err)
            }
        }
    }

    pub fn detach_surface(&mut self) {
        if let Some(rc) = &self.rendering_context {
            if self.native_window.is_some() {
                if let Err(err) = rc.take_window() {
                    warn!("WindowRenderingContext::take_window warning: {err:?}");
                }
            }
        }
        if let Some(window) = self.native_window.take() {
            unsafe { ANativeWindow_release(window.as_ptr()) };
            METRICS.active_native_window_count.fetch_sub(1, Ordering::SeqCst);
            METRICS.total_surface_releases.fetch_add(1, Ordering::Relaxed);
            info!("Detached and released ANativeWindow surface");
        }
    }

    pub fn resize(&mut self, width: u32, height: u32) {
        let clamped_w = width.max(1);
        let clamped_h = height.max(1);
        let new_size = PhysicalSize::new(clamped_w, clamped_h);
        self.size = new_size;
        if self.native_window.is_some() {
            if let Some(rc) = &self.rendering_context {
                rc.resize(new_size);
            }
        }
    }

    pub fn present(&self) {
        if self.native_window.is_some() {
            if let Some(rc) = &self.rendering_context {
                rc.present();
                METRICS.frames_presented_total.fetch_add(1, Ordering::Relaxed);
            }
        }
    }
}

impl Drop for SurfaceRenderHost {
    fn drop(&mut self) {
        self.detach_surface();
    }
}
