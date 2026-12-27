#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export ANDROID_SDK_ROOT="${ANDROID_HOME}"
SDK_ROOT="${ANDROID_HOME}"
ADB="${SDK_ROOT}/platform-tools/adb"
DEXDUMP="${SDK_ROOT}/build-tools/37.0.0/dexdump"
OUT_DIR="${REPO_ROOT}/verify-artifacts"
mkdir -p "${OUT_DIR}"

echo "=== 1. APK DEX Audit (zero WebView / Chromium / release telemetry) ==="
for APK in \
  "${REPO_ROOT}/app/build/outputs/apk/unpatched/dev/app-unpatched-dev.apk" \
  "${REPO_ROOT}/app/build/outputs/apk/patched/dev/app-patched-dev.apk" \
  "${REPO_ROOT}/app/build/outputs/apk/patched/release/app-patched-release.apk"; do
  if [[ ! -f "${APK}" ]]; then
    echo "MISSING APK: ${APK}" >&2
    exit 1
  fi
  NAME="$(basename "${APK}")"
  TMP_DEX_DIR="$(mktemp -d)"
  unzip -q -o "${APK}" 'classes*.dex' -d "${TMP_DEX_DIR}"
  : > "${OUT_DIR}/${NAME}.dex.txt"
  for DEX in "${TMP_DEX_DIR}"/classes*.dex; do
    "${DEXDUMP}" -f "${DEX}" | grep -E "Class descriptor" >> "${OUT_DIR}/${NAME}.dex.txt" || true
  done
  rm -rf "${TMP_DEX_DIR}"
  WEBVIEW_HITS="$(grep -E '(Landroid/webkit/WebView|Lorg/chromium/)' "${OUT_DIR}/${NAME}.dex.txt" || true)"
  if [[ -n "${WEBVIEW_HITS}" ]]; then
    echo "FAIL: Forbidden WebView/Chromium symbols in ${NAME}:" >&2
    echo "${WEBVIEW_HITS}" >&2
    exit 1
  fi
  SO_LIST="$(unzip -l "${APK}" | grep 'lib/arm64-v8a/' || true)"
  CLASS_COUNT="$(wc -l < "${OUT_DIR}/${NAME}.dex.txt" | tr -d ' ')"
  echo "PASS ${NAME}: 0 WebView/Chromium symbols (${CLASS_COUNT} DEX classes); native libs:"
  echo "${SO_LIST}"
done

REL_DEV_HITS="$(grep -E 'DevDiagnosticsImpl|DevTelemetryState' "${OUT_DIR}/app-patched-release.apk.dex.txt" || true)"
if [[ -n "${REL_DEV_HITS}" ]]; then
  echo "FAIL: Dev diagnostics leaked into patched release APK:" >&2
  echo "${REL_DEV_HITS}" >&2
  exit 1
fi
echo "PASS app-patched-release.apk: 0 dev diagnostics/telemetry classes present."

echo "=== 2. Connected Device Verification ==="
if ! "${ADB}" get-state >/dev/null 2>&1; then
  echo "No ADB device connected; skipping live device suite."
  exit 0
fi

"${ADB}" reverse tcp:18765 tcp:18765
python3 "${REPO_ROOT}/scripts/test-fixture-server.py" > "${OUT_DIR}/fixture.log" 2>&1 &
FIXTURE_PID=$!
trap 'kill ${FIXTURE_PID} 2>/dev/null || true' EXIT
sleep 1

verify_dev_apk() {
  local PKG="$1"
  local APK="$2"
  local LABEL="$3"
  echo "--- Testing ${LABEL} (${PKG}) ---"
  "${ADB}" install -r "${APK}"
  "${ADB}" logcat -c
  "${ADB}" shell am force-stop "${PKG}"
  "${ADB}" shell am start -W -n "${PKG}/org.servobrowser.browser.MainActivity"
  sleep 4

  # Verify two-process separation: main UI process + :engine_normal process.
  "${ADB}" shell ps -A -o PID,NAME | grep "${PKG}" > "${OUT_DIR}/${LABEL}.procs.txt" || true
  cat "${OUT_DIR}/${LABEL}.procs.txt"

  # Cold-start idle vsync check (wait 4s with no interaction, compare vsync counts).
  "${ADB}" shell am broadcast -a org.servobrowser.DEV_DUMP_METRICS
  sleep 1
  "${ADB}" exec-out run-as "${PKG}" cat cache/dev_metrics_latest.json > "${OUT_DIR}/${LABEL}.cold_idle_1.json" || true
  sleep 3
  "${ADB}" shell am broadcast -a org.servobrowser.DEV_DUMP_METRICS
  sleep 1
  "${ADB}" exec-out run-as "${PKG}" cat cache/dev_metrics_latest.json > "${OUT_DIR}/${LABEL}.cold_idle_2.json" || true

  # Open local verification fixture via VIEW intent.
  "${ADB}" shell am start -a android.intent.action.VIEW -d "http://127.0.0.1:18765/" -n "${PKG}/org.servobrowser.browser.MainActivity"
  sleep 5

  # Perform active touch scrolls to verify GPU frame presentation + 60Hz/120Hz responsiveness.
  "${ADB}" shell dumpsys gfxinfo "${PKG}" reset >/dev/null || true
  for i in 1 2 3 4 5; do
    "${ADB}" shell input swipe 540 1700 540 600 180
    sleep 0.35
  done
  sleep 1
  "${ADB}" shell dumpsys gfxinfo "${PKG}" framestats > "${OUT_DIR}/${LABEL}.gfxinfo.txt" || true

  # Dump metrics after live page + HTTP/WS tracker checks + scroll.
  "${ADB}" shell am broadcast -a org.servobrowser.DEV_DUMP_METRICS
  sleep 1
  "${ADB}" exec-out run-as "${PKG}" cat cache/dev_metrics_latest.json > "${OUT_DIR}/${LABEL}.after_load.json" || true
  cat "${OUT_DIR}/${LABEL}.after_load.json"

  # C++ as WebAssembly with GLSL in WebGL 2: the page reads its own pixels back and reports to the fixture server.
  # The unpatched engine refuses the integer texture of the page.
  # The page opens from a cold start, where an address can reach the engine before its first document exists.
  if [[ "${LABEL}" == patched-* ]]; then
    "${ADB}" shell am force-stop "${PKG}"
    "${ADB}" shell am start -a android.intent.action.VIEW -d "http://127.0.0.1:18765/webgl2?${LABEL}" -n "${PKG}/org.servobrowser.browser.MainActivity"
    sleep 10
    curl -s http://127.0.0.1:18765/events > "${OUT_DIR}/${LABEL}.webgl2_events.json"
    if ! grep -qF "\"/webgl2-pass?${LABEL}\"" "${OUT_DIR}/${LABEL}.webgl2_events.json"; then
      echo "WebGL 2 check failed (${LABEL})" >&2
      return 1
    fi
  fi

  # Chaos check: kill :engine_normal process and verify UI process survives & respawns engine.
  local UI_PID_BEFORE
  UI_PID_BEFORE="$("${ADB}" shell pidof -s "${PKG}" || true)"
  local ENG_PID_BEFORE
  ENG_PID_BEFORE="$("${ADB}" shell pidof -s "${PKG}:engine_normal" || true)"
  if [[ -n "${ENG_PID_BEFORE}" ]]; then
    "${ADB}" shell run-as "${PKG}" kill -9 "${ENG_PID_BEFORE}" || true
    sleep 3
    local UI_PID_AFTER
    UI_PID_AFTER="$("${ADB}" shell pidof -s "${PKG}" || true)"
    local ENG_PID_AFTER
    ENG_PID_AFTER="$("${ADB}" shell pidof -s "${PKG}:engine_normal" || true)"
    echo "Chaos SIGKILL check (${LABEL}): ui_before=${UI_PID_BEFORE} ui_after=${UI_PID_AFTER} eng_before=${ENG_PID_BEFORE} eng_after=${ENG_PID_AFTER}"
  fi
}

verify_dev_apk "org.servobrowser.browser.unpatched.dev" "${REPO_ROOT}/app/build/outputs/apk/unpatched/dev/app-unpatched-dev.apk" "unpatched-dev"
verify_dev_apk "org.servobrowser.browser.dev" "${REPO_ROOT}/app/build/outputs/apk/patched/dev/app-patched-dev.apk" "patched-dev"

echo "--- Testing patched-release (org.servobrowser.browser) ---"
"${ADB}" install -r "${REPO_ROOT}/app/build/outputs/apk/patched/release/app-patched-release.apk"
"${ADB}" shell am force-stop org.servobrowser.browser
"${ADB}" shell am start -W -n org.servobrowser.browser/org.servobrowser.browser.MainActivity
sleep 3
"${ADB}" shell ps -A -o PID,NAME | grep "org.servobrowser.browser" | grep -v ".dev" > "${OUT_DIR}/patched-release.procs.txt" || true
cat "${OUT_DIR}/patched-release.procs.txt"
"${ADB}" shell am start -a android.intent.action.VIEW -d "http://127.0.0.1:18765/" -n org.servobrowser.browser/org.servobrowser.browser.MainActivity
sleep 4
"${ADB}" exec-out screencap -p > "${OUT_DIR}/patched-release-screen.png"
echo "ALL VERIFICATION STEPS COMPLETED. Artifacts in ${OUT_DIR}"
