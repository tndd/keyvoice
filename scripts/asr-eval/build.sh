#!/usr/bin/env bash
# TinyASR のソースは外部に置き、試用版の計装 APK だけに JNI を組み込む。
set -euo pipefail
source_dir=${1:?TinyASR のソースディレクトリを指定してください}
ndk=${ANDROID_NDK_HOME:?Android NDK のパスを指定してください}
root=$(cd "$(dirname "$0")/../.." && pwd)
source_dir=$(cd "$source_dir" && pwd)
out=$root/build/asr-eval
mkdir -p "$out/libs/arm64-v8a"
cargo build --manifest-path "$source_dir/Cargo.toml" --target-dir "$out/target" \
    --release --features c-api --target aarch64-linux-android
"$ndk"/toolchains/llvm/prebuilt/*/bin/aarch64-linux-android29-clang \
    -shared -fPIC -Wl,-z,max-page-size=16384 -Wl,--no-undefined \
    -I"$source_dir/include" "$root/scripts/asr-eval/tiny.c" \
    "$out/target/aarch64-linux-android/release/libtinyasr.a" \
    -llog -lm -ldl -o "$out/libs/arm64-v8a/libtinyprobe.so"
cd "$root"
./gradlew -PkeyvoiceTrial -PasrProbeLibs="$out/libs" :app:assembleDebug :app:assembleDebugAndroidTest
