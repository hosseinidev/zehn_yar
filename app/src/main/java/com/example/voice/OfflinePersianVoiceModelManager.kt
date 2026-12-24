package com.example.voice

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

private const val MODEL_TAG = "OfflinePersianModel"
private const val MODEL_DIR_NAME = "vosk-model-fa"
private val PERSIAN_MODEL_URLS = listOf(
    "https://alphacephei.com/vosk/models/vosk-model-small-fa-0.5.zip",
    "https://alphacephei.com/vosk/models/vosk-model-small-fa-0.42.zip"
)

sealed interface OfflineModelDownloadState {
    data object NotDownloaded : OfflineModelDownloadState
    data class Downloading(
        val progressPercent: Int,
        val downloadedMb: Float,
        val totalMb: Float
    ) : OfflineModelDownloadState
    data object Extracting : OfflineModelDownloadState
    data class Ready(val modelPath: String) : OfflineModelDownloadState
    data class Error(val messageFa: String) : OfflineModelDownloadState
}

class OfflinePersianVoiceModelManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val modelDir: File
        get() = File(appContext.filesDir, MODEL_DIR_NAME)

    private val _state = MutableStateFlow<OfflineModelDownloadState>(detectInitialState())
    val state: StateFlow<OfflineModelDownloadState> = _state.asStateFlow()

    private fun detectInitialState(): OfflineModelDownloadState {
        return if (isModelReady(modelDir)) {
            OfflineModelDownloadState.Ready(modelDir.absolutePath)
        } else {
            OfflineModelDownloadState.NotDownloaded
        }
    }

    fun getReadyModelPath(): String? =
        if (isModelReady(modelDir)) modelDir.absolutePath else null

    fun refreshState() {
        if (_state.value !is OfflineModelDownloadState.Downloading &&
            _state.value !is OfflineModelDownloadState.Extracting
        ) {
            _state.value = detectInitialState()
        }
    }

    fun startDownload() {
        if (_state.value is OfflineModelDownloadState.Downloading ||
            _state.value is OfflineModelDownloadState.Extracting
        ) {
            return
        }
        if (isModelReady(modelDir)) {
            _state.value = OfflineModelDownloadState.Ready(modelDir.absolutePath)
            return
        }

        downloadJob = scope.launch {
            val tempZip = File(appContext.cacheDir, "vosk_fa_download.zip")
            val stagingDir = File(appContext.filesDir, "${MODEL_DIR_NAME}_staging")
            try {
                var downloaded = false
                var lastErr: String? = null

                for (url in PERSIAN_MODEL_URLS) {
                    try {
                        downloadFileWithProgress(url, tempZip)
                        downloaded = true
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(MODEL_TAG, "Model download attempt failed for $url", e)
                        lastErr = e.localizedMessage
                    }
                }

                if (!downloaded) {
                    _state.value = OfflineModelDownloadState.Error(
                        "دانلود مدل آفلاین فارسی انجام نشد (${lastErr ?: "اتصال اینترنت را بررسی کنید"})."
                    )
                    return@launch
                }

                _state.value = OfflineModelDownloadState.Extracting
                stagingDir.deleteRecursively()
                stagingDir.mkdirs()

                extractZipFlatteningRoot(tempZip, stagingDir)

                if (!isModelReady(stagingDir)) {
                    stagingDir.deleteRecursively()
                    _state.value = OfflineModelDownloadState.Error("فایل مدل دریافتی ناقص بود؛ لطفاً دوباره تلاش کنید.")
                    return@launch
                }

                modelDir.deleteRecursively()
                if (!stagingDir.renameTo(modelDir)) {
                    stagingDir.copyRecursively(modelDir, overwrite = true)
                    stagingDir.deleteRecursively()
                }
                tempZip.delete()
                _state.value = OfflineModelDownloadState.Ready(modelDir.absolutePath)
            } catch (e: CancellationException) {
                tempZip.delete()
                stagingDir.deleteRecursively()
                _state.value = detectInitialState()
                throw e
            } catch (e: Exception) {
                Log.e(MODEL_TAG, "Offline Persian model setup failed", e)
                tempZip.delete()
                stagingDir.deleteRecursively()
                _state.value = OfflineModelDownloadState.Error(
                    e.localizedMessage ?: "خطا در آماده‌سازی مدل فارسی آفلاین."
                )
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun deleteModel() {
        cancelDownload()
        scope.launch {
            modelDir.deleteRecursively()
            _state.value = OfflineModelDownloadState.NotDownloaded
        }
    }

    private suspend fun downloadFileWithProgress(url: String, target: File) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("کد پاسخ سرور ${response.code}")
            }
            val body = response.body ?: throw IllegalStateException("پاسخ سرور خالی بود")
            val totalBytes = body.contentLength().takeIf { it > 0L } ?: (48L * 1024L * 1024L)
            val totalMb = totalBytes / (1024f * 1024f)

            target.parentFile?.mkdirs()
            _state.value = OfflineModelDownloadState.Downloading(0, 0f, totalMb)

            body.byteStream().use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var copied = 0L
                    var lastReportedPct = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        copied += read
                        val pct = ((copied * 100L) / totalBytes).toInt().coerceIn(0, 99)
                        if (pct != lastReportedPct) {
                            lastReportedPct = pct
                            _state.value = OfflineModelDownloadState.Downloading(
                                progressPercent = pct,
                                downloadedMb = copied / (1024f * 1024f),
                                totalMb = totalMb
                            )
                        }
                    }
                    output.flush()
                }
            }
        }
    }

    private fun extractZipFlatteningRoot(zipFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalPath + File.separator

        // First pass: detect whether valid entries share a single top-level wrapper directory
        val topLevelPrefixes = mutableSetOf<String>()
        var hasRootLevelFile = false
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val rawName = entry.name.replace('\\', '/').trimStart('/')
                if (!shouldSkipZipEntry(rawName)) {
                    val slashIdx = rawName.indexOf('/')
                    if (slashIdx > 0) {
                        topLevelPrefixes.add(rawName.substring(0, slashIdx))
                    } else if (!entry.isDirectory && rawName.isNotBlank()) {
                        hasRootLevelFile = true
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val commonRootPrefix = if (!hasRootLevelFile && topLevelPrefixes.size == 1) {
            topLevelPrefixes.first() + "/"
        } else {
            ""
        }

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val rawName = entry.name.replace('\\', '/').trimStart('/')
                if (!shouldSkipZipEntry(rawName)) {
                    val relativePath = if (commonRootPrefix.isNotEmpty() && rawName.startsWith(commonRootPrefix)) {
                        rawName.removePrefix(commonRootPrefix)
                    } else {
                        rawName
                    }

                    if (relativePath.isNotBlank()) {
                        val outFile = File(destDir, relativePath)
                        if (!outFile.canonicalPath.startsWith(canonicalDest)) {
                            throw SecurityException("مسیر فایل ZIP نامعتبر است: $rawName")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                zis.copyTo(fos)
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun shouldSkipZipEntry(rawName: String): Boolean {
        if (rawName.isBlank()) return true
        val segments = rawName.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return true
        if (segments.any { it == "__MACOSX" }) return true
        val leaf = segments.last()
        return leaf.startsWith("._") || leaf == ".DS_Store" || leaf == ".localized"
    }

    private fun isModelReady(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        val hasConf = File(dir, "conf").isDirectory
        val hasAm = File(dir, "am").isDirectory
        val hasGraph = File(dir, "graph").isDirectory
        return hasConf && (hasAm || hasGraph)
    }
}
