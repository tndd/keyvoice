# 日本語音声認識の比較

試用版の計装 APK で同じ録音を再生速度の制限なしに入力する。通常のビルドに Rust、評価用モデル、評価コードは含まれない。認識結果は端末とローカルの作業ディレクトリに残るため公開用の録音か合成音声を使う。

## 環境

Android API 35 arm64、NDK 28.2.13676358、Rust 1.101.0、Python 3.12 と uv で確認。Android SDK と JDK は通常のアプリのビルドと同じ。既存3モデルは試用版のモデル管理画面から導入しておく。以下はリポジトリ直下で開始する。作業ディレクトリは空のものを使い、専用エミュレーターを指定する。

```bash
export ANDROID_SERIAL=emulator-5554
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
repo=$PWD
tools="$repo/scripts/asr-eval"
work=$(mktemp -d)
cd "$work"
git clone --filter=blob:none --no-checkout https://github.com/dkaraush/tinyasr.git upstream
git -C upstream checkout c2e03f26442ab2e4b9e14c3919a85eede2f86d84 -- Cargo.toml src include LICENSE models/ja.tzf.gz models/silero_vad.onnx.gz
rustup target add aarch64-linux-android
"$tools/build.sh" "$work/upstream"
adb install -r -t "$repo/app/build/outputs/apk/debug/app-debug.apk"
adb install -r -t "$repo/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
mkdir models
gzip -dc upstream/models/ja.tzf.gz > models/ja.tzf
gzip -dc upstream/models/silero_vad.onnx.gz > models/silero_vad.onnx
```

[TinyASR](https://github.com/dkaraush/tinyasr) は Apache-2.0。評価用 APK は手元だけで使用する。

## 評価セット

[FLEURS](https://huggingface.co/datasets/google/fleurs) 日本語 test と [ReazonSpeech 評価セット](https://huggingface.co/datasets/japanese-asr/ja_asr.reazonspeech_test) test の最初のシャードを使用する。各データセットの利用条件を確認すること。録音と書き起こしはリポジトリに追加しない。

```bash
base=https://huggingface.co/datasets/google/fleurs/resolve/70bb2e84b976b7e960aa89f1c648e09c59f894dd/data/ja_jp
curl -fLsS "$base/test.tsv" -o test.tsv
curl -fLsS "$base/audio/test.tar.gz" -o test.tar.gz
tar -xzf test.tar.gz
curl -fLsS https://huggingface.co/datasets/japanese-asr/ja_asr.reazonspeech_test/resolve/dd08bfb9dfc1cef4e4d0609fd78c3755d48b926f/data/test-00000-of-00002.parquet -o reazon.parquet

# 任意の補助評価。macOS の Kyoko と ffmpeg を使う。
mkdir -p bench
i=0
while IFS= read -r text; do
    say -v Kyoko -o test.aiff "$text"
    ffmpeg -nostdin -loglevel error -i test.aiff -ar 16000 -ac 1 -f s16le "bench/t00$i.pcm"
    i=$((i+1))
done < "$tools/commands.txt"

uv run --project "$tools" python "$tools/prepare.py"
COPYFILE_DISABLE=1 tar -cf - bench models | adb shell -T run-as com.keyvoice.ime.trial tar -xf - -C files
"$tools/run.sh"
uv run --project "$tools" python "$tools/score.py" batch.jsonl tiny.jsonl live.jsonl PARAKEET.jsonl NEMOTRON.jsonl MOONSHINE_BASE_JA.jsonl
```

## 判定方法

- f は FLEURS、r は ReazonSpeech。各50件をシード53で抽出し、f は原文IDの重複を除く。fr は100件の合計。n は r の先頭10件に約10 dB SNRの白色雑音を加えたもの、t は合成音声。補助評価と3秒の無音は fr から除外する。
- 16 kHz モノラルの同じ PCM16 を512サンプルずつ渡す。TinyASR は日本語、ビーム幅4、同梱VADを使用。batch は全サンプルを渡してから file_next を呼び、tiny は512サンプルごとに file_next を呼ぶ。live は逐次認識の確定部分。既存モデルは KeyVoice の RecognitionPlan の既定値を使用する。外部VAD、句点追加とLLM整形はオフ。
- CER は Unicode NFKC、小文字化、空白と句読点類の除去後の編集距離合計を参照文字数合計で割る。数字と漢数字や同音異表記は区別する。生編集距離は正規化前の合計で、ユーザーが実際に行った修正の回数とは異なる。区間推定は発話単位のペア・ブートストラップ1万回。
- ms は全音声が揃った状態での認識処理時間。first は最初の途中結果までの計算時間。実際の録音停止後の待ち時間や画面表示の遅延は測っていない。peak はアプリプロセス全体の VmHWM。異なる端末や並行負荷のある環境での速度・メモリの順位付けには使わない。

## キーボードで試す

上記のソースとビルド環境を用意し、リポジトリ直下で `scripts/asr-eval/trial.sh "$work/upstream"` を実行する。ビルドに必要な上流ファイルは Cargo.toml、src、include、LICENSE のみ。試用版 APK に認識ライブラリを追加し、モデルは含めない。通常版のビルドには影響しない。

`app/build/outputs/apk/debug/app-debug.apk` をインストールし、「AIモデル」の「音声認識」から TinyASR JA を取得する。既存の認識モデルを使っている場合は「使用する音声認識モデル」で切り替える。専用の Silero VAD は同じダウンロード操作で取得する。録音が終了してから一括で文字に変換する。
