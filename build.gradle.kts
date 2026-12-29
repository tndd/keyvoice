import java.net.URI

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
