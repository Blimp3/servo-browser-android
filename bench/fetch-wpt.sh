#!/usr/bin/env bash
set -euo pipefail

# Servo vendors the Web Platform Tests together with the result it expects for each one,
# so the tag pins both the tests and the reference.
SERVO_TAG="v0.8.0"
BENCH_DIR="$(cd "$(dirname "$0")" && pwd)"
CHECKOUT="${BENCH_DIR}/checkout/servo"

if [[ ! -d "${CHECKOUT}/.git" ]]; then
  git -c advice.detachedHead=false clone --quiet --depth 1 --branch "${SERVO_TAG}" --filter=blob:none --sparse \
    https://github.com/servo/servo.git "${CHECKOUT}"
fi

SUPPORT=(tools docs resources common fonts images media interfaces css/support css/reference dom/events)
{
  echo '/resources/wpt-prefs.json'
  echo '/tests/wpt/*'
  echo '!/tests/wpt/*/'
  echo '/tests/wpt/tests/*'
  echo '!/tests/wpt/tests/*/'
  for dir in "${SUPPORT[@]}"; do echo "/tests/wpt/tests/${dir}/"; done
  grep -vE '^\s*(#|$)' "${BENCH_DIR}/mobile-tests.txt" | while read -r dir; do
    echo "/tests/wpt/tests/${dir}/"
    echo "/tests/wpt/meta/${dir}/"
  done
} | git -C "${CHECKOUT}" sparse-checkout set --no-cone --stdin
git -C "${CHECKOUT}" checkout --quiet "${SERVO_TAG}"

if [[ ! -x "${BENCH_DIR}/.venv/bin/python" ]]; then
  "${PYTHON:-python3}" -m venv "${BENCH_DIR}/.venv"
fi
"${BENCH_DIR}/.venv/bin/pip" install --quiet \
  -r "${CHECKOUT}/tests/wpt/tests/tools/serve/requirements.txt" \
  -r "${CHECKOUT}/tests/wpt/tests/tools/wptrunner/requirements.txt"
git -C "${CHECKOUT}" log -1 --format='servo %H %cs'
