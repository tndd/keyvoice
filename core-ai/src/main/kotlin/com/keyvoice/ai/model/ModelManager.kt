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
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    private val locks = ModelId.entries.associateWith { Mutex() }
    private val _states = MutableStateFlow(buildInitialStates())
    val states: StateFlow<Map<ModelId, ModelDownloadState>> = _states.asStateFlow()

    private val legacySenseVoiceDir: File
        get() = File(modelsRoot, LEGACY_SENSEVOICE_ID)

    private val _legacySenseVoiceSizeBytes = MutableStateFlow(computeLegacySenseVoiceSize())
    val legacySenseVoiceSizeBytes: StateFlow<Long> = _legacySenseVoiceSizeBytes.asStateFlow()

    fun refreshStates() {
        _states.update { states ->
            buildInitialStates() + states.filterValues {
                it is ModelDownloadState.Downloading || it is ModelDownloadState.Error
            }
        }
        _legacySenseVoiceSizeBytes.value = computeLegacySenseVoiceSize()
    }

    private fun buildInitialStates(): Map<ModelId, ModelDownloadState> {
        return ModelId.entries.associateWith { id ->
            val size = installedSizeBytes(id)
            if (size > 0L) ModelDownloadState.Installed(size) else ModelDownloadState.NotInstalled
        }
    }

    fun modelDir(id: ModelId): File = File(modelsRoot, id.id)

    /**
     * APK に同梱したモデルを、推論ライブラリが読めるファイルとして展開する。
     * 展開済みなら何もしない。途中で止まっても不完全なファイルは残さない。
     */
    fun installBundled(id: ModelId, open: (String) -> InputStream) {
        val asset = id.bundledAsset ?: return
        val target = File(modelDir(id), id.fileName)
        if (target.length() == id.bundledBytes) return
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".part")
        open(asset).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        check(tmp.length() == id.bundledBytes && tmp.renameTo(target)) { "${id.displayName} を展開できません" }
        refreshStates()
    }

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
        if (id == ModelId.TINYASR) {
            if (id.files.any { File(dir, it.fileName).length() != it.unpackedBytes }) return 0L
            return id.files.sumOf { File(dir, it.fileName).length() }
        }
        if (id.isArchiveTarBz2) {
            if (id.archiveFiles.any { (name, size) -> File(dir, name).length() != size }) return 0L
            return id.archiveFiles.values.sum()
        }
        val expectedBytes = id.expectedSizeBytes
        if (expectedBytes != null && File(dir, id.fileName).length() != expectedBytes) return 0L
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

    suspend fun downloadModel(id: ModelId, local: (() -> InputStream)? = null): Result<Unit> = withContext(Dispatchers.IO) {
        require(local == null || id.sha256 != null)
        locks.getValue(id).withLock {
            if (isInstalled(id)) return@withLock Result.success(Unit)
            install(id, local)
        }
    }

    private fun install(id: ModelId, local: (() -> InputStream)?): Result<Unit> {
        updateState(id, ModelDownloadState.Downloading(0f, "接続中..."))
        val targetDir = File(modelsRoot, id.id + ".tmp")
        val specs = if (id.files.isNotEmpty()) {
            id.files
        } else {
            listOf(ModelFileSpec(fileName = id.fileName, downloadUrl = id.downloadUrl))
        }
        return try {
            targetDir.deleteRecursively()
            check(targetDir.mkdirs()) { "一時フォルダを作成できません" }
            val totalFiles = specs.size
            specs.forEachIndexed { index, spec ->
                val tmpFile = File(targetDir, "${spec.fileName}.part")
                val checksum = spec.gzipSha256 ?: id.sha256
                val digest = checksum?.let { MessageDigest.getInstance("SHA-256") }
                val baseProgress = index.toFloat() / totalFiles.toFloat()
                val fileSpan = (if (id.isArchiveTarBz2) 0.6f else 0.96f) / totalFiles
                val labelPrefix = if (totalFiles > 1) "(${index + 1}/$totalFiles) ${spec.fileName}: " else ""

                fun receive(input: InputStream, totalBytes: Long) {
                    var downloadedBytes = 0L

                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var lastReport = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest?.update(buffer, 0, read)
                            downloadedBytes += read
                            if (checksum != null) {
                                check(downloadedBytes <= (id.approxSizeMb + 1) * 1000000L) { "ファイルサイズが異なります" }
                            }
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

                if (local != null) {
                    local().use { receive(it, id.approxSizeMb * 1000000L) }
                } else {
                    val request = Request.Builder().url(spec.downloadUrl)
                        .header("User-Agent", "KeyVoice-Android/0.1").build()
                    httpClient.newCall(request).execute().use { response ->
                        check(response.isSuccessful) { "HTTP " + response.code + " 取得に失敗しました" }
                        val body = checkNotNull(response.body) { "レスポンスが空です" }
                        receive(body.byteStream(), body.contentLength())
                    }
                }

                if (digest != null) {
                    check(digest.digest().joinToString("") { "%02x".format(it) } == checksum) {
                        "ファイルの検証に失敗しました。再取得してください"
                    }
                }
                if (spec.gzipSha256 != null) {
                    val output = File(targetDir, spec.fileName)
                    java.util.zip.GZIPInputStream(tmpFile.inputStream().buffered()).use { source ->
                        output.outputStream().use { source.copyTo(it) }
                    }
                    check(output.length() == spec.unpackedBytes) { "展開サイズが異なります" }
                    check(tmpFile.delete())
                } else if (id.isArchiveTarBz2) {
                    updateState(id, ModelDownloadState.Downloading(0.60f, "モデルを展開中..."))
                    extractTarBz2(tmpFile, targetDir, id)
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

            modelDir(id).deleteRecursively()
            check(targetDir.renameTo(modelDir(id))) { "モデルを保存できません" }
            val size = installedSizeBytes(id)
            if (size <= 0L) {
                throw IllegalStateException("モデルファイルの検証に失敗しました")
            }
            updateState(id, ModelDownloadState.Installed(size))
            Result.success(Unit)
        } catch (e: Exception) {
            targetDir.deleteRecursively()
            updateState(id, ModelDownloadState.Error(e.message ?: "ダウンロードエラー"))
            Result.failure(e)
        }
    }

    suspend fun deleteModel(id: ModelId) = withContext(Dispatchers.IO) {
        locks.getValue(id).withLock {
            val dir = modelDir(id)
            if (dir.exists()) {
                check(dir.deleteRecursively())
            }
            updateState(id, ModelDownloadState.NotInstalled)
        }
    }

    // 最上位ディレクトリを除き、既知の通常ファイルだけを保存する。
    private fun extractTarBz2(archiveFile: File, destDir: File, id: ModelId) {
        val remaining = id.archiveFiles.toMutableMap()
        val total = remaining.values.sum()
        var extracted = 0L
        var reported = 0L
        val buffer = ByteArray(65536)
        val compressed = BZip2CompressorInputStream(archiveFile.inputStream().buffered())
        TarArchiveInputStream(compressed).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val name = entry.name.substringAfter('/')
                val expected = remaining.remove(name) ?: continue
                check(entry.isFile && entry.size == expected) { "モデルの構成が異なります" }
                File(destDir, name).outputStream().use { stream ->
                    while (true) {
                        val count = tar.read(buffer)
                        if (count < 0) break
                        stream.write(buffer, 0, count)
                        extracted += count
                        if (extracted - reported >= 4_000_000) {
                            reported = extracted
                            val fraction = extracted.toFloat() / total
                            updateState(id, ModelDownloadState.Downloading(
                                0.6f + 0.4f * fraction,
                                "モデルを展開中 " + (fraction * 100).toInt() + "%",
                            ))
                        }
                    }
                }
            }
        }
        check(remaining.isEmpty() && extracted == total) { "モデルファイルが不足しています" }
    }

    private fun updateState(id: ModelId, state: ModelDownloadState) {
        _states.update { current -> current + (id to state) }
    }

    companion object {
        const val LEGACY_SENSEVOICE_ID = "sensevoice-small-int8"
    }
}
