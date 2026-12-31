#!/usr/bin/env bash
# 試用版にはランタイムのみを組み込み、モデルはモデル管理画面から取得する。
set -euo pipefail
src=$(cd "${1:?TinyASR ソースを指定してください}" && pwd)
cd "$(dirname "$0")/../.."
out=$PWD/build/asr-eval
mkdir -p "$out/trial/libs/arm64-v8a" "$out/trial/assets/licenses"
cargo build --manifest-path "$src/Cargo.toml" --target-dir "$out/target" \
    --release --features c-api --target aarch64-linux-android
"$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/aarch64-linux-android29-clang \
    -DTINY_TRIAL -shared -fPIC -Wl,-z,max-page-size=16384 -Wl,--no-undefined \
    -I"$src/include" scripts/asr-eval/tiny.c "$out/target/aarch64-linux-android/release/libtinyasr.a" \
    -llog -lm -ldl -o "$out/trial/libs/arm64-v8a/libtinytrial.so"
cp "$src/LICENSE" "$out/trial/assets/licenses/TinyASR.txt"
./gradlew -PkeyvoiceTrial -PtinyTrialDir="$out/trial" :app:assembleDebug :app:assembleDebugAndroidTest
