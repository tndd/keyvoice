package com.keyvoice.ai.model

/**
 * モデルを構成する個別ダウンロードファイル定義。
 */
data class ModelFileSpec(
    val fileName: String,
    val downloadUrl: String,
)

/**
 * KeyVoice が端末ローカルで利用する AI モデルの種別。
 */
enum class ModelId(
    val id: String,
    val displayName: String,
    val roleLabel: String,
    val description: String,
    val downloadUrl: String,
    val approxSizeMb: Int,
    val isArchiveTarBz2: Boolean,
    val fileName: String,
    val archiveFiles: Map<String, Long> = emptyMap(),
    val sha256: String? = null,
    val files: List<ModelFileSpec> = emptyList(),
) {
    PARAKEET(
        id = "parakeet-ja",
        displayName = "Parakeet JA",
        roleLabel = "① 日本語音声認識",
        description = "NVIDIA 0.6B CTC • 日本語専用。まずは整形なしで試せます。展開後 約656 MB。",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt_ctc-0.6b-ja-35000-int8.tar.bz2",
        approxSizeMb = 489,
        isArchiveTarBz2 = true,
        fileName = "parakeet-ja.tar.bz2",
        archiveFiles = mapOf(
            "model.int8.onnx" to 42583697L,
            "model.int8.weights" to 613077764L,
            "ort.config" to 43L,
            "tokens.txt" to 28557L,
        ),
        sha256 = "13ee279abd77f397022a67d0f80ce6a28ce22c60e95c94dbf60b5d13ca948a1c",
    ),
    NEMOTRON(
        id = "nemotron-3.5-ja-320",
        displayName = "Nemotron 3.5",
        roleLabel = "② リアルタイム音声認識",
        description = "NVIDIA 0.6B • 日本語固定、320 ms 単位で逐次認識。単体またはプレビュー専用で使えます。展開後 約682 MB。",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-320ms-int8-2026-06-11.tar.bz2",
        approxSizeMb = 475,
        isArchiveTarBz2 = true,
        fileName = "nemotron-3.5-ja-320.tar.bz2",
        archiveFiles = mapOf(
            "decoder.int8.onnx" to 14978075L,
            "encoder.int8.onnx" to 657601518L,
            "joiner.int8.onnx" to 9504438L,
            "tokens.txt" to 131440L,
        ),
        sha256 = "5f311142337a5c161e92d49f7a3009d8607d3836f39d610bff5307c74d1d2c53",
    ),
    LFM_JP(
        id = "lfm2.5-1.2b-jp-202606",
        displayName = "LFM 2.5 JP",
        roleLabel = "③ 日本語音声整形",
        description = "Liquid AI 1.2B • 2026年6月版 Q4_K_M。句読点を追加します。本文を変更した提案は破棄します。",
        downloadUrl = "https://huggingface.co/LiquidAI/LFM2.5-1.2B-JP-202606-GGUF/resolve/main/LFM2.5-1.2B-JP-202606-Q4_K_M.gguf",
        approxSizeMb = 731,
        isArchiveTarBz2 = false,
        fileName = "lfm-jp.gguf",
        sha256 = "23d4d4060cb06463563f6e8644bbbc7d1cb0bfe4cf21d5edf3ccc6f515fd44bb",
    ),
    MOONSHINE_BASE_JA(
        id = "moonshine-base-ja-quantized",
        displayName = "Moonshine Base JA (quantized)",
        roleLabel = "ローカル音声認識",
        description = "日本語特化の軽量オフライン音声認識モデル（sherpa-onnx / 2026-02版）。中国語混入を防ぎつつ高速に認識します。",
        downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27/resolve/main/encoder_model.ort",
        approxSizeMb = 135,
        isArchiveTarBz2 = false,
        fileName = "encoder_model.ort",
        files = listOf(
            ModelFileSpec(
                fileName = "encoder_model.ort",
                downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27/resolve/main/encoder_model.ort",
            ),
            ModelFileSpec(
                fileName = "decoder_model_merged.ort",
                downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27/resolve/main/decoder_model_merged.ort",
            ),
            ModelFileSpec(
                fileName = "tokens.txt",
                downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27/resolve/main/tokens.txt",
            ),
        ),
    ),
    SILERO_VAD(
        id = "silero-vad-v5",
        displayName = "Silero VAD v5",
        roleLabel = "発話区間検出",
        description = "話し始め・無音区間をローカルで自動検知し、リアルタイム風音声入力を安定化します。",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad_v5.onnx",
        approxSizeMb = 2,
        isArchiveTarBz2 = false,
        fileName = "silero_vad_v5.onnx",
    ),
    ZENZ_V31_XSMALL(
        id = "zenz-v3.1-xsmall",
        displayName = "zenz v3.1 xsmall (Q5_K_M)",
        roleLabel = "ローカルLLMかな漢字変換",
        description = "約21MBの超軽量な日本語かな漢字変換特化LLM。文脈を考慮した変換候補を非同期で追加します。",
        downloadUrl = "https://huggingface.co/Miwa-Keita/zenz-v3.1-xsmall-gguf/resolve/main/ggml-model-Q5_K_M.gguf",
        approxSizeMb = 21,
        isArchiveTarBz2 = false,
        fileName = "zenz-v3.1-xsmall-q5_k_m.gguf",
    ),
    QWEN25_05B_INSTRUCT(
        id = "qwen2.5-0.5b-instruct",
        displayName = "Qwen 2.5 0.5B Instruct (Q4_K_M)",
        roleLabel = "ローカルLLM音声整形",
        description = "従来の軽量モデル。LFM と同じ条件で句読点の追加を比較できます。",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        approxSizeMb = 491,
        isArchiveTarBz2 = false,
        fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
    );

    val isAsr get() = this == PARAKEET || this == MOONSHINE_BASE_JA || this == NEMOTRON
    val isPolish get() = this == LFM_JP || this == QWEN25_05B_INSTRUCT
}

sealed interface ModelDownloadState {
    data object NotInstalled : ModelDownloadState
    data class Downloading(val progress: Float, val statusMessage: String) : ModelDownloadState
    data class Installed(val sizeBytes: Long) : ModelDownloadState
    data class Error(val message: String) : ModelDownloadState
}
