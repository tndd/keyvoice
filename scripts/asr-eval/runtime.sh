#!/usr/bin/env bash
# APK にはランタイムのみを組み込み、モデルはモデル管理画面から取得する。
set -euo pipefail
src=$(cd "${1:?TinyASR ソースを指定してください}" && pwd)
cd "$(dirname "$0")/../.."
out=$PWD/build/asr-eval
dst=core-ai/src/main
mkdir -p "$dst/jniLibs/arm64-v8a" "$dst/assets/licenses"
cargo build --manifest-path "$src/Cargo.toml" --target-dir "$out/target" \
    --release --features c-api --target aarch64-linux-android
"$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/aarch64-linux-android29-clang \
    -DTINY_RUNTIME -shared -fPIC -Wl,-z,max-page-size=16384 -Wl,--no-undefined \
    -I"$src/include" scripts/asr-eval/tiny.c "$out/target/aarch64-linux-android/release/libtinyasr.a" \
    -llog -lm -ldl -o "$dst/jniLibs/arm64-v8a/libtinyasr.so" -Wl,--strip-all
cp "$src/LICENSE" "$dst/assets/licenses/TinyASR.txt"
