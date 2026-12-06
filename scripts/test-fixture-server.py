#!/usr/bin/env python3
"""Local HTTP + WebSocket test fixture server for live Android verification."""
import base64
import hashlib
import http.server
import json
import socketserver
import threading
import time

PORT = 18765
EVENTS = []
LOCK = threading.Lock()


def record(kind: str, path: str, headers: dict) -> None:
    with LOCK:
        EVENTS.append({"t": time.time(), "kind": kind, "path": path, "upgrade": headers.get("Upgrade", "")})


HTML_PAGE = """<!doctype html>
<html>
<head>
  <meta charset="utf-8">
  <title>Servo Browser Verification Page</title>
  <style>
    body { font-family: sans-serif; margin: 0; padding: 16px; background: #1a1c1c; color: #e3e2e2; }
    .card { padding: 18px; margin: 12px 0; border-radius: 8px; background: #242626; border: 1px solid #464747; }
    #status { font-family: monospace; font-size: 13px; white-space: pre-wrap; }
  </style>
</head>
<body>
  <h1>Servo Browser Live Fixture</h1>
  <div id="status">running checks...</div>
  <div class="ad-banner adsbox pub_300x250" id="cosmetic-ad">COSMETIC_AD_ELEMENT</div>
  <div id="scroll-container"></div>
  <script>
    const out = { httpTrackerBlocked: false, wsTrackerBlocked: false, cosmeticHidden: false };
    function render() {
      const ad = document.getElementById('cosmetic-ad');
      if (ad) {
        const cs = getComputedStyle(ad);
        out.cosmeticHidden = (cs.display === 'none');
      }
      document.getElementById('status').textContent = JSON.stringify(out, null, 2);
      document.title = 'VERIFY:' + JSON.stringify(out);
    }

    fetch('https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js')
      .then(() => { out.httpTrackerBlocked = false; render(); })
      .catch(() => { out.httpTrackerBlocked = true; render(); });

    try {
      const ws = new WebSocket('wss://analytics.google.com/g/collect');
      ws.onerror = () => { out.wsTrackerBlocked = true; render(); };
      ws.onclose = () => { out.wsTrackerBlocked = true; render(); };
    } catch (_) {
      out.wsTrackerBlocked = true;
      render();
    }

    const sc = document.getElementById('scroll-container');
    for (let i = 0; i < 60; i++) {
      const d = document.createElement('div');
      d.className = 'card';
      d.textContent = 'Scroll card #' + i + ' for 60Hz and 120Hz frame pacing test';
      sc.appendChild(d);
    }
    setInterval(render, 500);
    render();
  </script>
</body>
</html>
"""


class FixtureHandler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        record("GET", self.path, dict(self.headers))
        if self.headers.get("Upgrade", "").lower() == "websocket":
            key = self.headers.get("Sec-WebSocket-Key", "")
            accept = base64.b64encode(
                hashlib.sha1((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()
            ).decode()
            self.send_response(101, "Switching Protocols")
            self.send_header("Upgrade", "websocket")
            self.send_header("Connection", "Upgrade")
            self.send_header("Sec-WebSocket-Accept", accept)
            self.end_headers()
            return

        if self.path == "/events":
            with LOCK:
                body = json.dumps(EVENTS).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return

        if self.path == "/slow":
            time.sleep(10)
            body = b"slow done"
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return

        body = HTML_PAGE.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, format, *args):
        pass


class ThreadedServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    allow_reuse_address = True


if __name__ == "__main__":
    srv = ThreadedServer(("127.0.0.1", PORT), FixtureHandler)
    print(f"Fixture server listening on http://127.0.0.1:{PORT}", flush=True)
    srv.serve_forever()
