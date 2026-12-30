# KeyVoice

Android（特に Galaxy Z Fold 7 のような折りたたみ・ハイエンド端末）向けの、**完全オフライン・ローカルAI駆動**の日本語音声＆キーボード入力アプリ（IME）です。

## 主な特徴

- **完全ローカル音声入力（本丸機能）**
  - Parakeet JA / Nemotron 3.5 / Moonshine Base JA を選択。オフライン認識器では Silero VAD で発話を分割可能。
  - **間（ポーズ）の自動句点「。」**：リアルタイム認識（Nemotron Endpoint Detection）およびオフライン無音分割（Parakeet / Silero VAD）で、設定した長さの間と発話末尾に自動で「。」を付与（オフ／短め／標準／長め）
  - Gboard などのクラウド音声入力で起きる通信失敗・待機タイムアウトを根本的に排除
  - オンデマンド読込／メモリキャッシュ設定で、ハイエンド端末（Z Fold 7 など）では初動ゼロ待ちを狙いつつ省メモリ運用にも対応
- **ローカルLLMによるハイブリッド支援（`llama.cpp` JNI）**
  - **音声テキスト整形**：ルール整形、LFM 2.5 JP、Qwen 2.5 を比較可能。LLM 整形には GBNF 文法制約を適用し、原文を 1 文字も変えず句読点「、」「。」の補完のみを許可します。
  - **ニューラルかな漢字変換**：`zenz-v3.1-xsmall` GGUF を用いた文脈考慮候補を非同期マージ
- **従来変換 ＋ ライブ変換 ＋ 曖昧入力 ＋ 英字スワイプ入力**
  - macOS 風**ライブ変換（リアルタイム入力）**モード：変換キーなしで打鍵しながら漢字仮名交じり文へ自動変換（読みベース Backspace・Space 候補サイクル・句読点/長文自動確定・`LIVE` チップからのワンタップひらがな戻しに対応）
  - **英字スワイプ入力（Glide Typing）**：ABC モードでキー上をなぞって英単語を連続入力し、候補バーから即座に差し替え可能
  - **Gboard 風操作性**：12キーフリックで倒している方向の十字ガイド表示、Backspace 長押し連続削除、QWERTY キー押下プレビューに対応
  - Pure Kotlin による高速 Trie + Viterbi かな漢字変換（即時応答）
  - 12キーフリック隣接誤爆・濁点/半濁点抜け・小書き抜け・ローマ字 Typo（編集距離・転置）を拾って変換候補に表示
  - ユーザー学習辞書（端末内永続化）
- **アイコン統一デザイン＆端末テーマ自動追従（Jetpack Compose）**
  - 設定アプリはアイコン準拠の白基調＋ロイヤルブルー＆ラベンダー差し色で、カテゴリ別にモデル・設定を整理
  - キーボード本体は端末のライト／ダークテーマに自動転換しつつ、差し色をアイコンカラーに統一
  - カバー画面（コンパクト幅）：片手向け 12キーフリック／標準 QWERTY ＋ 音声モード
  - メイン画面（ワイド幅 >= 600dp）：分割 QWERTY／ワイド12キー＋右側音声コントロール同時表示

## 音声入力の試し方

アプリの「AIモデル」で必要なものだけを導入します。初回取得には通信が必要です。下記の3モデルはリンク先の配布ファイルをそのまま選択しても導入できます。SHA-256 と展開内容を検証するため、別の量子化や同名の別ファイルは使えません。

1. [Parakeet JA](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt_ctc-0.6b-ja-35000-int8.tar.bz2)（約489 MB）を導入し「確定に使うモデル」で選びます。既存の Moonshine は残せます。まず「整形なし」で試します。環境音で文字が出る場合は Silero VAD を導入してオンにしてください。発話と判定された区間だけを認識します。短い語が抜ける場合はオフでも比較できます。
2. 「同じ音声で比較」で「録音して試す」を押し、話し終えたら停止します。IME を有効化する前でも使えます。モデルや整形を変え「再認識」を押すと新しい結果が先頭に並びます。比較用の音声は最大60秒、表示は直近4件です。録り直し、クリア、タブ移動、アプリのバックグラウンド移行で破棄します。
3. [Nemotron 3.5](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-320ms-int8-2026-06-11.tar.bz2)（約475 MB）を追加し、単体での逐次認識を試します。Parakeet を選び「Nemotron で途中表示」をオンにすると録音中だけ Nemotron を使います。途中表示の比較は新規録音で行います。2モデル分のメモリを使うため、重い場合は単体に戻してください。
4. 「ルールのみ」で空白とフィラー除去を確認し、[LFM 2.5 JP](https://huggingface.co/LiquidAI/LFM2.5-1.2B-JP-202606-GGUF/resolve/main/LFM2.5-1.2B-JP-202606-Q4_K_M.gguf)（約731 MB）を追加して句読点を比較します。旧版の整形設定は引き継がず、初回は整形なしです。140文字超や本文が変化した場合などはルール版に戻します。

3モデル合計で導入後約2.1 GB、展開時は一時ファイルの容量も必要です。端末でのモデル削除時は、他の導入済み認識器に切り替わります。モデルや設定は端末のアプリごとに独立しています。

通常版と並べて試す場合は ./gradlew -PkeyvoiceTrial :app:assembleDebug で「KeyVoice 試用版」をビルドできます。パッケージは com.keyvoice.ime.trial です。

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
