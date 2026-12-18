#!/usr/bin/env bash
# Builds the core for every Android ABI and copies the .so into jniLibs.
#
#   ANDROID_NDK_HOME=/path/to/ndk ./core/build-android.sh
#
# Run from the repository root. The output goes to
# Android/app/src/main/jniLibs/<abi>/libbatteryguardian_core.so, which is where
# Gradle looks for native libraries.
set -euo pipefail

: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK directory}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
OUT="$ROOT/Android/app/src/main/jniLibs"

build() {
  local target="$1" abi="$2" clang="$3" linker_var="$4"
  echo "== $target -> $abi"
  (
    cd "$ROOT/core"
    export CC="$TOOLCHAIN/$clang"
    export AR="$TOOLCHAIN/llvm-ar"
    export "$linker_var=$TOOLCHAIN/$clang"
    cargo build --release --features jni --target "$target"
  )
  mkdir -p "$OUT/$abi"
  cp "$ROOT/core/target/$target/release/libbatteryguardian_core.so" "$OUT/$abi/"
}

build aarch64-linux-android      arm64-v8a   aarch64-linux-android24-clang   CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER
build armv7-linux-androideabi    armeabi-v7a armv7a-linux-androideabi24-clang CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER
build x86_64-linux-android       x86_64      x86_64-linux-android24-clang    CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER

echo "done: $(ls -1 "$OUT")"
