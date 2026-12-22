"""The connected Android phone, driven through adb."""
import json
import os
import re
import subprocess
import time
from pathlib import Path

ACTIVITY = "org.servobrowser.browser.MainActivity"
REPO = Path(__file__).resolve().parent.parent


def find_adb():
    sdk = os.environ.get("ANDROID_HOME", str(Path.home() / "Library/Android/sdk"))
    adb = Path(sdk) / "platform-tools" / "adb"
    return str(adb) if adb.exists() else "adb"


class Phone:
    def __init__(self, package):
        self.adb = find_adb()
        self.package = package
        self.engine = f"{package}:engine_normal"
        self._input = None

    def run(self, *args, check=True, **kwargs):
        done = subprocess.run([self.adb, *args], capture_output=True, text=True, **kwargs)
        if check and done.returncode != 0:
            raise RuntimeError(f"adb {' '.join(args)}: {done.stderr.strip() or done.stdout.strip()}")
        return done.stdout.strip()

    def shell(self, command, **kwargs):
        return self.run("shell", command, **kwargs)

    def reverse(self, *ports):
        for port in ports:
            self.run("reverse", f"tcp:{port}", f"tcp:{port}")

    def write_private_file(self, path, text):
        self.shell(
            f"run-as {self.package} sh -c 'mkdir -p {os.path.dirname(path)} && cat > {path}'", input=text
        )

    def read_private_file(self, path):
        return self.shell(f"run-as {self.package} cat {path}", check=False)

    def remove_private_file(self, path):
        self.shell(f"run-as {self.package} rm -f {path}")

    def require_unlocked(self):
        if "isKeyguardShowing=true" in self.shell("dumpsys window"):
            raise SystemExit("The phone is locked. Unlock it and start again.")

    def open(self, url):
        """Loads the URL in a new browser process, so no tab or page state carries over."""
        self.stop()
        self.shell(f"am start -W -n {self.package}/{ACTIVITY}")
        # The browser loses a URL that arrives before the engine has created its first tab.
        for _ in range(15):
            if self.metrics().get("native_normal", {}).get("frames_presented_total", 0) > 0:
                break
        else:
            raise RuntimeError("the browser did not show its first frame")
        self.shell(f"am start -n {self.package}/{ACTIVITY} -a android.intent.action.VIEW -d '{url}'")

    def stop(self):
        self.shell(f"am force-stop {self.package}")

    def engine_pid(self):
        return self.shell(f"pidof {self.engine}", check=False)

    def metrics(self):
        path = "cache/dev_metrics_latest.json"
        self.remove_private_file(path)
        self.shell("am broadcast -a org.servobrowser.DEV_DUMP_METRICS")
        for _ in range(10):
            time.sleep(0.3)
            try:
                return json.loads(self.read_private_file(path))
            except json.JSONDecodeError:
                continue
        raise RuntimeError("the browser did not write its metrics")

    @property
    def in_front(self):
        """A shell condition. Touch input goes to the window in front, which can be another app."""
        return f"dumpsys window displays 2>/dev/null | grep -q 'mCurrentFocus=.* {self.package}/'"

    def touch(self, action, x, y):
        """Sends one touch event through the input system. One shell stays open to keep the delay low."""
        guard = f"{self.in_front} && " if action == "DOWN" else ""
        if self._input is None or self._input.poll() is not None:
            self._input = subprocess.Popen(
                [self.adb, "shell"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1
            )
        self._input.stdin.write(f"{guard}input motionevent {action} {x:.0f} {y:.0f}; echo done\n")
        self._input.stdin.flush()
        self._input.stdout.readline()

    def describe(self):
        def prop(name):
            return self.shell(f"getprop {name}")

        return {
            "model": prop("ro.product.model"),
            "soc": prop("ro.soc.model"),
            "android": prop("ro.build.version.release"),
            "security_patch": prop("ro.build.version.security_patch"),
            # A value that the owner has changed follows the factory value.
            "screen": re.findall(r"\d+x\d+", self.shell("wm size"))[-1],
            "density": int(re.findall(r"\d+", self.shell("wm density"))[-1]),
        }


class Touchscreen:
    """A virtual touchscreen with 120 events per second. `input swipe` reaches only about 70."""

    RATE = 120

    def __init__(self, phone):
        self.phone = phone
        self.width, self.height = map(int, phone.describe()["screen"].split("x"))
        self.touches = 0
        self.process = subprocess.Popen(
            [phone.adb, "shell", "uinput -"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True
        )
        self.send(
            "register", name="Servo Browser frame times", vid=1, pid=1, bus="usb",
            configuration=[
                {"type": "UI_SET_EVBIT", "data": ["EV_KEY", "EV_ABS"]},
                {"type": "UI_SET_KEYBIT", "data": ["BTN_TOUCH"]},
                {"type": "UI_SET_ABSBIT", "data": [
                    "ABS_MT_SLOT", "ABS_MT_TRACKING_ID", "ABS_MT_POSITION_X", "ABS_MT_POSITION_Y"]},
                {"type": "UI_SET_PROPBIT", "data": ["INPUT_PROP_DIRECT"]},
            ],
            abs_info=[
                {"code": code, "info": {
                    "value": 0, "minimum": 0, "maximum": maximum, "fuzz": 0, "flat": 0, "resolution": 0}}
                for code, maximum in (
                    ("ABS_MT_SLOT", 9), ("ABS_MT_TRACKING_ID", 65535),
                    ("ABS_MT_POSITION_X", self.width - 1), ("ABS_MT_POSITION_Y", self.height - 1))
            ],
        )
        self.process.stdin.flush()
        # Events are lost until Android has added the device, and uinput does not report that moment.
        time.sleep(3)

    def send(self, command, **fields):
        self.process.stdin.write(json.dumps({"id": 1, "command": command, **fields}) + "\n")

    def swipe_up(self, duration_ms):
        """Moves one finger up over half of the screen and returns when the finger is lifted."""
        if self.phone.shell(f"{self.phone.in_front} && echo yes", check=False) != "yes":
            raise RuntimeError("another app is in front of the browser")
        self.touches += 1
        start, end = self.height * 3 // 4, self.height // 4
        self.send("updateTimeBase")
        self.send("inject", events=[
            "EV_ABS", "ABS_MT_SLOT", 0, "EV_ABS", "ABS_MT_TRACKING_ID", self.touches,
            "EV_ABS", "ABS_MT_POSITION_X", self.width // 2, "EV_ABS", "ABS_MT_POSITION_Y", start,
            "EV_KEY", "BTN_TOUCH", 1, "EV_SYN", "SYN_REPORT", 0])
        steps = duration_ms * self.RATE // 1000
        for i in range(1, steps + 1):
            self.send("delay", duration=i * 1000 // self.RATE - (i - 1) * 1000 // self.RATE)
            self.send("inject", events=[
                "EV_ABS", "ABS_MT_POSITION_Y", start + (end - start) * i // steps, "EV_SYN", "SYN_REPORT", 0])
        self.send("inject", events=[
            "EV_ABS", "ABS_MT_TRACKING_ID", -1, "EV_KEY", "BTN_TOUCH", 0, "EV_SYN", "SYN_REPORT", 0])
        token = f"swipe {self.touches} done"
        self.send("sync", syncToken=token)
        self.process.stdin.flush()
        answer = ""
        while token not in answer:
            char = self.process.stdout.read(1)
            if not char:
                raise RuntimeError("uinput ended")
            answer += char

    def close(self):
        self.process.stdin.close()
        self.process.wait(10)


def git_head():
    def git(*args):
        return subprocess.run(["git", "-C", str(REPO), *args], capture_output=True, text=True).stdout.strip()

    return {"commit": git("rev-parse", "HEAD"), "modified": bool(git("status", "--porcelain", "-uno"))}
