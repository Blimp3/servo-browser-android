#!/usr/bin/env python3
"""Runs the mobile Web Platform Tests in Servo Browser on a connected phone."""
import argparse
import http.server
import json
import os
import queue
import re
import signal
import subprocess
import sys
import threading
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

from phone import Phone, git_head

BENCH = Path(__file__).resolve().parent
SERVO = BENCH / "checkout" / "servo"
WPT = SERVO / "tests" / "wpt" / "tests"
META = SERVO / "tests" / "wpt" / "meta"
MANIFEST = BENCH / "checkout" / "wpt-manifest.json"
PACKAGE = "org.servobrowser.browser.dev"
ORIGIN = "http://web-platform.test:8000"
CONTROL_PORT = 18800
PORTS = {
    "http": [8000, 8001], "http-local": [8002], "http-public": [8003],
    "https": [8443, 8444], "https-local": [8445], "https-public": [8446],
    "h2": [9000], "ws": [8666], "wss": [8667], "webtransport-h3": [11000], "dns": [8053],
}
HARNESS_STATUS = {0: "OK", 1: "ERROR", 2: "TIMEOUT", 3: "PRECONDITION_FAILED"}
SUBTEST_STATUS = {0: "PASS", 1: "FAIL", 2: "TIMEOUT", 3: "NOTRUN", 4: "PRECONDITION_FAILED"}
# testharness.js ends a test by itself after 10 or 60 seconds. This margin covers page load.
MARGIN_S = 8

CALIBRATION_PAGE = """<!doctype html><meta name="viewport" content="width=device-width">
<title>calibration</title><style>body{height:100vh;margin:0;background:#cde}</style>
<script>
addEventListener("touchstart", (e) => {
  const r = new XMLHttpRequest();
  r.open("POST", "/calibrated");
  r.send(JSON.stringify({x: e.touches[0].clientX, y: e.touches[0].clientY, scale: devicePixelRatio}));
});
onload = () => { const r = new XMLHttpRequest(); r.open("POST", "/ready"); r.send(); };
</script>"""


@dataclass(frozen=True)
class Test:
    id: str
    path: str
    timeout_s: int


@dataclass
class Outcome:
    test: str
    status: str
    message: str = ""
    subtests: list = field(default_factory=list)


def load_tests():
    """Returns the tests to run and, per reason, the number of tests that are left out."""
    subprocess.run(
        [sys.executable, "wpt", "manifest", "--no-download", "-p", str(MANIFEST)],
        cwd=WPT, check=True, capture_output=True,
    )
    lines = (BENCH / "mobile-tests.txt").read_text().splitlines()
    dirs = [line.strip() for line in lines if line.strip() and not line.startswith("#")]
    tests, left_out = [], {}

    def walk(node, path):
        for name, child in node.items():
            here = f"{path}/{name}" if path else name
            if isinstance(child, dict):
                yield from walk(child, here)
            else:
                yield here, child[1:]

    for kind, tree in json.loads(MANIFEST.read_text())["items"].items():
        if kind == "support":
            continue
        for path, items in walk(tree, ""):
            if not any(path.startswith(d + "/") for d in dirs):
                continue
            for item in items:
                url, extras = item[0] or path, item[-1]
                reason = None
                if kind != "testharness":
                    reason = kind
                elif ".https." in url or ".h2." in url:
                    reason = "https"
                if reason:
                    left_out[reason] = left_out.get(reason, 0) + 1
                else:
                    tests.append(Test("/" + url, path, 60 if extras.get("timeout") == "long" else 10))
    return sorted(tests, key=lambda t: t.id), left_out


class Control:
    """Hands out tests to the page and takes results and touch requests back."""

    def __init__(self, phone, log):
        self.phone = phone
        self.log = log
        self.tests = []
        self.index = 0
        self.origin = (0, 0)
        self.inbox = queue.Queue()
        self.lock = threading.Lock()
        control = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def reply(self, body="", kind="text/plain"):
                data = body.encode()
                self.send_response(200)
                self.send_header("Access-Control-Allow-Origin", "*")
                self.send_header("Content-Type", kind)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                self.reply(CALIBRATION_PAGE, "text/html")

            def do_POST(self):
                body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
                data = json.loads(body) if body else {}
                if self.path == "/result":
                    self.reply(control.accept(data))
                elif self.path == "/touch":
                    x, y = control.origin
                    phone.touch(data["action"], x + data["x"], y + data["y"])
                    self.reply()
                else:
                    control.inbox.put((self.path, data))
                    self.reply()

            def log_message(self, *args):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", CONTROL_PORT), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def accept(self, data):
        """Stores the result of the current test and returns the URL of the next one."""
        with self.lock:
            if self.index >= len(self.tests) or data["id"] != self.tests[self.index].id:
                return ""
            if "unsupported" in data:
                outcome = Outcome(data["id"], "NOT_DRIVEN", data["unsupported"])
            else:
                subtests = [[n, SUBTEST_STATUS[s], m or ""] for n, s, m in data["subtests"]]
                outcome = Outcome(data["id"], HARNESS_STATUS[data["status"]], data["message"] or "", subtests)
            self.index += 1
            self.inbox.put(("/result", outcome))
            return self.url() or "about:blank"

    def url(self):
        return ORIGIN + self.tests[self.index].id if self.index < len(self.tests) else None

    def give_up(self, status, message):
        with self.lock:
            outcome = Outcome(self.tests[self.index].id, status, message)
            self.index += 1
            return outcome

    def calibrate(self):
        """Finds where the page starts on the screen from one real touch."""
        self.phone.open(f"http://web-platform.test:{CONTROL_PORT}/")
        self.wait_for("/ready", 30)
        time.sleep(1)
        width, height = map(int, re.search(r"(\d+)x(\d+)", self.phone.shell("wm size")).groups())
        x, y = width // 2, height // 2
        self.phone.touch("DOWN", x, y)
        self.phone.touch("UP", x, y)
        seen = self.wait_for("/calibrated", 10)
        self.origin = (x - seen["x"] * seen["scale"], y - seen["y"] * seen["scale"])
        return {"origin": [round(v, 1) for v in self.origin], "scale": seen["scale"]}

    def wait_for(self, path, timeout_s):
        deadline = time.monotonic() + timeout_s
        while True:
            got, data = self.inbox.get(timeout=max(0.1, deadline - time.monotonic()))
            if got == path:
                return data

    def run(self, tests):
        self.tests, self.index = tests, 0
        outcomes, retried = [], set()
        pid = self.start_browser()
        while self.index < len(tests):
            test = tests[self.index]
            outcome = self.wait_result(test, pid)
            if outcome is None:
                status = "CRASH" if self.phone.engine_pid() != pid else "TIMEOUT"
                # The page before this one can be the cause, so a second try runs in a new process.
                if test.id in retried:
                    outcomes.append(self.give_up(status, "no result from the page"))
                    self.progress(outcomes)
                retried.add(test.id)
                pid = self.start_browser()
            else:
                outcomes.append(outcome)
                self.progress(outcomes)
        return outcomes, sorted(retried)

    def start_browser(self):
        if not self.url():
            return ""
        self.phone.require_unlocked()
        self.phone.open(self.url())
        return self.phone.engine_pid()

    def wait_result(self, test, pid):
        deadline = time.monotonic() + test.timeout_s + MARGIN_S
        while time.monotonic() < deadline:
            try:
                path, outcome = self.inbox.get(timeout=2)
            except queue.Empty:
                if self.phone.engine_pid() != pid:
                    return None
                continue
            if path == "/result":
                return outcome
        return None

    def progress(self, outcomes):
        last = outcomes[-1]
        with self.log.open("a") as log:
            log.write(json.dumps(vars(last)) + "\n")
        passed = sum(s[1] == "PASS" for s in last.subtests)
        print(f"{len(outcomes)}/{len(self.tests)} {last.status:10} {passed}/{len(last.subtests)} {last.test}", flush=True)


def start_test_server(run_dir):
    hooks = str(BENCH / "wpt-hooks")
    config = run_dir / "serve.json"
    config.write_text(json.dumps({
        "server_host": "127.0.0.1",
        "check_subdomains": False,
        "ports": PORTS,
        "aliases": [
            {"url-path": f"/resources/{name}", "local-dir": hooks}
            for name in ("testharnessreport.js", "testdriver-vendor.js")
        ],
    }))
    log = open(run_dir / "serve.log", "w")
    server = subprocess.Popen(
        [sys.executable, "wpt", "serve", "--config", str(config)],
        cwd=WPT, stdout=log, stderr=subprocess.STDOUT, start_new_session=True,
    )
    for _ in range(60):
        time.sleep(1)
        probe = subprocess.run(
            ["curl", "-sf", "-H", "Host: web-platform.test:8000", "http://127.0.0.1:8000/resources/testdriver-vendor.js"],
            capture_output=True, text=True,
        )
        if str(CONTROL_PORT) in probe.stdout:
            return server
        if server.poll() is not None:
            break
    stop_test_server(server)
    raise SystemExit(f"The test server did not start. See {log.name}")


def stop_test_server(server):
    """The server runs one process for each port, so the whole group has to end."""
    try:
        os.killpg(server.pid, signal.SIGTERM)
    except ProcessLookupError:
        pass
    server.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--only", default="", help="run the tests whose URL contains this text")
    parser.add_argument("--out", type=Path, default=None)
    args = parser.parse_args()

    started = datetime.now(timezone.utc)
    run_dir = BENCH / "runs" / started.strftime("wpt-%Y%m%dT%H%M%SZ")
    run_dir.mkdir(parents=True)
    tests, left_out = load_tests()
    tests = [t for t in tests if args.only in t.id]

    phone = Phone(PACKAGE)
    phone.require_unlocked()
    phone.reverse(CONTROL_PORT, *(p for ports in PORTS.values() for p in ports))
    hosts = (SERVO / "tests" / "wpt" / "hosts").read_text()
    phone.write_private_file("files/wpt-hosts", hosts)
    server = start_test_server(run_dir)
    try:
        control = Control(phone, run_dir / "outcomes.jsonl")
        calibration = control.calibrate()
        print(f"calibration {calibration}, {len(tests)} tests", flush=True)
        outcomes, retried = control.run(tests)
        apk = phone.shell(f"pm path {PACKAGE}").removeprefix("package:")
        result = {
            "started": started.isoformat(timespec="seconds"),
            "minutes": round((datetime.now(timezone.utc) - started).total_seconds() / 60, 1),
            "repository": git_head(),
            "apk_sha256": phone.shell(f"sha256sum {apk}").split()[0],
            "phone": phone.describe(),
            "calibration": calibration,
            "tests_left_out": left_out,
            "retried": retried,
            "outcomes": [vars(o) for o in outcomes],
        }
        out = args.out or run_dir / "result.json"
        out.write_text(json.dumps(result, indent=1))
        print(out)
    finally:
        phone.stop()
        phone.remove_private_file("files/wpt-hosts")
        stop_test_server(server)


if __name__ == "__main__":
    main()
