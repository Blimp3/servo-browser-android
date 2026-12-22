#!/usr/bin/env python3
"""Combines the runs into one JSON file and the tables of the baseline page."""
import argparse
import json
import subprocess
import sys
from collections import Counter
from pathlib import Path
from types import SimpleNamespace

BENCH = Path(__file__).resolve().parent
WPT_ROOT = BENCH / "checkout" / "servo" / "tests" / "wpt"
sys.path[:0] = [str(WPT_ROOT / "tests" / "tools" / "wptrunner"), str(WPT_ROOT / "tests" / "tools")]
import localpaths  # noqa: E402,F401
from wptrunner import manifestexpected, manifestinclude  # noqa: E402


def areas():
    lines = (BENCH / "mobile-tests.txt").read_text().splitlines()
    return [line.strip() for line in lines if line.strip() and not line.startswith("#")]


def area_of(test):
    return next(a for a in areas() if test.startswith(f"/{a}/"))


def expected_subtests(test):
    """Returns the subtests that Servo expects not to pass, or None if the test is disabled there."""
    path = test.split("?")[0].lstrip("/")
    for made, source in ((".any.html", ".any.js"), (".any.worker.html", ".any.js"), (".window.html", ".window.js")):
        if path.endswith(made):
            path = path.removesuffix(made) + source
    manifest = manifestexpected.get_manifest(str(WPT_ROOT / "meta"), path, {})
    node = manifest and manifest.get_test(test.lstrip("/").split("/")[-1])
    if not node:
        return {}
    if node.disabled:
        return None
    return {name: node.get_subtest(name).expected for name in node.subtests
            if node.get_subtest(name).expected != "PASS"}


def passed(outcome):
    return outcome["status"] == "OK" and outcome["subtests"] and all(s[1] == "PASS" for s in outcome["subtests"])


def row(outcomes):
    driven = [o for o in outcomes if o["status"] != "NOT_DRIVEN"]
    subtests = [s for o in driven for s in o["subtests"]]
    return {
        "tests_run": len(driven),
        "tests_passed": sum(bool(passed(o)) for o in driven),
        "subtests_run": len(subtests),
        "subtests_passed": sum(s[1] == "PASS" for s in subtests),
        "no_result": dict(Counter(o["status"] for o in driven if o["status"] in ("CRASH", "TIMEOUT", "ERROR"))),
        "not_driven": len(outcomes) - len(driven),
    }


def compare(outcomes):
    """Counts the subtests whose result on the phone differs from the one that Servo expects."""
    servo_runs = manifestinclude.get_manifest(str(WPT_ROOT / "include.ini"))
    counts, worse = Counter(), []
    for o in outcomes:
        if o["status"] == "NOT_DRIVEN":
            continue
        # Without this check, a directory that Servo skips looks as if every test in it should pass.
        if not servo_runs.include(SimpleNamespace(url=o["test"], item_type="testharness")):
            continue
        expected = expected_subtests(o["test"])
        if expected is None:
            continue
        for name, status, message in o["subtests"]:
            should_pass = expected.get(name, "PASS") == "PASS"
            counts[("pass" if should_pass else "fail") + "_expected_" + ("passed" if status == "PASS" else "failed")] += 1
            if should_pass and status != "PASS":
                worse.append({"test": o["test"], "subtest": name, "status": status, "message": message[:200]})
    return dict(counts), worse


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--wpt", type=Path, required=True)
    parser.add_argument("--frames", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()

    wpt = json.loads(args.wpt.read_text())
    outcomes = wpt["outcomes"]
    total = row(outcomes)
    by_area = {a: row([o for o in outcomes if area_of(o["test"]) == a]) for a in areas()}
    counts, worse = compare(outcomes)
    frames = json.loads(args.frames.read_text())
    for run in frames["runs"]:
        run.pop("gaps_ms", None)
    unsafe = json.loads(subprocess.run(
        [sys.executable, str(BENCH / "count_unsafe.py")], capture_output=True, text=True, check=True).stdout)

    baseline = {
        "web_platform_tests": {
            **{k: wpt[k] for k in (
                "started", "minutes", "repository", "apk_sha256", "phone", "tests_left_out", "retried")},
            "total": total,
            "areas": by_area,
            "compared_with_servo": counts,
            "expected_to_pass_but_failed": worse,
            "tests": {
                o["test"]: {
                    "status": o["status"],
                    **({"reason": o["message"]} if o["status"] == "NOT_DRIVEN" else {}),
                    "passed": sum(s[1] == "PASS" for s in o["subtests"]),
                    "total": len(o["subtests"]),
                } for o in outcomes
            },
        },
        "unsafe_code": unsafe,
        "frame_times": frames,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(baseline, indent=1) + "\n")

    print("| Area | Tests passed | Subtests passed | Not driven |\n| --- | ---: | ---: | ---: |")
    for name, r in [*by_area.items(), ("**Total**", total)]:
        share = f" ({100 * r['subtests_passed'] / r['subtests_run']:.1f} %)" if r["subtests_run"] else ""
        print(f"| {name} | {r['tests_passed']} / {r['tests_run']} | "
              f"{r['subtests_passed']} / {r['subtests_run']}{share} | {r['not_driven']} |")
    print(f"\ncompared with Servo: {counts}")


if __name__ == "__main__":
    main()
