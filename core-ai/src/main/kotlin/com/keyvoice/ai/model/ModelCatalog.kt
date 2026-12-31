package com.keyvoice.ai.model

private const val TINY_BASE = "https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/"

/**
 * モデル管理画面・設定画面で統一して使用する機能カテゴリ区分。
 */
enum class ModelCategory(
    val title: String,
    val subtitle: String,
) {
    ASR(
        title = "音声認識",
        subtitle = "話した言葉を文字へ変換するメインモデル（1つ以上導入）",
    ),
    VOICE_ASSIST(
        title = "音声補助",
        subtitle = "発話区間を判別して環境音による誤認識を抑制",
    ),
    SPEECH_POLISH(
        title = "音声テキスト整形",
        subtitle = "認識後に句読点「、」「。」を自動補完",
    ),
    KEYBOARD_AI(
        title = "キーボード変換",
        subtitle = "かな漢字変換の文脈精度を強化",
    ),
}

/**
 * モデルを構成する個別ダウンロードファイル定義。
 */
data class ModelFileSpec(
    val fileName: String,
    val downloadUrl: String,
    val gzipSha256: String? = null,
    val unpackedBytes: Long? = null,
)

/**
 * KeyVoice が端末ローカルで利用する AI モデルの種別。
 */
enum class ModelId(
    val id: String,
    val category: ModelCategory,
    val displayName: String,
    val roleLabel: String,
    val description: String,
    val downloadUrl: String,
    val approxSizeMb: Int,
    val isArchiveTarBz2: Boolean,
    val fileName: String,
    val archiveFiles: Map<String, Long> = emptyMap(),
    val sha256: String? = null,
    val expectedSizeBytes: Long? = null,
    val files: List<ModelFileSpec> = emptyList(),
) {
    PARAKEET(
        id = "parakeet-ja",
        category = ModelCategory.ASR,
        displayName = "Parakeet JA",
        roleLabel = "一括・高精度",
        description = "NVIDIA 0.6B CTC 日本語専用モデル。文脈全体を見て高精度に確定します（展開後 約656 MB）。",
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
        category = ModelCategory.ASR,
        displayName = "Nemotron 3.5",
        roleLabel = "リアルタイム逐次",
        description = "NVIDIA 0.6B 日本語ストリーミングモデル。320 ms 単位で話しながら文字を表示します（展開後 約682 MB）。",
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
    MOONSHINE_BASE_JA(
        id = "moonshine-base-ja-quantized",
        category = ModelCategory.ASR,
        displayName = "Moonshine Base JA",
        roleLabel = "軽量・省容量",
        description = "容量を抑えた日本語特化の軽量オフライン認識モデル（sherpa-onnx / 2026-02版）。",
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
    TINYASR(
        id = "tinyasr-ja-c2e03f2",
        category = ModelCategory.ASR,
        displayName = "TinyASR JA",
        roleLabel = "推奨・軽量",
        description = "最初に入れるのにおすすめの日本語軽量モデル。連続音声入力でも使います。専用の発話検出モデルも一緒に取得します。",
        downloadUrl = TINY_BASE + "ja.tzf.gz",
        approxSizeMb = 41,
        isArchiveTarBz2 = false,
        fileName = "ja.tzf",
        files = listOf(
            ModelFileSpec("ja.tzf", TINY_BASE + "ja.tzf.gz",
                "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7", 43302166L),
            ModelFileSpec("silero_vad.onnx", TINY_BASE + "silero_vad.onnx.gz",
                "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13", 2204103L),
        ),
    ),
    SILERO_VAD(
        id = "silero-vad-v5",
        category = ModelCategory.VOICE_ASSIST,
        displayName = "Silero VAD v5",
        roleLabel = "発話区間検出",
        description = "話し始めと無音区間をローカル検知し、Parakeet / Moonshine での環境音誤認識を防ぎます。",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad_v5.onnx",
        approxSizeMb = 2,
        isArchiveTarBz2 = false,
        fileName = "silero_vad_v5.onnx",
    ),
    LFM_JP(
        id = "lfm2.5-1.2b-jp-202606",
        category = ModelCategory.SPEECH_POLISH,
        displayName = "LFM 2.5 JP",
        roleLabel = "AI校正・整文・推奨",
        description = "Liquid AI 1.2B 日本語モデル（Q4_K_M）。音声認識結果の誤変換修正・漢字変換・句読点補完を行います。",
        downloadUrl = "https://huggingface.co/LiquidAI/LFM2.5-1.2B-JP-202606-GGUF/resolve/main/LFM2.5-1.2B-JP-202606-Q4_K_M.gguf",
        approxSizeMb = 731,
        isArchiveTarBz2 = false,
        fileName = "lfm-jp.gguf",
        sha256 = "23d4d4060cb06463563f6e8644bbbc7d1cb0bfe4cf21d5edf3ccc6f515fd44bb",
        expectedSizeBytes = 730894624L,
    ),
    QWEN25_05B_INSTRUCT(
        id = "qwen2.5-0.5b-instruct",
        category = ModelCategory.SPEECH_POLISH,
        displayName = "Qwen 2.5 0.5B",
        roleLabel = "AI校正・軽量",
        description = "より軽量な 0.5B 音声テキスト校正モデル。LFM 2.5 JP と比較して使えます。",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        approxSizeMb = 491,
        isArchiveTarBz2 = false,
        fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
    ),
    ZENZ_V31_XSMALL(
        id = "zenz-v3.1-xsmall",
        category = ModelCategory.KEYBOARD_AI,
        displayName = "zenz v3.1 xsmall",
        roleLabel = "かな漢字文脈変換",
        description = "アプリに同梱する約21 MBの日本語かな漢字変換モデル。直前文脈を考慮した変換候補を非同期追加します。",
        downloadUrl = "https://huggingface.co/Miwa-Keita/zenz-v3.1-xsmall-gguf/resolve/main/ggml-model-Q5_K_M.gguf",
        approxSizeMb = 21,
        isArchiveTarBz2 = false,
        fileName = "zenz-v3.1-xsmall-q5_k_m.gguf",
    );

    /** APK に同梱するモデルの assets 内の場所。取得と削除の操作は出さない。 */
    val bundledAsset get() = if (this == ZENZ_V31_XSMALL) "models/$fileName" else null
    val bundledBytes get() = if (this == ZENZ_V31_XSMALL) 20_970_304L else 0L
    val isAsr get() = category == ModelCategory.ASR
    val isPolish get() = category == ModelCategory.SPEECH_POLISH
}

sealed interface ModelDownloadState {
    data object NotInstalled : ModelDownloadState
    data class Downloading(val progress: Float, val statusMessage: String) : ModelDownloadState
    data class Installed(val sizeBytes: Long) : ModelDownloadState
    data class Error(val message: String) : ModelDownloadState
}
