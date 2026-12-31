#!/usr/bin/env bash
# 端末ごとに処理を直列化し、認識器間でメモリを持ち越さない。
set -euo pipefail
package=com.keyvoice.ime.trial
runner=$package.test/androidx.test.runner.AndroidJUnitRunner
if [[ $# == 0 ]]; then
    set -- batch tiny live PARAKEET NEMOTRON MOONSHINE_BASE_JA
fi
for model in "$@"; do
    case $model in
        batch|tiny|live|PARAKEET|NEMOTRON|MOONSHINE_BASE_JA) ;;
        *) echo "未知のモデル $model" >&2; exit 2 ;;
    esac
    echo "$model"
    adb shell am instrument -w -e class com.keyvoice.ime.AsrComparisonTest \
        -e model "$model" "$runner" | tee "$model.log"
    grep -Eq '^OK \(1 tests?\)' "$model.log"
    adb exec-out run-as "$package" cat "files/$model.jsonl" > "$model.jsonl"
done
