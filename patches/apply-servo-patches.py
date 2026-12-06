#!/usr/bin/env python3
"""Apply the two Servo v0.8.0 patches of Servo Browser idempotently."""
import pathlib
import sys


def patch_file(path: pathlib.Path, old: str, new: str, sentinel: str) -> None:
    text = path.read_text(encoding="utf-8")
    if sentinel in text:
        print(f"already patched: {path}")
        return
    if old not in text:
        raise RuntimeError(f"Expected anchor not found in {path}:\n{old}")
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    print(f"patched: {path}")


def main() -> None:
    if len(sys.argv) != 2:
        print("Usage: apply-servo-patches.py <servo-v0.8.0-root>", file=sys.stderr)
        sys.exit(1)
    root = pathlib.Path(sys.argv[1])

    # Patch 1: Full WebView::stop() across Embedder, Constellation, and ScriptThread.
    patch_file(
        root / "components/shared/constellation/lib.rs",
        "    /// Reload a top-level browsing context.\n    Reload(WebViewId),",
        "    /// Reload a top-level browsing context.\n    Reload(WebViewId),\n    /// Stop active and pending loads for a top-level browsing context.\n    Stop(WebViewId),",
        "Stop(WebViewId)",
    )
    patch_file(
        root / "components/shared/script/lib.rs",
        "    /// Reload the given page.\n    Reload(PipelineId),",
        "    /// Reload the given page.\n    Reload(PipelineId),\n    /// Stop active document loading for the given pipeline.\n    Stop(PipelineId),",
        "Stop(PipelineId)",
    )
    patch_file(
        root / "components/constellation/tracing.rs",
        '                Self::Reload(..) => target!("Reload"),',
        '                Self::Reload(..) => target!("Reload"),\n                Self::Stop(..) => target!("Stop"),',
        'Self::Stop(..) => target!("Stop")',
    )
    patch_file(
        root / "components/constellation/constellation.rs",
        "            EmbedderToConstellationMessage::Reload(webview_id) => {\n                self.handle_reload_msg(webview_id);\n            },",
        "            EmbedderToConstellationMessage::Reload(webview_id) => {\n                self.handle_reload_msg(webview_id);\n            },\n            EmbedderToConstellationMessage::Stop(webview_id) => {\n                self.handle_stop_msg(webview_id);\n            },",
        "EmbedderToConstellationMessage::Stop(webview_id)",
    )
    patch_file(
        root / "components/constellation/constellation.rs",
        """    #[servo_tracing::instrument(skip_all)]
    fn handle_reload_msg(&mut self, webview_id: WebViewId) {
        let browsing_context_id = BrowsingContextId::from(webview_id);
        let pipeline_id = match self.browsing_contexts.get(&browsing_context_id) {
            Some(browsing_context) => browsing_context.pipeline_id,
            None => {
                return warn!("{}: Got reload event after closure", browsing_context_id);
            },
        };
        self.send_message_to_pipeline(
            pipeline_id,
            ScriptThreadMessage::Reload(pipeline_id),
            "Got reload event after closure",
        );
    }""",
        """    #[servo_tracing::instrument(skip_all)]
    fn handle_reload_msg(&mut self, webview_id: WebViewId) {
        let browsing_context_id = BrowsingContextId::from(webview_id);
        let pipeline_id = match self.browsing_contexts.get(&browsing_context_id) {
            Some(browsing_context) => browsing_context.pipeline_id,
            None => {
                return warn!("{}: Got reload event after closure", browsing_context_id);
            },
        };
        self.send_message_to_pipeline(
            pipeline_id,
            ScriptThreadMessage::Reload(pipeline_id),
            "Got reload event after closure",
        );
    }

    #[servo_tracing::instrument(skip_all)]
    fn handle_stop_msg(&mut self, webview_id: WebViewId) {
        let pending_changes: Vec<_> = self
            .webviews
            .get_mut(&webview_id)
            .map(|webview| webview.pending_changes.drain(..).collect())
            .unwrap_or_default();
        for change in pending_changes {
            self.close_pipeline(
                change.new_pipeline_id,
                DiscardBrowsingContext::No,
                ExitPipelineMode::Normal,
            );
        }
        let browsing_context_id = BrowsingContextId::from(webview_id);
        if let Some(browsing_context) = self.browsing_contexts.get(&browsing_context_id) {
            let pipeline_id = browsing_context.pipeline_id;
            self.send_message_to_pipeline(
                pipeline_id,
                ScriptThreadMessage::Stop(pipeline_id),
                "Got stop event after closure",
            );
        }
    }""",
        "fn handle_stop_msg",
    )
    patch_file(
        root / "components/script/messaging.rs",
        "                ScriptThreadMessage::Reload(id, ..) => Some(*id),",
        "                ScriptThreadMessage::Reload(id, ..) => Some(*id),\n                ScriptThreadMessage::Stop(id, ..) => Some(*id),",
        "ScriptThreadMessage::Stop(id",
    )
    patch_file(
        root / "components/script/event_loop/script_thread.rs",
        "            ScriptThreadMessage::Reload(pipeline_id) => self.handle_reload(cx, pipeline_id),",
        "            ScriptThreadMessage::Reload(pipeline_id) => self.handle_reload(cx, pipeline_id),\n            ScriptThreadMessage::Stop(pipeline_id) => self.handle_stop(cx, pipeline_id),",
        "ScriptThreadMessage::Stop(pipeline_id)",
    )
    patch_file(
        root / "components/script/event_loop/script_thread.rs",
        """    fn handle_reload(&self, cx: &mut JSContext, pipeline_id: PipelineId) {
        let window = self.documents.borrow().find_window(pipeline_id);
        if let Some(window) = window {
            window.Location(cx).reload_without_origin_check(cx, &window);
        }
    }""",
        """    fn handle_reload(&self, cx: &mut JSContext, pipeline_id: PipelineId) {
        let window = self.documents.borrow().find_window(pipeline_id);
        if let Some(window) = window {
            window.Location(cx).reload_without_origin_check(cx, &window);
        }
    }

    fn handle_stop(&self, cx: &mut JSContext, pipeline_id: PipelineId) {
        let window = self.documents.borrow().find_window(pipeline_id);
        if let Some(window) = window {
            window.stop_loading(cx);
        }
    }""",
        "fn handle_stop(",
    )
    patch_file(
        root / "components/script/dom/window/window.rs",
        "    /// <https://html.spec.whatwg.org/multipage/#nav-stop>\n    fn stop_loading(&self, cx: &mut JSContext) {",
        "    /// <https://html.spec.whatwg.org/multipage/#nav-stop>\n    pub(crate) fn stop_loading(&self, cx: &mut JSContext) {",
        "pub(crate) fn stop_loading(",
    )
    patch_file(
        root / "components/servo/webview.rs",
        """    pub fn reload(&self) {
        self.inner_mut().load_status = LoadStatus::Started;
        self.servo()
            .constellation_proxy()
            .send(EmbedderToConstellationMessage::Reload(self.id()))
    }""",
        """    pub fn reload(&self) {
        self.inner_mut().load_status = LoadStatus::Started;
        self.servo()
            .constellation_proxy()
            .send(EmbedderToConstellationMessage::Reload(self.id()))
    }

    pub fn stop(&self) {
        self.inner_mut().load_status = LoadStatus::Stopped;
        self.servo()
            .constellation_proxy()
            .send(EmbedderToConstellationMessage::Stop(self.id()))
    }""",
        "pub fn stop(&self)",
    )

    # Patch 2: Synchronous document-start per-URL cosmetic/scriptlet hook.
    patch_file(
        root / "components/shared/embedder/user_contents.rs",
        "use std::path::PathBuf;\nuse std::sync::atomic::{AtomicU32, Ordering};",
        "use std::path::PathBuf;\nuse std::sync::atomic::{AtomicU32, Ordering};\nuse std::sync::{Arc, OnceLock};",
        "DocumentStartScriptProvider",
    )
    uc_path = root / "components/shared/embedder/user_contents.rs"
    uc_text = uc_path.read_text(encoding="utf-8")
    if "pub fn set_document_start_provider" not in uc_text:
        uc_text += """

pub type DocumentStartScriptProvider = Arc<dyn Fn(&str) -> Vec<String> + Send + Sync>;

static DOCUMENT_START_PROVIDER: OnceLock<DocumentStartScriptProvider> = OnceLock::new();

pub fn set_document_start_provider(provider: DocumentStartScriptProvider) {
    let _ = DOCUMENT_START_PROVIDER.set(provider);
}

pub fn document_start_scripts_for_url(url: &str) -> Vec<String> {
    DOCUMENT_START_PROVIDER
        .get()
        .map(|provider| provider(url))
        .unwrap_or_default()
}
"""
        uc_path.write_text(uc_text, encoding="utf-8")
        print(f"patched provider: {uc_path}")

    patch_file(
        root / "components/script/dom/html/document_structure/htmlheadelement.rs",
        "        load_script(self);",
        "        load_script(self, cx);",
        "load_script(self, cx);",
    )
    userscripts_path = root / "components/script/dom/userscripts.rs"
    userscripts_new = """/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

use embedder_traits::user_contents::document_start_scripts_for_url;
use js::context::JSContext;

use crate::dom::html::htmlheadelement::HTMLHeadElement;
use crate::dom::node::NodeTraits;
use crate::realms::enter_auto_realm;

pub(crate) fn load_script(head: &HTMLHeadElement, cx: &mut JSContext) {
    let doc = head.owner_document();
    let dynamic_scripts = document_start_scripts_for_url(doc.url().as_str());
    let userscripts = doc.window().userscripts().to_owned();
    if dynamic_scripts.is_empty() && userscripts.is_empty() {
        return;
    }
    let global_scope = doc.window().as_global_scope();
    let mut realm = enter_auto_realm(cx, global_scope);
    let cx = &mut realm.current_realm();

    for script_src in dynamic_scripts {
        _ = global_scope.evaluate_js_on_global(
            cx,
            script_src.into(),
            "servo-browser-document-start.js",
            None,
            None,
        );
    }

    for user_script in userscripts {
        _ = global_scope.evaluate_js_on_global(
            cx,
            user_script.script().into(),
            &user_script
                .source_file()
                .map(|path| path.to_string_lossy().to_string())
                .unwrap_or_default(),
            None,
            None,
        );
    }
}
"""
    userscripts_path.write_text(userscripts_new, encoding="utf-8")
    print(f"patched synchronous document-start: {userscripts_path}")


if __name__ == "__main__":
    main()
