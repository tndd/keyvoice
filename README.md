# KeyVoice

Android（特に Galaxy Z Fold 7 のような折りたたみ・ハイエンド端末）向けの、**完全オフライン・ローカルAI駆動**の日本語音声＆キーボード入力アプリ（IME）です。

## 主な特徴

- **完全ローカル音声入力（本丸機能）**
  - `sherpa-onnx` + `Moonshine Base JA (quantized)` + `Silero VAD` によるクラウド非依存の高速日本語音声認識
  - Gboard などのクラウド音声入力で起きる通信失敗・待機タイムアウトを根本的に排除
  - オンデマンド読込／メモリキャッシュ設定で、ハイエンド端末（Z Fold 7 など）では初動ゼロ待ちを狙いつつ省メモリ運用にも対応
- **ローカルLLMによるハイブリッド支援（`llama.cpp` JNI）**
  - **音声認識テキストのローカル整形**：フィラー（「えーと」「あのー」等）除去・句読点付与・誤字補正（`Qwen2.5-0.5B-Instruct` GGUF 等＋軽量ルールフォールバック）
  - **ニューラルかな漢字変換**：`zenz-v3.1-xsmall` GGUF を用いた文脈考慮候補を非同期マージ
- **従来変換 ＋ ライブ変換 ＋ 曖昧入力・Typo吸収のハイブリッド変換**
  - macOS 風**ライブ変換（リアルタイム入力）**モード：変換キーなしで打鍵しながら漢字仮名交じり文へ自動変換（読みベース Backspace・Space 候補サイクル・句読点/長文自動確定・`LIVE` チップからのワンタップひらがな戻しに対応）
  - Pure Kotlin による高速 Trie + Viterbi かな漢字変換（即時応答）
  - 12キーフリック隣接誤爆・濁点/半濁点抜け・小書き抜け・ローマ字 Typo（編集距離・転置）を拾って変換候補に表示
  - ユーザー学習辞書（端末内永続化）
- **Galaxy Z Fold 7 対応レスポンシブ UI（Jetpack Compose）**
  - カバー画面（コンパクト幅）：片手向け 12キーフリック／標準 QWERTY ＋ 音声モード
  - メイン画面（ワイド幅 >= 600dp）：分割 QWERTY／ワイド12キー＋右側音声コントロール同時表示

## インストール（GitHub Releases）

`main` ブランチへのマージごとに GitHub Actions が APK を自動ビルドし、[Releases](https://github.com/tndd/keyvoice/releases/latest) へ公開します。
Android 実機（Galaxy Z Fold 7 等）から最新の `keyvoice-*.apk` をダウンロードしてそのままインストールできます。

**v0.1.0 からの移行**：旧リリースはビルドごとに異なる署名鍵で署名されていたため、v0.1.1 への上書き更新はできません。必要な設定・学習辞書・モデルなどを確認してから、旧アプリをアンインストールして v0.1.1 をインストールしてください。アンインストールするとアプリ内データが削除されます。v0.1.1 以降は同じ専用署名鍵と増加するバージョン番号で公開します。

## モジュール構成

- `:core-converter` — Pure Kotlin かな漢字変換・曖昧入力/Typo吸収・ローマ字かな変換・ユーザー学習辞書
- `:core-ai` — `sherpa-onnx` 音声認識・Silero VAD・`llama.cpp` JNI ネイティブ推論・モデルダウンローダー
- `:app` — Android `InputMethodService`（Compose IME UI）およびセットアップ／モデル管理／動作テストアプリ

## ビルド方法

```bash
./gradlew :core-converter:test :app:testDebugUnitTest :app:assembleDebug
```

初回ビルド時、Gradle タスクにより `sherpa-onnx` Android AAR が `core-ai/libs/` に自動取得され、`llama.cpp` が Android NDK / CMake でビルドされます。

## ライセンス

ソースコードは [MIT License](LICENSE) です。同梱・参照するサードパーティ資産のライセンスは [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) を参照してください。
