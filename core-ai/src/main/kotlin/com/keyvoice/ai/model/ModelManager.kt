package com.keyvoice.ai.model

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * 端末内（filesDir/models）のローカルAIモデルのダウンロード・展開・パス解決・削除を管理する。
 */
class ModelManager(
    context: Context,
) {
    private val modelsRoot = File(context.applicationContext.filesDir, "models").apply { mkdirs() }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _states = MutableStateFlow(buildInitialStates())
    val states: StateFlow<Map<ModelId, ModelDownloadState>> = _states.asStateFlow()

    private val legacySenseVoiceDir: File
        get() = File(modelsRoot, LEGACY_SENSEVOICE_ID)

    private val _legacySenseVoiceSizeBytes = MutableStateFlow(computeLegacySenseVoiceSize())
    val legacySenseVoiceSizeBytes: StateFlow<Long> = _legacySenseVoiceSizeBytes.asStateFlow()

    fun refreshStates() {
        _states.value = buildInitialStates()
        _legacySenseVoiceSizeBytes.value = computeLegacySenseVoiceSize()
    }

    private fun buildInitialStates(): Map<ModelId, ModelDownloadState> {
        return ModelId.entries.associateWith { id ->
            val size = installedSizeBytes(id)
            if (size > 0L) ModelDownloadState.Installed(size) else ModelDownloadState.NotInstalled
        }
    }

    fun modelDir(id: ModelId): File = File(modelsRoot, id.id)

    fun isInstalled(id: ModelId): Boolean = installedSizeBytes(id) > 0L

    data class MoonshineFiles(
        val encoder: File,
        val mergedDecoder: File,
        val tokens: File,
    )

    fun resolveMoonshineFiles(): MoonshineFiles? {
        val dir = modelDir(ModelId.MOONSHINE_BASE_JA)
        if (!dir.isDirectory) return null
        val encoder = File(dir, "encoder_model.ort").takeIf { it.isFile && it.length() > 1024 } ?: return null
        val mergedDecoder = File(dir, "decoder_model_merged.ort").takeIf { it.isFile && it.length() > 1024 } ?: return null
        val tokens = File(dir, "tokens.txt").takeIf { it.isFile && it.length() > 1024 } ?: return null
        return MoonshineFiles(
            encoder = encoder,
            mergedDecoder = mergedDecoder,
            tokens = tokens,
        )
    }

    fun resolveSingleModelFile(id: ModelId): File? {
        if (id.isArchiveTarBz2 || id.files.isNotEmpty()) return null
        val file = File(modelDir(id), id.fileName)
        return file.takeIf { it.isFile && it.length() > 1024 }
    }

    fun installedSizeBytes(id: ModelId): Long {
        val dir = modelDir(id)
        if (!dir.exists()) return 0L
        return if (id == ModelId.MOONSHINE_BASE_JA) {
            val files = resolveMoonshineFiles() ?: return 0L
            files.encoder.length() + files.mergedDecoder.length() + files.tokens.length()
        } else {
            val file = resolveSingleModelFile(id)
            file?.length() ?: 0L
        }
    }

    fun computeLegacySenseVoiceSize(): Long {
        val dir = legacySenseVoiceDir
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    suspend fun deleteLegacySenseVoice() = withContext(Dispatchers.IO) {
        legacySenseVoiceDir.deleteRecursively()
        _legacySenseVoiceSizeBytes.value = 0L
    }

    suspend fun downloadModel(id: ModelId): Result<Unit> = withContext(Dispatchers.IO) {
        updateState(id, ModelDownloadState.Downloading(0f, "接続中..."))
        val targetDir = modelDir(id).apply { mkdirs() }
        val specs = if (id.files.isNotEmpty()) {
            id.files
        } else {
            listOf(ModelFileSpec(fileName = id.fileName, downloadUrl = id.downloadUrl))
        }
        val tempFiles = ArrayList<File>(specs.size)

        try {
            val totalFiles = specs.size
            specs.forEachIndexed { index, spec ->
                val tmpFile = File(targetDir, "${spec.fileName}.part")
                tempFiles.add(tmpFile)
                val baseProgress = index.toFloat() / totalFiles.toFloat()
                val fileSpan = 0.96f / totalFiles.toFloat()
                val labelPrefix = if (totalFiles > 1) "(${index + 1}/$totalFiles) ${spec.fileName}: " else ""

                val request = Request.Builder()
                    .url(spec.downloadUrl)
                    .header("User-Agent", "KeyVoice-Android/0.1")
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("HTTP ${response.code}: ${spec.fileName} のダウンロードに失敗しました")
                    }
                    val body = response.body ?: throw IllegalStateException("レスポンスが空です")
                    val totalBytes = body.contentLength()
                    var downloadedBytes = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var lastReport = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read
                                val now = System.currentTimeMillis()
                                if (now - lastReport > 200L) {
                                    lastReport = now
                                    val fileProgress = if (totalBytes > 0) {
                                        (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0.2f
                                    }
                                    val mb = downloadedBytes / (1024 * 1024)
                                    updateState(
                                        id,
                                        ModelDownloadState.Downloading(
                                            (baseProgress + fileProgress * fileSpan).coerceIn(0f, 0.96f),
                                            "${labelPrefix}${mb}MB 取得済み...",
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                if (id.isArchiveTarBz2) {
                    updateState(id, ModelDownloadState.Downloading(0.94f, "モデルを展開中..."))
                    extractTarBz2(tmpFile, targetDir)
                    tmpFile.delete()
                } else {
                    val finalFile = File(targetDir, spec.fileName)
                    if (finalFile.exists()) finalFile.delete()
                    if (!tmpFile.renameTo(finalFile)) {
                        tmpFile.copyTo(finalFile, overwrite = true)
                        tmpFile.delete()
                    }
                }
            }

            val size = installedSizeBytes(id)
            if (size <= 0L) {
                throw IllegalStateException("モデルファイルの検証に失敗しました")
            }
            updateState(id, ModelDownloadState.Installed(size))
            Result.success(Unit)
        } catch (e: Exception) {
            tempFiles.forEach { it.delete() }
            updateState(id, ModelDownloadState.Error(e.message ?: "ダウンロードエラー"))
            Result.failure(e)
        }
    }

    suspend fun deleteModel(id: ModelId) = withContext(Dispatchers.IO) {
        modelDir(id).deleteRecursively()
        updateState(id, ModelDownloadState.NotInstalled)
    }

    private fun extractTarBz2(archiveFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis).use { bis ->
                BZip2CompressorInputStream(bis).use { bzis ->
                    TarArchiveInputStream(bzis).use { tis ->
                        var entry = tis.nextEntry
                        val buffer = ByteArray(64 * 1024)
                        while (entry != null) {
                            val outFile = File(destDir, entry.name).canonicalFile
                            if (!outFile.path.startsWith(canonicalDest.path + File.separator) && outFile != canonicalDest) {
                                throw SecurityException("不正なアーカイブパスを検出しました: ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val len = tis.read(buffer)
                                        if (len == -1) break
                                        fos.write(buffer, 0, len)
                                    }
                                }
                            }
                            entry = tis.nextEntry
                        }
                    }
                }
            }
        }
    }

    private fun updateState(id: ModelId, state: ModelDownloadState) {
        _states.update { current -> current + (id to state) }
    }

    companion object {
        const val LEGACY_SENSEVOICE_ID = "sensevoice-small-int8"
    }
}
