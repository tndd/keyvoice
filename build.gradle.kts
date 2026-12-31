import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// sherpa-onnx Android AAR が未配置の場合は初回ビルド時に自動取得する
val sherpaVersion = "2.0.4"
val sherpaAarFile = file("core-ai/libs/sherpa-onnx-$sherpaVersion.aar")
if (!sherpaAarFile.exists()) {
    sherpaAarFile.parentFile.mkdirs()
    val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar"
    logger.lifecycle("Downloading sherpa-onnx AAR from $url ...")
    val tmp = file("core-ai/libs/sherpa-onnx-$sherpaVersion.aar.part")
    URI(url).toURL().openStream().use { input ->
        tmp.outputStream().use { output ->
            input.copyTo(output)
        }
    }
    tmp.renameTo(sherpaAarFile)
}

// かな漢字変換モデルは APK に同梱する。版とハッシュを固定し、git には含めない。
val zenzFile = file("core-ai/libs/assets/models/zenz-v3.1-xsmall-q5_k_m.gguf")
val zenzSha256 = "189638370c43292fd54ba5e83854b24887ddd57e8914e19095514e663f60c7f5"
fun sha256(source: File) = MessageDigest.getInstance("SHA-256").digest(source.readBytes())
    .joinToString("") { "%02x".format(it) }
if (!zenzFile.exists() || sha256(zenzFile) != zenzSha256) {
    zenzFile.parentFile.mkdirs()
    val url = "https://huggingface.co/Miwa-Keita/zenz-v3.1-xsmall-gguf/resolve/" +
        "5c0c4db8c8cc66a6ef01520475bebd56b41f6236/ggml-model-Q5_K_M.gguf"
    logger.lifecycle("Downloading zenz model from $url ...")
    val tmp = File(zenzFile.path + ".part")
    URI(url).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
    check(sha256(tmp) == zenzSha256) { "zenz model checksum mismatch" }
    check(tmp.renameTo(zenzFile)) { "cannot save zenz model" }
}
