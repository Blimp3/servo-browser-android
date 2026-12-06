#!/usr/bin/env bash
set -euo pipefail

VARIANT="${1:?Usage: $0 [unpatched|patched] <so_dir>}"
SO_DIR="${2:?Usage: $0 [unpatched|patched] <so_dir>}"

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK_ROOT="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ANDROID_JAR="${SDK_ROOT}/platforms/android-37.2/android.jar"
STAGE_DIR="${REPO_ROOT}/servo-aar/build-${VARIANT}"
OUT_AAR="${REPO_ROOT}/engine-service/libs/servo-browser-${VARIANT}.aar"

if [[ ! -f "${ANDROID_JAR}" ]]; then
  echo "Missing ${ANDROID_JAR}" >&2
  exit 1
fi
if [[ ! -f "${SO_DIR}/libservo_browser.so" || ! -f "${SO_DIR}/libc++_shared.so" ]]; then
  echo "Missing native .so binaries in ${SO_DIR}" >&2
  exit 1
fi

rm -rf "${STAGE_DIR}"
mkdir -p "${STAGE_DIR}/classes" \
         "${STAGE_DIR}/aar/jni/arm64-v8a" \
         "${STAGE_DIR}/aar/META-INF/com/android/build/gradle" \
         "${REPO_ROOT}/engine-service/libs"

javac --release 17 \
  -cp "${ANDROID_JAR}" \
  -d "${STAGE_DIR}/classes" \
  "${REPO_ROOT}/servo-aar/src/org/servobrowser/engine/NativeServoEngine.java"

jar cf "${STAGE_DIR}/aar/classes.jar" -C "${STAGE_DIR}/classes" .

cat > "${STAGE_DIR}/aar/AndroidManifest.xml" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="org.servobrowser.engine.aar.${VARIANT}">
    <uses-sdk android:minSdkVersion="29" />
</manifest>
EOF

cat > "${STAGE_DIR}/aar/META-INF/com/android/build/gradle/aar-metadata.properties" <<EOF
aarFormatVersion=1.0
aarMetadataVersion=1.0
minCompileSdk=37
minCompileSdkExtension=0
minAndroidGradlePluginVersion=1.0.0
EOF

: > "${STAGE_DIR}/aar/R.txt"

cp -f "${SO_DIR}/libservo_browser.so" "${STAGE_DIR}/aar/jni/arm64-v8a/libservo_browser.so"
cp -f "${SO_DIR}/libc++_shared.so" "${STAGE_DIR}/aar/jni/arm64-v8a/libc++_shared.so"

rm -f "${OUT_AAR}"
(cd "${STAGE_DIR}/aar" && zip -q -r "${OUT_AAR}" .)
ls -lh "${OUT_AAR}"
unzip -l "${OUT_AAR}"
