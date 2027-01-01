# Third-Party Notices

KeyVoice は以下のオープンソースソフトウェアおよびモデル・データを利用またはダウンロード対象としています。

## ライブラリ・ランタイム
- **sherpa-onnx** (Apache-2.0): https://github.com/k2-fsa/sherpa-onnx
- **llama.cpp** (MIT): https://github.com/ggml-org/llama.cpp
- **Apache Commons Compress** (Apache-2.0): tar.bz2 モデルアーカイブ展開に使用
- **OkHttp** (Apache-2.0): モデルダウンロードに使用
- **AndroidX / Jetpack Compose / Material 3** (Apache-2.0)

## 辞書・AIモデル（ランタイムダウンロードまたは内蔵基礎辞書）
- **Mozc OSS Dictionary / 接続コスト表** (BSD-3-Clause、辞書は IPAdic (NAIST)・ICOT・沖縄辞書の条件を含む): https://github.com/google/mozc 。基礎辞書 `base_dict.tsv`、文節変換用の `lattice.bin` と `connection.bin` に変換して APK に同梱し、表示を assets/licenses/mozc.txt に収録。
- **Moonshine Base JA (quantized)** (Moonshine Community License / 非商用): https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27
- **Silero VAD** (MIT): https://github.com/snakers4/silero-vad
- **zenz-v3.1-xsmall-gguf** (CC-BY-SA-4.0 / Miwa-Keita): https://huggingface.co/Miwa-Keita/zenz-v3.1-xsmall-gguf 。無改変で APK に同梱し、表示を assets/licenses/zenz.txt に収録。
- **Qwen2.5-0.5B-Instruct-GGUF** (Apache-2.0): https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF
- **NVIDIA Parakeet TDT-CTC 0.6B JA** (CC BY 4.0, NVIDIA) [原版](https://huggingface.co/nvidia/parakeet-tdt_ctc-0.6b-ja) / [sherpa-onnx の CTC INT8 変換版](https://k2-fsa.github.io/sherpa/onnx/pretrained_models/offline-ctc/nemo/japanese.html)
- **NVIDIA Nemotron 3.5 ASR Streaming 0.6B** (OpenMDW 1.1, NVIDIA) [原版](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b) / [sherpa-onnx の INT8 変換版](https://k2-fsa.github.io/sherpa/onnx/nemo/nemotron-streaming.html)
- **Liquid AI LFM2.5-1.2B-JP-202606 Q4_K_M** (LFM 1.0) [GGUF](https://huggingface.co/LiquidAI/LFM2.5-1.2B-JP-202606-GGUF)

- **[TinyASR](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84)** (Apache-2.0) 日本語音声認識。ライセンスは APK の assets/licenses/TinyASR.txt に収録。
- **[Kuromoji IPADIC](https://github.com/atilika/kuromoji)** (Apache-2.0) 音声認識結果の読みの推定。同梱の IPADIC 辞書は NAIST の利用条件に従います。
