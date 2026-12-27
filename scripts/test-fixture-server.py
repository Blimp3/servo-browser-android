#!/usr/bin/env python3
"""Local HTTP + WebSocket test fixture server for live Android verification."""
import base64
import hashlib
import http.server
import json
import pathlib
import socketserver
import sys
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


WEBGL2_PAGE = """<!doctype html>
<html>
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width">
  <title>WebGL 2 check</title>
</head>
<body>
  <h1>WebGL 2 check</h1>
  <canvas id="view" width="240" height="120"></canvas>
  <pre id="status">running</pre>
  <script type="module">
    const result = { wasm: false, webgl2: false, left: [], right: [], glError: -1, error: '' };
    try {
      const bytes = Uint8Array.from(atob('@WASM@'), (c) => c.charCodeAt(0));
      const { instance } = await WebAssembly.instantiate(bytes);
      const { corners, memory } = instance.exports;
      const quad = new Float32Array(memory.buffer, corners(0.4), 8);
      result.wasm = true;

      const gl = document.getElementById('view').getContext('webgl2');
      result.webgl2 = gl !== null;
      const program = gl.createProgram();
      const shader = (type, source) => {
        const s = gl.createShader(type);
        gl.shaderSource(s, source);
        gl.compileShader(s);
        if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
        gl.attachShader(program, s);
      };
      shader(gl.VERTEX_SHADER, `#version 300 es
        layout(location = 0) in vec2 corner;
        flat out int side;
        void main() {
          side = gl_InstanceID;
          gl_Position = vec4(corner + vec2(side == 0 ? -0.5 : 0.5, 0.0), 0.0, 1.0);
        }`);
      shader(gl.FRAGMENT_SHADER, `#version 300 es
        precision highp float;
        uniform highp usampler2D palette;
        flat in int side;
        out vec4 color;
        void main() { color = vec4(texelFetch(palette, ivec2(side, 0), 0)); }`);
      gl.linkProgram(program);
      if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(program));
      gl.useProgram(program);
      gl.bindVertexArray(gl.createVertexArray());
      gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
      gl.bufferData(gl.ARRAY_BUFFER, quad, gl.STATIC_DRAW);
      gl.enableVertexAttribArray(0);
      gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
      gl.activeTexture(gl.TEXTURE1);
      gl.bindTexture(gl.TEXTURE_2D, gl.createTexture());
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
      const colors = new Uint8Array([1, 0, 0, 1, 0, 1, 0, 1]);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8UI, 2, 1, 0, gl.RGBA_INTEGER, gl.UNSIGNED_BYTE, colors);
      gl.uniform1i(gl.getUniformLocation(program, 'palette'), 1);
      const draw = () => gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, 2);
      draw();
      result.glError = gl.getError();
      const read = (x) => {
        const p = new Uint8Array(4);
        gl.readPixels(x, 60, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, p);
        return [...p];
      };
      result.left = read(60);
      result.right = read(180);
      // The picture on the screen comes from a single draw without a later read.
      setTimeout(draw, 300);
    } catch (e) {
      result.error = String(e);
    }
    const ok = result.left.join() === '255,0,0,255' && result.right.join() === '0,255,0,255' && result.glError === 0;
    document.getElementById('status').textContent = (ok ? 'PASS ' : 'FAIL ') + JSON.stringify(result, null, 2);
    if (location.protocol === 'http:') fetch('/webgl2-' + (ok ? 'pass' : 'fail') + location.search);
  </script>
</body>
</html>
"""


def webgl2_page() -> str:
    wasm = pathlib.Path(__file__).with_name("webgl2-fixture.wasm").read_bytes()
    return WEBGL2_PAGE.replace("@WASM@", base64.b64encode(wasm).decode())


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

        body = (webgl2_page() if self.path.split("?")[0] == "/webgl2" else HTML_PAGE).encode()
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
    if sys.argv[1:] == ["--webgl2-page"]:
        sys.exit(print(webgl2_page()))
    srv = ThreadedServer(("127.0.0.1", PORT), FixtureHandler)
    print(f"Fixture server listening on http://127.0.0.1:{PORT}", flush=True)
    srv.serve_forever()
