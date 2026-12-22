# Measure Servo Browser on a phone

These scripts run the mobile Web Platform Tests, measure frame times and count the unsafe code of the engine crate. The results of the first run are in [Mobile baseline](../docs/mobile-baseline.md).

You need a phone with an `arm64-v8a` processor and USB debugging, `adb`, `curl`, and Python 3.12. The frame times need a display that runs at 60 Hz and 120 Hz.

## Prepare the phone and the tests

1. Build the test app with `./gradlew :app:assemblePatchedDev` and install the APK. The harness works only with this build, because the release build cannot map the test host names.
2. Get the tests:

	```bash
	bench/fetch-wpt.sh
	```

	The script clones `servo/servo` at tag `v0.8.0` into `bench/checkout` and makes a Python environment in `bench/.venv`. To select the Python version, set `PYTHON`.
3. Unlock the phone and keep it on the cable. The scripts send touch input, so do not use the phone during a run. If another app comes to the front, the scripts send no touch.

## Run the Web Platform Tests

```bash
bench/.venv/bin/python bench/run_wpt.py
```

The result is in `bench/runs/wpt-<time>/result.json`. To run a part of the tests, add `--only` and a part of the test URL, such as `--only /touch-events/`. The directories are in `mobile-tests.txt`.

## Measure the frame times

```bash
bench/.venv/bin/python bench/frame_times.py
```

The result is in `bench/runs/frames-<time>.json`. The script changes the refresh rate setting of the test app and removes it at the end.

## Count the unsafe code

```bash
python3 bench/count_unsafe.py
```

This script needs no phone.

## Write the baseline file

```bash
bench/.venv/bin/python bench/report.py --wpt bench/runs/wpt-<time>/result.json --frames bench/runs/frames-<time>.json --out bench/baseline/<phone>.json
```

The script also prints the table of results by area.
