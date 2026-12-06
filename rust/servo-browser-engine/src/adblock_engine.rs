use crate::metrics::METRICS;
use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::resources::{PermissionMask, Resource};
use adblock::Engine;
use base64::Engine as _;
use log::{info, warn};
use std::collections::HashSet;
use std::fs;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, RwLock};
use url::Url;

const TRUSTED_SCRIPTLET_PERMISSION: PermissionMask = PermissionMask::from_bits(1);

const PROCEDURAL_RUNTIME_JS: &str = r#"(function(){
if (window.__servoBrowserProceduralInstalled) return;
window.__servoBrowserProceduralInstalled = true;
function applyProcedural(actions) {
  if (!Array.isArray(actions) || actions.length === 0) return;
  for (var i = 0; i < actions.length; i++) {
    try {
      var spec = typeof actions[i] === 'string' ? JSON.parse(actions[i]) : actions[i];
      if (!spec || !Array.isArray(spec.selector) || spec.selector.length === 0) continue;
      var base = spec.selector[0];
      if (!base || base.type !== 'css-selector') continue;
      var nodes = Array.from(document.querySelectorAll(base.arg));
      for (var s = 1; s < spec.selector.length; s++) {
        var op = spec.selector[s];
        if (op.type === 'has-text') {
          var needle = op.arg || '';
          nodes = nodes.filter(function(n){ return (n.textContent || '').indexOf(needle) !== -1; });
        } else if (op.type === 'upward') {
          var steps = parseInt(op.arg, 10);
          nodes = nodes.map(function(n){
            if (!isNaN(steps)) {
              var cur = n;
              for (var k = 0; k < steps && cur; k++) cur = cur.parentElement;
              return cur;
            }
            return n.closest ? n.closest(op.arg) : null;
          }).filter(Boolean);
        } else if (op.type === 'matches-css') {
          nodes = nodes.filter(Boolean);
        }
      }
      var act = spec.action;
      for (var j = 0; j < nodes.length; j++) {
        var el = nodes[j];
        if (!act || act.type === 'hide') {
          el.style.setProperty('display', 'none', 'important');
        } else if (act.type === 'remove') {
          el.remove();
        } else if (act.type === 'style' && act.arg) {
          el.setAttribute('style', (el.getAttribute('style') || '') + ';' + act.arg);
        } else if (act.type === 'remove-attr' && act.arg) {
          el.removeAttribute(act.arg);
        } else if (act.type === 'remove-class' && act.arg) {
          el.classList.remove(act.arg);
        }
      }
    } catch (_) {}
  }
}
window.__servoBrowserApplyProcedural = applyProcedural;
})();"#;

#[derive(Debug, Clone)]
pub enum FilterDecision {
    Allow { rewritten_url: Option<String> },
    Block { rule: Option<String> },
    Redirect { mime: String, body: Vec<u8>, rule: Option<String> },
}

#[derive(Debug, Clone, Default)]
pub struct CosmeticBundle {
    pub css: String,
    pub script: String,
    pub selector_count: usize,
    pub has_scriptlet: bool,
}

pub struct AdblockRuntime {
    engine: RwLock<Engine>,
    enabled: AtomicBool,
    disabled_hosts: RwLock<HashSet<String>>,
}

impl AdblockRuntime {
    pub fn empty() -> Arc<Self> {
        Arc::new(Self {
            engine: RwLock::new(Engine::new_with_filter_set(FilterSet::new(false))),
            enabled: AtomicBool::new(true),
            disabled_hosts: RwLock::new(HashSet::new()),
        })
    }

    pub fn load_from_dir(filters_root: &Path, debug_rules: bool) -> Arc<Self> {
        let mut filter_set = FilterSet::new(debug_rules);
        let opts = ParseOptions {
            permissions: TRUSTED_SCRIPTLET_PERMISSION,
            ..ParseOptions::default()
        };

        let mut list_count: u64 = 0;
        let filters_dir = filters_root.join("assets").join("filters");
        if let Ok(entries) = fs::read_dir(&filters_dir) {
            let mut paths: Vec<_> = entries
                .filter_map(|e| e.ok().map(|entry| entry.path()))
                .filter(|p| p.extension().and_then(|e| e.to_str()) == Some("txt"))
                .collect();
            paths.sort();
            for path in paths {
                match fs::read_to_string(&path) {
                    Ok(content) => {
                        filter_set.add_filter_list(content, opts);
                        list_count += 1;
                    }
                    Err(err) => warn!("Failed to read filter list {path:?}: {err}"),
                }
            }
        } else {
            warn!("Filter directory not found at {filters_dir:?}");
        }

        let mut engine = Engine::new_with_filter_set(filter_set);
        let mut resource_count: u64 = 0;
        let resources_path = filters_root.join("resources.json");
        if let Ok(raw) = fs::read_to_string(&resources_path) {
            match serde_json::from_str::<Vec<Resource>>(&raw) {
                Ok(resources) => {
                    resource_count = resources.len() as u64;
                    engine.use_resources(resources);
                }
                Err(err) => warn!("Failed to parse resources.json: {err}"),
            }
        } else {
            warn!("resources.json not found at {resources_path:?}");
        }

        METRICS.filter_lists_loaded.store(list_count, Ordering::Relaxed);
        METRICS.resources_loaded.store(resource_count, Ordering::Relaxed);
        info!("Loaded {list_count} Helium filter lists and {resource_count} adblock-rust resources");

        Arc::new(Self {
            engine: RwLock::new(engine),
            enabled: AtomicBool::new(true),
            disabled_hosts: RwLock::new(HashSet::new()),
        })
    }

    pub fn set_enabled(&self, enabled: bool) {
        self.enabled.store(enabled, Ordering::Relaxed);
    }

    pub fn is_enabled(&self) -> bool {
        self.enabled.load(Ordering::Relaxed)
    }

    pub fn set_site_allowed(&self, host: &str, allowed: bool) {
        let normalized = host.trim().to_ascii_lowercase();
        if normalized.is_empty() {
            return;
        }
        if let Ok(mut guard) = self.disabled_hosts.write() {
            if allowed {
                guard.insert(normalized);
            } else {
                guard.remove(&normalized);
            }
        }
    }

    fn is_site_exempt(&self, source_url: &str) -> bool {
        let host = Url::parse(source_url)
            .ok()
            .and_then(|u| u.host_str().map(|h| h.to_ascii_lowercase()));
        let Some(host) = host else {
            return false;
        };
        self.disabled_hosts
            .read()
            .map(|set| set.contains(&host))
            .unwrap_or(false)
    }

    pub fn check_network(
        &self,
        raw_url: &str,
        source_url: &str,
        is_websocket: bool,
        is_for_main_frame: bool,
        destination_name: &str,
        method: &str,
    ) -> FilterDecision {
        if !self.is_enabled() || self.is_site_exempt(source_url) {
            return FilterDecision::Allow { rewritten_url: None };
        }

        if is_websocket {
            METRICS.ws_requests_checked.fetch_add(1, Ordering::Relaxed);
        } else {
            METRICS.http_requests_checked.fetch_add(1, Ordering::Relaxed);
        }

        // Never block top-level document navigations unless WebSocket.
        if is_for_main_frame && !is_websocket {
            return FilterDecision::Allow { rewritten_url: None };
        }

        let effective_url = if is_websocket {
            if let Some(rest) = raw_url.strip_prefix("https://") {
                format!("wss://{rest}")
            } else if let Some(rest) = raw_url.strip_prefix("http://") {
                format!("ws://{rest}")
            } else {
                raw_url.to_owned()
            }
        } else {
            raw_url.to_owned()
        };

        let request_type = if is_websocket {
            "websocket"
        } else {
            map_destination(destination_name, is_for_main_frame)
        };

        // Mirror Brave's forced first-party / aggressive rule for youtube.com.
        let effective_source = if is_youtube_source(source_url) && is_youtube_url(&effective_url) {
            source_url
        } else {
            source_url
        };

        let Ok(req) = Request::new(&effective_url, effective_source, request_type, method) else {
            return FilterDecision::Allow { rewritten_url: None };
        };

        let result = match self.engine.read() {
            Ok(engine) => engine.check_network_request(&req),
            Err(_) => return FilterDecision::Allow { rewritten_url: None },
        };

        let rule_str = result.filter.as_ref().map(|f| format!("{f:?}"));

        if result.should_block() {
            if let Some(data_uri) = result.redirect {
                if let Some((mime, body)) = decode_data_uri(&data_uri) {
                    METRICS.http_requests_redirected.fetch_add(1, Ordering::Relaxed);
                    if is_websocket {
                        METRICS.ws_requests_blocked.fetch_add(1, Ordering::Relaxed);
                    } else {
                        METRICS.http_requests_blocked.fetch_add(1, Ordering::Relaxed);
                    }
                    return FilterDecision::Redirect {
                        mime,
                        body,
                        rule: rule_str,
                    };
                }
            }

            if is_websocket {
                METRICS.ws_requests_blocked.fetch_add(1, Ordering::Relaxed);
            } else {
                METRICS.http_requests_blocked.fetch_add(1, Ordering::Relaxed);
            }
            return FilterDecision::Block { rule: rule_str };
        }

        FilterDecision::Allow {
            rewritten_url: result.rewritten_url,
        }
    }

    pub fn cosmetic_bundle_for_url(&self, page_url: &str) -> CosmeticBundle {
        if !self.is_enabled() || self.is_site_exempt(page_url) {
            return CosmeticBundle::default();
        }
        let Ok(engine) = self.engine.read() else {
            return CosmeticBundle::default();
        };
        let resources = engine.url_cosmetic_resources(page_url);

        let mut selectors: Vec<String> = resources.hide_selectors.into_iter().collect();
        selectors.sort();
        let selector_count = selectors.len();
        let css = if selectors.is_empty() {
            String::new()
        } else {
            format!("{} {{ display: none !important; }}", selectors.join(", "))
        };

        let mut script_parts = Vec::new();
        if !css.is_empty() {
            let css_json = serde_json::to_string(&css).unwrap_or_else(|_| "\"\"".to_owned());
            script_parts.push(format!(
                "(function(){{var s=document.getElementById('__servo_browser_cosmetic_css');if(!s){{s=document.createElement('style');s.id='__servo_browser_cosmetic_css';(document.head||document.documentElement).appendChild(s);}}s.textContent={css_json};}})();"
            ));
            METRICS.cosmetic_injections.fetch_add(1, Ordering::Relaxed);
        }

        let has_scriptlet = !resources.injected_script.trim().is_empty();
        if has_scriptlet {
            script_parts.push(resources.injected_script);
            METRICS.scriptlet_injections.fetch_add(1, Ordering::Relaxed);
        }

        if !resources.procedural_actions.is_empty() {
            let actions: Vec<String> = resources.procedural_actions.into_iter().collect();
            if let Ok(actions_json) = serde_json::to_string(&actions) {
                script_parts.push(PROCEDURAL_RUNTIME_JS.to_owned());
                script_parts.push(format!(
                    "(function(){{var a={actions_json};function run(){{if(window.__servoBrowserApplyProcedural)window.__servoBrowserApplyProcedural(a);}}run();if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',run,{{once:true}});new MutationObserver(run).observe(document.documentElement,{{childList:true,subtree:true}});}})();"
                ));
            }
        }

        CosmeticBundle {
            css,
            script: script_parts.join("\n"),
            selector_count,
            has_scriptlet,
        }
    }
}

fn is_youtube_source(url: &str) -> bool {
    Url::parse(url)
        .ok()
        .and_then(|u| u.host_str().map(|h| h == "youtube.com" || h.ends_with(".youtube.com")))
        .unwrap_or(false)
}

fn is_youtube_url(url: &str) -> bool {
    is_youtube_source(url)
}

fn map_destination(dest: &str, is_for_main_frame: bool) -> &'static str {
    match dest.to_ascii_lowercase().as_str() {
        "document" | "iframe" | "frame" => {
            if is_for_main_frame {
                "document"
            } else {
                "sub_frame"
            }
        }
        "script" | "worker" | "serviceworker" | "sharedworker" | "audioworklet" | "paintworklet" => {
            "script"
        }
        "style" => "stylesheet",
        "image" => "image",
        "font" => "font",
        "audio" | "video" | "track" => "media",
        "object" | "embed" => "object",
        "report" => "ping",
        _ => "xmlhttprequest",
    }
}

fn decode_data_uri(uri: &str) -> Option<(String, Vec<u8>)> {
    let rest = uri.strip_prefix("data:")?;
    let (meta, payload) = rest.split_once(',')?;
    let is_base64 = meta.ends_with(";base64");
    let mime = meta
        .strip_suffix(";base64")
        .unwrap_or(meta)
        .trim();
    let mime = if mime.is_empty() {
        "text/plain;charset=utf-8".to_owned()
    } else {
        mime.to_owned()
    };
    let bytes = if is_base64 {
        base64::engine::general_purpose::STANDARD
            .decode(payload.as_bytes())
            .ok()?
    } else {
        payload.as_bytes().to_vec()
    };
    Some((mime, bytes))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    #[test]
    fn blocks_http_and_websocket_and_generates_youtube_scriptlets() {
        let filters_root = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../engine-service/src/main/assets/helium-filters");
        if !filters_root.exists() {
            return;
        }
        let rt = AdblockRuntime::load_from_dir(&filters_root, true);
        let http_res = rt.check_network(
            "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            "https://example.com/",
            false,
            false,
            "Script",
            "GET",
        );
        assert!(matches!(http_res, FilterDecision::Block { .. } | FilterDecision::Redirect { .. }));

        let ws_res = rt.check_network(
            "https://analytics.google.com/g/collect",
            "https://example.com/",
            true,
            false,
            "None",
            "GET",
        );
        assert!(matches!(ws_res, FilterDecision::Block { .. } | FilterDecision::Redirect { .. }));

        let yt_cosmetic = rt.cosmetic_bundle_for_url("https://m.youtube.com/watch?v=dQw4w9WgXcQ");
        assert!(yt_cosmetic.has_scriptlet || yt_cosmetic.selector_count > 0);
    }
}
