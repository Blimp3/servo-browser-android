#!/usr/bin/env bash
set -euo pipefail

VARIANT="${1:-unpatched}"
if [[ "${VARIANT}" != "unpatched" && "${VARIANT}" != "patched" ]]; then
  echo "Usage: $0 [unpatched|patched]" >&2
  exit 1
fi

BUILD_ROOT="${HOME}/servo-browser-build"
TARGET_DIR="${BUILD_ROOT}/target-shared"
OUT_DIR="${BUILD_ROOT}/out/${VARIANT}"
mkdir -p "${TARGET_DIR}" "${OUT_DIR}" "${BUILD_ROOT}/cache/cargo" "${BUILD_ROOT}/cache/ccache" "${BUILD_ROOT}/tmp"

DOCKER_ARGS=(
  run --rm
  --memory=24g
  --cpus=7
  -v "${BUILD_ROOT}:/workspace"
  -v "${BUILD_ROOT}/cache/cargo:/opt/cargo/registry"
  -v "${BUILD_ROOT}/cache/ccache:/workspace/ccache"
  -v "${BUILD_ROOT}/tmp:/tmp"
  -e "TMPDIR=/workspace/tmp"
  -e "CCACHE_DIR=/workspace/ccache"
  -e "CARGO_TARGET_DIR=/workspace/target-shared"
  -e "CARGO_BUILD_JOBS=6"
  -e "CARGO_INCREMENTAL=0"
  -e "RUST_BACKTRACE=1"
  -e "RUSTC_BOOTSTRAP=crown,script,script_webcrypto,script_webgpu,script_bindings,style_tests,mozjs,mozjs_sys"
  -e "SERVO_STYLE_THREAD_STACK_SIZE_KB=8192"
  -e "AARCH64_LINUX_ANDROID_JEMALLOC_SYS_WITH_LG_PAGE=16"
  -e "JEMALLOC_SYS_WITH_LG_PAGE=16"
  -e "ANDROID_API_LEVEL=29"
  -e "RUST_FONTCONFIG_DLOPEN=on"
)

if [[ "${VARIANT}" == "unpatched" ]]; then
  MANIFEST_DIR="/workspace/crate-unpatched"
  EXTRA_CARGO_FLAGS=""
else
  MANIFEST_DIR="/workspace/crate-patched"
  EXTRA_CARGO_FLAGS="--features patched-servo"
fi

sudo docker "${DOCKER_ARGS[@]}" servo-browser-builder:r29 bash -euo pipefail -c '
  LLVM_TOOLCHAIN="/opt/android-ndk-r29/toolchains/llvm/prebuilt/linux-x86_64"
  LLVM_BIN="${LLVM_TOOLCHAIN}/bin"
  export PATH="${LLVM_BIN}:${PATH}"
  export HOST_CC="/usr/bin/clang"
  export HOST_CXX="/usr/bin/clang++"
  export HOST_CFLAGS=""
  export HOST_CXXFLAGS=""
  export TARGET_CC="${LLVM_BIN}/clang"
  export TARGET_CPP="${LLVM_BIN}/clang -E"
  export TARGET_CXX="${LLVM_BIN}/clang++"
  export TARGET_AR="${LLVM_BIN}/llvm-ar"
  export TARGET_RANLIB="${LLVM_BIN}/llvm-ranlib"
  export TARGET_OBJCOPY="${LLVM_BIN}/llvm-objcopy"
  export TARGET_STRIP="${LLVM_BIN}/llvm-strip"
  export TARGET_YASM="/usr/bin/yasm"
  export AR="${LLVM_BIN}/llvm-ar"
  export RANLIB="${LLVM_BIN}/llvm-ranlib"
  export LIBCLANG_PATH="${LLVM_TOOLCHAIN}/lib"
  export CLANG_PATH="${LLVM_BIN}/clang"
  export BINDGEN_EXTRA_CLANG_ARGS="--target=aarch64-linux-android29 --sysroot=${LLVM_TOOLCHAIN}/sysroot"
  export TARGET_CFLAGS="--target=aarch64-linux-android29"
  export TARGET_CXXFLAGS="--target=aarch64-linux-android29"
  export TARGET_PKG_CONFIG_SYSROOT_DIR="${LLVM_TOOLCHAIN}/sysroot"
  mkdir -p /workspace/ndk-compat
  echo "INPUT(-lunwind)" > /workspace/ndk-compat/libgcc.a
  BUILTINS_LIB="$("${LLVM_BIN}/aarch64-linux-android29-clang" --print-libgcc-file-name)"
  cat > /workspace/ndk-compat/android29-clang-wrapper <<WRAP
#!/usr/bin/env bash
exec "${LLVM_BIN}/aarch64-linux-android29-clang" -L/workspace/ndk-compat "\$@" "${BUILTINS_LIB}"
WRAP
  chmod +x /workspace/ndk-compat/android29-clang-wrapper
  export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="/workspace/ndk-compat/android29-clang-wrapper"
  export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
  export RUST_TARGET="aarch64-linux-android"

  cd "'"${MANIFEST_DIR}"'"
  cargo build --release --target aarch64-linux-android '"${EXTRA_CARGO_FLAGS}"'

  SO_SRC="${CARGO_TARGET_DIR}/aarch64-linux-android/release/libservo_browser.so"
  CPPSHARED_SRC="${LLVM_TOOLCHAIN}/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"
  cp -f "${SO_SRC}" "/workspace/out/'"${VARIANT}"'/libservo_browser.so"
  cp -f "${CPPSHARED_SRC}" "/workspace/out/'"${VARIANT}"'/libc++_shared.so"
  "${LLVM_BIN}/llvm-strip" --strip-unneeded "/workspace/out/'"${VARIANT}"'/libc++_shared.so" || true
  ls -lh "/workspace/out/'"${VARIANT}"'/"
  "${LLVM_BIN}/llvm-readelf" -l "/workspace/out/'"${VARIANT}"'/libservo_browser.so" | grep LOAD
'
