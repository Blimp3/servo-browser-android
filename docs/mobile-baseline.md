# Mobile baseline

Results of Servo Browser on a phone, measured on 22 December 2026. The model neon wrote the browser code.

| Measure | Result |
| --- | --- |
| Web Platform Tests, subtests passed | 4,414 of 7,475 (59.1 %) |
| Web Platform Tests, tests with every subtest passed | 267 of 967 (27.6 %) |
| Subtests with the result that Servo expects | 5,392 of 5,788 (93.2 %) |
| Tests that ended with an engine crash | 0 |
| Unsafe sites in the engine crate | 9, none with a `SAFETY` comment |
| Functions exported to Java | 27 |
| Page scrolling, 60 Hz and 120 Hz | 59.7 and 99.7 frames per second |
| Touch scrolling, 60 Hz and 120 Hz | 59.0 and 55.1 frames per second |

The complete data, with the result of each test, is in [`bench/baseline/galaxy-a53.json`](../bench/baseline/galaxy-a53.json). The steps to repeat the measurement are in [Measure Servo Browser on a phone](../bench/README.md).

## Measured build and phone

| Item | Value |
| --- | --- |
| Browser | Commit `7d45aa1`, variant `patchedDev`, engine Servo `v0.8.0` |
| Phone | Samsung Galaxy A53 5G (SM-A536B), Exynos 1280 |
| System | Android 17, security patch of 5 December 2026 |
| Display | 1080 × 2400, 60 Hz and 120 Hz, density 404 |

The measured app has one addition to that commit: a hook in the `dev` build that maps the test host names to the phone and keeps the screen on. The engine library is the same file as in the release build. The Kotlin code is a debug build.

## Web Platform Tests

The tests come from the copy in the Servo repository at tag `v0.8.0`. The selection has 21 directories that cover what a phone browser does differently from a desktop browser. A test counts as passed when each of its subtests passes.

| Area | Tests passed | Subtests passed | Not driven |
| --- | ---: | ---: | ---: |
| `touch-events` | 3 / 9 | 125 / 163 (76.7 %) | 5 |
| `pointerevents` | 34 / 91 | 550 / 1121 (49.1 %) | 147 |
| `visual-viewport` | 0 / 19 | 0 / 28 (0.0 %) | 0 |
| `viewport` | 0 / 1 | 0 / 1 (0.0 %) | 0 |
| `css/css-viewport` | 15 / 27 | 368 / 445 (82.7 %) | 1 |
| `css/css-device-adapt` | 1 / 7 | 1 / 7 (14.3 %) | 0 |
| `css/css-env` | 9 / 11 | 48 / 53 (90.6 %) | 0 |
| `css/mediaqueries` | 7 / 31 | 1464 / 1699 (86.2 %) | 0 |
| `css/cssom-view` | 114 / 232 | 1401 / 2233 (62.7 %) | 2 |
| `screen-orientation` | 0 / 14 | 5 / 60 (8.3 %) | 1 |
| `virtual-keyboard` | 0 / 1 | 2 / 6 (33.3 %) | 0 |
| `css/css-scroll-snap` | 19 / 175 | 159 / 818 (19.4 %) | 13 |
| `css/css-scroll-anchoring` | 17 / 75 | 18 / 94 (19.1 %) | 2 |
| `css/css-overscroll-behavior` | 1 / 8 | 15 / 95 (15.8 %) | 4 |
| `dom/events/scrolling` | 17 / 51 | 34 / 78 (43.6 %) | 10 |
| `intersection-observer` | 0 / 153 | 5 / 254 (2.0 %) | 0 |
| `resize-observer` | 21 / 35 | 95 / 118 (80.5 %) | 0 |
| `page-visibility` | 3 / 9 | 27 / 34 (79.4 %) | 2 |
| `device-memory` | none over HTTP | none over HTTP | 0 |
| `vibration` | 0 / 4 | 13 / 25 (52.0 %) | 0 |
| `compat` | 6 / 14 | 84 / 143 (58.7 %) | 0 |
| **Total** | 267 / 967 | 4414 / 7475 (59.1 %) | 187 |

Of the 967 tests, 63 ended with a timeout and 59 with an error outside a subtest. One of the timeouts, `resize-observer/svg-with-css-box-002.svg`, gave no result in two tries.

### Tests without a result

- **Not driven: 187 tests.** The harness sends real touches of one finger through Android. A test that needs a mouse (109), a pen (28), a wheel (25), a keyboard (15), a second finger (7) or a minimized window (3) does not run and does not count as failed.
- **Left out: 337 tests.** These are 238 reference image tests, 36 tests that need HTTPS, 34 manual tests, 26 crash tests and 3 visual tests.

### Comparison with Servo

Servo keeps the expected result of each test that it runs. That gives a reference for 5,788 of the 7,475 subtests. Servo does not run the areas for scroll snap, scroll anchoring, overscroll behavior, `css-viewport`, `compat`, `screen-orientation`, `vibration`, `viewport` and `virtual-keyboard`.

| Servo expects | Passed on the phone | Failed on the phone |
| --- | ---: | ---: |
| Pass | 3,747 | 393 |
| Fail | 3 | 1,645 |

The 393 failures that Servo does not expect have these causes:

| Cause | Subtests |
| --- | ---: |
| `IntersectionObserver` is missing | 188 |
| `VisualViewport` is missing | 70 |
| The screen size is 0 × 0 for a page | 46 |
| Other | 89 |

Servo runs its tests with `--enable-experimental-web-platform-features` and with `dom_visual_viewport_enabled`. The browser keeps the defaults of the engine, and both features are off there. The screen size is a defect of the browser: it does not implement `WebViewDelegate::screen_geometry`, so `screen.width` is 0 and the `device-width` media queries fail.

## Unsafe code

The count covers the crate `rust/servo-browser-engine` (2,055 lines). It does not cover Servo and the other dependencies.

| Kind | Count |
| --- | ---: |
| `unsafe` blocks | 7 |
| `unsafe` functions | 2 |
| `unsafe` implementations | 0 |
| Functions exported to Java through JNI | 27 |
| Other exported functions (`android_main`) | 1 |
| Imported C functions | 2 |
| `unsafe` lines that the patch adds to Servo | 0 |

## Frame times

A frame time is the time between two frames that the display shows, taken from the record of SurfaceFlinger, the Android compositor. The page is a list of 1,500 articles with text, borders and vector images. In the touch runs, a virtual touchscreen moves one finger with 120 events per second. In the page runs, a script scrolls the page on each animation frame.

Each value is the median of three rounds with 15 samples of one second. A frame is late when it comes more than 1.5 display periods after the frame before it.

| Scrolling | Display | Frames per second | Median | 90th percentile | 99th percentile | Late frames |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Page | 60 Hz | 59.7 | 16.7 ms | 16.8 ms | 16.8 ms | 0.3 % |
| Page | 120 Hz | 99.7 | 8.4 ms | 16.7 ms | 16.8 ms | 19.7 % |
| Touch | 60 Hz | 59.0 | 16.7 ms | 16.7 ms | 25.1 ms | 2.8 % |
| Touch | 120 Hz | 55.1 | 16.7 ms | 25.1 ms | 91.8 ms | 57.8 % |

At 60 Hz the display is the limit. At 120 Hz the engine is the limit. In a separate run at 120 Hz, two engine threads used 70 % to 92 % of a processor core each during touch scrolling. The busiest thread used 52 % during page scrolling.

The rounds differ by at most 3.6 frames per second. The battery was at 35.7 °C to 36.4 °C, and Android reported no thermal limit. A fourth round stopped because the phone lowered the display from 120 Hz to 60 Hz by itself, so it is not in the results.

## Limits of these results

- The results are from one phone and one run of the tests.
- The areas are a selection. The pass rate is not comparable with a pass rate for all Web Platform Tests.
- The frame times are from one page. They do not describe pages with more scripts or images.
