#!/usr/bin/env python3
"""Measures the time between displayed frames while a page scrolls, at 60 Hz and at 120 Hz."""
import argparse
import http.server
import json
import re
import statistics
import threading
import time
from datetime import datetime, timezone
from pathlib import Path

from phone import Phone, Touchscreen, git_head

BENCH = Path(__file__).resolve().parent
PACKAGE = "org.servobrowser.browser.dev"
PREFS = "shared_prefs/servo_browser_prefs.xml"
PORT = 18765
MODES = {"HZ_60": 60, "HZ_120": 120}
# SurfaceFlinger keeps the last 128 frames of a surface, so a sample stays near one second.
SAMPLE_MS = 1000
NOT_DISPLAYED = 2**63 - 1


class Page:
    def __init__(self):
        self.ready = threading.Event()
        page = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def answer(self, data=b""):
                self.send_response(200)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                self.answer((BENCH / "scroll-page.html").read_bytes())

            def do_POST(self):
                self.rfile.read(int(self.headers.get("Content-Length", 0)))
                self.answer()
                page.ready.set()

            def log_message(self, *args):
                pass

        server = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()


def set_refresh_rate(phone, mode):
    phone.stop()
    phone.write_private_file(
        PREFS,
        "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n"
        f"<map><string name=\"refresh_rate_mode\">{mode}</string></map>\n",
    )


def page_layer(phone):
    layers = phone.shell("dumpsys SurfaceFlinger --list")
    names = re.findall(rf"\{{(.*SurfaceView\[{re.escape(PACKAGE)}/[^\]]*\]\(BLAST\)#\d+)", layers)
    if len(names) != 1:
        raise RuntimeError(f"expected one page surface, found {names}")
    return names[0]


def sample(phone, layer, scroll):
    """Returns the display period and the display times of one second of scrolling, in ms."""
    phone.shell(f"dumpsys SurfaceFlinger --latency-clear '{layer}'")
    scroll(SAMPLE_MS)
    out = phone.shell(f"dumpsys SurfaceFlinger --latency '{layer}'").splitlines()
    period = int(out[0]) / 1e6
    times = [int(row.split()[1]) for row in out[1:] if len(row.split()) == 3]
    shown = sorted(t / 1e6 for t in times if 0 < t < NOT_DISPLAYED)
    # The last frame before the sample can reach the record after it was cleared.
    return period, [t for t in shown if t > shown[-1] - SAMPLE_MS - 100]


def summarize(period, gaps):
    ordered = sorted(gaps)

    def percentile(p):
        return round(ordered[min(len(ordered) - 1, int(len(ordered) * p / 100))], 2)

    return {
        "period_ms": round(period, 2),
        "frames": len(gaps),
        "frames_per_second": round(1000 * len(gaps) / sum(gaps), 1),
        "p50_ms": percentile(50),
        "p90_ms": percentile(90),
        "p99_ms": percentile(99),
        "max_ms": round(ordered[-1], 2),
        "late_percent": round(100 * sum(g > 1.5 * period for g in gaps) / len(gaps), 2),
    }


def run_once(phone, page, touchscreen, mode, workload, samples):
    set_refresh_rate(phone, mode)
    page.ready.clear()
    phone.open(f"http://127.0.0.1:{PORT}/{'#auto' if workload == 'page' else ''}")
    if not page.ready.wait(60):
        raise RuntimeError("the scroll page did not load")
    time.sleep(3)
    layer = page_layer(phone)
    before = phone.metrics()
    scroll = touchscreen.swipe_up if workload == "touch" else lambda ms: time.sleep(ms / 1000)
    gaps, periods = [], set()
    for _ in range(samples):
        period, times = sample(phone, layer, scroll)
        periods.add(round(period, 2))
        gaps += [b - a for a, b in zip(times, times[1:])]
    after = phone.metrics()
    presented = after["native_normal"]["frames_presented_total"] - before["native_normal"]["frames_presented_total"]
    if len(periods) != 1 or abs(1000 / period - MODES[mode]) > 1:
        raise RuntimeError(f"the display ran at {periods} ms in mode {mode}")
    if presented < len(gaps):
        raise RuntimeError(f"the engine presented {presented} frames, the display showed {len(gaps)}")
    return {
        "mode": mode, "workload": workload, **summarize(period, gaps),
        "battery_c": int(re.search(r"temperature: (\d+)", phone.shell("dumpsys battery")).group(1)) / 10,
        "thermal_status": int(re.search(r"Thermal Status: (\d+)", phone.shell("dumpsys thermalservice")).group(1)),
        "gaps_ms": [round(g, 2) for g in gaps],
    }


def save(phone, started, runs, stopped=None):
    """Writes the complete rounds, so that each mode and workload has the same number of runs."""
    configurations = 2 * len(MODES)
    runs = runs[:len(runs) // configurations * configurations]
    if not runs:
        raise SystemExit(stopped)
    groups = {}
    for run in runs:
        groups.setdefault(f"{run['workload']}/{run['mode']}", []).append(run)
    keys = ("frames_per_second", "p50_ms", "p90_ms", "p99_ms", "max_ms", "late_percent")
    apk = phone.shell(f"pm path {PACKAGE}").removeprefix("package:")
    result = {
        "started": started.isoformat(timespec="seconds"),
        "stopped": stopped,
        "repository": git_head(),
        "apk_sha256": phone.shell(f"sha256sum {apk}").split()[0],
        "phone": phone.describe(),
        "summary": {
            name: {k: {"median": statistics.median(r[k] for r in group),
                       "min": min(r[k] for r in group), "max": max(r[k] for r in group)} for k in keys}
            for name, group in groups.items()
        },
        "runs": runs,
    }
    out = BENCH / "runs" / started.strftime("frames-%Y%m%dT%H%M%SZ.json")
    out.parent.mkdir(exist_ok=True)
    out.write_text(json.dumps(result))
    for name, values in result["summary"].items():
        print(name, {k: v["median"] for k, v in values.items()})
    print(out)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rounds", type=int, default=3)
    parser.add_argument("--samples", type=int, default=15, help="one-second samples in each run")
    args = parser.parse_args()

    phone = Phone(PACKAGE)
    phone.require_unlocked()
    phone.reverse(PORT)
    page = Page()
    touchscreen = Touchscreen(phone)
    started = datetime.now(timezone.utc)
    runs, stopped = [], None
    phone.write_private_file("files/wpt-hosts", "")
    try:
        for number in range(args.rounds):
            for workload in ("touch", "page"):
                for mode in MODES:
                    run = run_once(phone, page, touchscreen, mode, workload, args.samples)
                    runs.append(run)
                    print(number + 1, {k: v for k, v in run.items() if k != "gaps_ms"}, flush=True)
    except RuntimeError as error:
        # Android can lower the refresh rate by itself, for example when the phone is warm.
        stopped = str(error)
        print("stopped:", stopped)
    finally:
        touchscreen.close()
        phone.stop()
        phone.remove_private_file("files/wpt-hosts")
        phone.remove_private_file(PREFS)
    save(phone, started, runs, stopped)


if __name__ == "__main__":
    main()
