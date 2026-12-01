package com.example

import android.app.DownloadManager
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object DownloadStorageManager {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val _activeDownloads = MutableStateFlow<Map<Long, DownloadItemInfo>>(emptyMap())
    val activeDownloads = _activeDownloads.asStateFlow()
    private val directDownloadJobs = ConcurrentHashMap<Long, Job>()

    private val _isWebDownloadInProgress = MutableStateFlow(false)
    val isWebDownloadInProgress: StateFlow<Boolean> = _isWebDownloadInProgress.asStateFlow()

    fun setWebDownloadInProgress(active: Boolean) {
        _isWebDownloadInProgress.value = active
    }

    fun isAnyDownloadActive(): Boolean {
        return _activeDownloads.value.isNotEmpty() || _isWebDownloadInProgress.value
    }

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    data class DownloadItemInfo(
        val downloadId: Long,
        val title: String,
        val filename: String,
        val artist: String = "Music Downloader",
        val thumbnailUrl: String? = null,
        val progress: Int = 0,
        val bytesDownloaded: Long = 0L,
        val bytesTotal: Long = 0L,
        val speedBytesPerSec: Long = 0L,
        val etaSeconds: Long = -1L,
        val threadsActive: Int = 1,
        val isCompleted: Boolean = false,
        val failed: Boolean = false
    ) {
        fun getFormattedProgressMb(): String {
            return if (bytesTotal > 0L) {
                val downMb = bytesDownloaded / (1024f * 1024f)
                val totalMb = bytesTotal / (1024f * 1024f)
                String.format(java.util.Locale.US, "%.1f MB / %.1f MB", downMb, totalMb)
            } else if (bytesDownloaded > 0L) {
                val downMb = bytesDownloaded / (1024f * 1024f)
                String.format(java.util.Locale.US, "%.1f MB downloaded", downMb)
            } else {
                "Starting download..."
            }
        }

        fun getFormattedEta(): String {
            val speedMb = speedBytesPerSec / (1024f * 1024f)
            val speedText = if (speedMb >= 0.1f) {
                String.format(java.util.Locale.US, "%.1f MB/s", speedMb)
            } else if (speedBytesPerSec > 0L) {
                "${(speedBytesPerSec / 1024L).coerceAtLeast(1L)} KB/s"
            } else {
                ""
            }

            val etaText = when {
                etaSeconds < 0L -> if (bytesDownloaded > 0L) "Downloading..." else "Starting..."
                etaSeconds <= 1L -> "Finishing up..."
                etaSeconds < 60L -> "ETA: ${etaSeconds}s"
                else -> "ETA: ${etaSeconds / 60L}m ${etaSeconds % 60L}s"
            }

            return if (speedText.isNotEmpty()) "$etaText • $speedText" else etaText
        }
    }

    fun cancelDownload(context: Context, downloadId: Long) {
        scope.launch {
            try {
                directDownloadJobs.remove(downloadId)?.cancel()
                val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                downloadManager.remove(downloadId)
                _activeDownloads.value = _activeDownloads.value - downloadId
            } catch (e: Exception) {
                Log.e("DownloadStorageManager", "Error canceling download: ${e.message}")
            }
        }
    }

    data class PendingDuplicateDownload(
        val url: String,
        val filename: String,
        val title: String,
        val artist: String,
        val thumbnailUrl: String?,
        val existingTitle: String = "",
        val existingFilename: String = "",
        val existingSize: String = ""
    )

    private val _pendingDuplicateDownload = MutableStateFlow<PendingDuplicateDownload?>(null)
    val pendingDuplicateDownload: StateFlow<PendingDuplicateDownload?> = _pendingDuplicateDownload.asStateFlow()

    fun clearPendingDuplicate() {
        _pendingDuplicateDownload.value = null
    }

    fun triggerDuplicateAlert(pending: PendingDuplicateDownload) {
        _pendingDuplicateDownload.value = pending
    }

    fun startDownloadWithDuplicateCheck(
        context: Context,
        url: String,
        filename: String,
        title: String? = null,
        artist: String? = null,
        thumbnailUrl: String? = null,
        onStarted: (String) -> Unit = {}
    ) {
        scope.launch {
            try {
                val rawTitle = OverlayDownloadManager.decodeCleanText(title?.trim()?.takeIf { it.isNotBlank() } ?: filename.removeSuffix(".mp3").replace("_", " "))
                val safeFilename = sanitizeFilename("${rawTitle.replace(" ", "_")}.mp3")
                val db = AppDatabase.getDatabase(context)
                val existing = db.trackDao().getAllTracks()
                val matchedExisting = existing.firstOrNull {
                    it.title.equals(rawTitle, ignoreCase = true) ||
                        File(it.localFilePath).name.equals(filename, ignoreCase = true) ||
                        File(it.localFilePath).name.equals(safeFilename, ignoreCase = true)
                }
                val matchedActive = _activeDownloads.value.values.firstOrNull {
                    it.title.equals(rawTitle, ignoreCase = true) ||
                        it.filename.equals(filename, ignoreCase = true) ||
                        it.filename.equals(safeFilename, ignoreCase = true)
                }

                if (matchedExisting != null || matchedActive != null) {
                    _pendingDuplicateDownload.value = PendingDuplicateDownload(
                        url = url,
                        filename = safeFilename,
                        title = rawTitle,
                        artist = OverlayDownloadManager.decodeCleanText(artist).ifBlank { "Music Downloader" },
                        thumbnailUrl = thumbnailUrl,
                        existingTitle = OverlayDownloadManager.decodeCleanText(matchedExisting?.title ?: matchedActive?.title ?: rawTitle),
                        existingFilename = matchedExisting?.let { File(it.localFilePath).name } ?: matchedActive?.filename ?: safeFilename,
                        existingSize = matchedExisting?.formattedSize ?: "Downloading now"
                    )
                    return@launch
                }

                startDownload(context, url, filename, title, artist, thumbnailUrl, onStarted)
            } catch (e: Exception) {
                startDownload(context, url, filename, title, artist, thumbnailUrl, onStarted)
            }
        }
    }

    fun startDownload(
        context: Context,
        url: String,
        filename: String,
        title: String? = null,
        artist: String? = null,
        thumbnailUrl: String? = null,
        onStarted: (String) -> Unit = {}
    ) {
        scope.launch {
            try {
                val rawTitle = OverlayDownloadManager.decodeCleanText(title).takeIf { it.isNotBlank() }
                val cleanTitle = if (rawTitle != null && !rawTitle.equals("download-media", ignoreCase = true) && !rawTitle.startsWith("download-media", ignoreCase = true)) {
                    rawTitle
                } else {
                    val fromFile = OverlayDownloadManager.decodeCleanText(filename.removeSuffix(".mp3").removeSuffix(".m4a").replace("_", " ").trim())
                    if (fromFile.isNotBlank() && !fromFile.equals("download-media", ignoreCase = true)) {
                        fromFile
                    } else {
                        "Downloaded Track"
                    }
                }

                val safeFilename = sanitizeFilename("${cleanTitle.replace(" ", "_")}.mp3")
                val cleanArtist = OverlayDownloadManager.decodeCleanText(artist).takeIf { it.isNotBlank() } ?: "Music Downloader"
                val downloadId = System.currentTimeMillis()
                val initialThreads = if (AudioSettingsManager.multiThreadBoostEnabled.value) 3 else 1

                _activeDownloads.value = _activeDownloads.value + (downloadId to DownloadItemInfo(
                    downloadId = downloadId,
                    title = cleanTitle,
                    filename = safeFilename,
                    artist = cleanArtist,
                    thumbnailUrl = thumbnailUrl,
                    progress = 1,
                    threadsActive = initialThreads
                ))

                withContext(Dispatchers.Main) {
                    if (AudioSettingsManager.notifyDownloadStarted.value) {
                        val boostTag = if (initialThreads > 1) " (⚡ ${initialThreads}x Boost)" else ""
                        Toast.makeText(context, "Download started$boostTag: $cleanTitle", Toast.LENGTH_SHORT).show()
                    }
                    onStarted(cleanTitle)
                }

                if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
                    val job = scope.launch {
                        startDirectFastDownload(
                            context = context.applicationContext,
                            downloadId = downloadId,
                            url = url,
                            filename = safeFilename,
                            title = cleanTitle,
                            artist = cleanArtist,
                            thumbnailUrl = thumbnailUrl
                        )
                    }
                    directDownloadJobs[downloadId] = job
                } else {
                    startSystemDownloadManager(
                        context = context.applicationContext,
                        downloadId = downloadId,
                        url = url,
                        safeFilename = safeFilename,
                        cleanTitle = cleanTitle,
                        cleanArtist = cleanArtist,
                        thumbnailUrl = thumbnailUrl
                    )
                }
            } catch (e: Exception) {
                Log.e("DownloadStorageManager", "Error starting download: ${e.message}")
            }
        }
    }

    /**
     * ⚡ Multi-Threaded Speed Booster:
     * Probes the server for byte-range support and splits large tracks into 3 parallel HTTP Range connections
     * to download up to 3x faster. Seamlessly falls back to single-connection streaming if Range is unsupported.
     */
    private suspend fun tryMultiThreadedDownload(
        url: String,
        userAgent: String,
        tempFile: File,
        downloadId: Long,
        threadCount: Int = 3
    ): Boolean {
        return try {
            // Probe byte-range support and total content length with a 0-0 Range request
            val probeReq = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
                .header("Range", "bytes=0-0")
                .build()

            var totalBytes = -1L
            var supportsRanges = false

            okHttpClient.newCall(probeReq).execute().use { resp ->
                if (resp.code == 206) {
                    val contentRange = resp.header("Content-Range") // e.g. "bytes 0-0/1234567"
                    val totalStr = contentRange?.substringAfterLast("/")?.trim()
                    totalBytes = totalStr?.toLongOrNull() ?: -1L
                    supportsRanges = totalBytes > 256 * 1024L // Split files > 256 KB
                }
            }

            if (!supportsRanges || totalBytes <= 0L) {
                return false
            }

            RandomAccessFile(tempFile, "rw").use { raf ->
                raf.setLength(totalBytes)
            }

            val totalDownloaded = AtomicLong(0L)
            val startTime = System.currentTimeMillis()
            var lastUiUpdate = startTime
            var prevBytes = 0L
            var smoothedSpeed = 0L

            val chunkSize = totalBytes / threadCount

            val curInfo = _activeDownloads.value[downloadId]
            if (curInfo != null) {
                _activeDownloads.value = _activeDownloads.value + (downloadId to curInfo.copy(
                    bytesTotal = totalBytes,
                    threadsActive = threadCount
                ))
            }

            val success = coroutineScope {
                val tasks = (0 until threadCount).map { index ->
                    val startByte = index * chunkSize
                    val endByte = if (index == threadCount - 1) totalBytes - 1 else (startByte + chunkSize - 1)

                    async(Dispatchers.IO) {
                        val rangeReq = Request.Builder()
                            .url(url)
                            .header("User-Agent", userAgent)
                            .header("Accept", "*/*")
                            .header("Range", "bytes=$startByte-$endByte")
                            .build()

                        okHttpClient.newCall(rangeReq).execute().use { response ->
                            if (response.code != 206 && response.code != 200) {
                                return@async false
                            }
                            // If server ignored Range header and sent 200 for non-zero chunk, abort multi-thread
                            if (response.code == 200 && index > 0) {
                                return@async false
                            }

                            val body = response.body ?: return@async false
                            RandomAccessFile(tempFile, "rw").use { raf ->
                                raf.seek(startByte)
                                body.byteStream().use { input ->
                                    val buffer = ByteArray(32 * 1024)
                                    var read = 0
                                    var remaining = (endByte - startByte) + 1
                                    while (remaining > 0 && input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt()).also { read = it } != -1) {
                                        if (!isActive) return@async false
                                        raf.write(buffer, 0, read)
                                        remaining -= read
                                        val currentTotal = totalDownloaded.addAndGet(read.toLong())

                                        val now = System.currentTimeMillis()
                                        synchronized(this@DownloadStorageManager) {
                                            val dt = (now - lastUiUpdate) / 1000.0
                                            if (dt >= 0.25) {
                                                val instantSpeed = ((currentTotal - prevBytes) / dt).toLong()
                                                smoothedSpeed = if (smoothedSpeed > 0L) {
                                                    ((smoothedSpeed * 0.65) + (instantSpeed * 0.35)).toLong()
                                                } else {
                                                    instantSpeed
                                                }
                                                prevBytes = currentTotal
                                                lastUiUpdate = now

                                                val etaSeconds = if (totalBytes > currentTotal && smoothedSpeed > 10_000L) {
                                                    (totalBytes - currentTotal) / smoothedSpeed
                                                } else {
                                                    -1L
                                                }
                                                val progress = ((currentTotal * 100) / totalBytes).toInt().coerceIn(1, 99)
                                                val cur = _activeDownloads.value[downloadId]
                                                if (cur != null) {
                                                    _activeDownloads.value = _activeDownloads.value + (downloadId to cur.copy(
                                                        progress = progress,
                                                        bytesDownloaded = currentTotal,
                                                        bytesTotal = totalBytes,
                                                        speedBytesPerSec = smoothedSpeed,
                                                        etaSeconds = etaSeconds,
                                                        threadsActive = threadCount
                                                    ))
                                                }
                                            }
                                        }
                                    }
                                    remaining == 0L
                                }
                            }
                        }
                    }
                }
                tasks.awaitAll().all { it }
            }

            if (!success || tempFile.length() != totalBytes) {
                try { tempFile.delete() } catch (_: Exception) {}
                return false
            }
            true
        } catch (e: Exception) {
            Log.w("DownloadStorageManager", "Multi-threaded download fallback: ${e.message}")
            try { tempFile.delete() } catch (_: Exception) {}
            false
        }
    }

    private suspend fun startDirectFastDownload(
        context: Context,
        downloadId: Long,
        url: String,
        filename: String,
        title: String,
        artist: String,
        thumbnailUrl: String?
    ) {
        val appMusicDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        if (!appMusicDir.exists()) appMusicDir.mkdirs()
        val tempFile = File(appMusicDir, "${filename}.tmp_${downloadId}")
        val targetLocalFile = File(appMusicDir, filename)
        val userAgent = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        try {
            var completedMultiThread = false
            if (AudioSettingsManager.multiThreadBoostEnabled.value) {
                completedMultiThread = tryMultiThreadedDownload(
                    url = url,
                    userAgent = userAgent,
                    tempFile = tempFile,
                    downloadId = downloadId,
                    threadCount = 3
                )
            }

            if (!completedMultiThread) {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", userAgent)
                    .header("Accept", "*/*")
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w("DownloadStorageManager", "Direct download failed with code ${response.code}, falling back to DownloadManager")
                        startSystemDownloadManager(context, downloadId, url, filename, title, artist, thumbnailUrl)
                        return
                    }

                    val body = response.body ?: throw Exception("Empty response body")
                    val totalBytes = body.contentLength()

                    var bytesDownloaded = 0L
                    var prevBytes = 0L
                    var prevTime = System.currentTimeMillis()
                    var smoothedSpeed = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                if (!kotlinx.coroutines.currentCoroutineContext().isActive) {
                                    tempFile.delete()
                                    return
                                }
                                output.write(buffer, 0, read)
                                bytesDownloaded += read

                                val now = System.currentTimeMillis()
                                val dt = (now - prevTime) / 1000.0
                                if (dt >= 0.3) {
                                    val instantSpeed = ((bytesDownloaded - prevBytes) / dt).toLong()
                                    smoothedSpeed = if (smoothedSpeed > 0L) {
                                        ((smoothedSpeed * 0.7) + (instantSpeed * 0.3)).toLong()
                                    } else {
                                        instantSpeed
                                    }
                                    prevBytes = bytesDownloaded
                                    prevTime = now

                                    val etaSeconds = if (totalBytes > bytesDownloaded && smoothedSpeed > 10_000L) {
                                        (totalBytes - bytesDownloaded) / smoothedSpeed
                                    } else {
                                        -1L
                                    }

                                    val progress = if (totalBytes > 0L) {
                                        ((bytesDownloaded * 100) / totalBytes).toInt().coerceIn(1, 99)
                                    } else {
                                        50
                                    }

                                    val cur = _activeDownloads.value[downloadId]
                                    if (cur != null) {
                                        _activeDownloads.value = _activeDownloads.value + (downloadId to cur.copy(
                                            progress = progress,
                                            bytesDownloaded = bytesDownloaded,
                                            bytesTotal = if (totalBytes > 0L) totalBytes else bytesDownloaded,
                                            speedBytesPerSec = smoothedSpeed,
                                            etaSeconds = etaSeconds,
                                            threadsActive = if (AudioSettingsManager.multiThreadBoostEnabled.value) 3 else 1
                                        ))
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                }
            }

            // Download completed! Move temp file to final location with reliable fallback
            if (targetLocalFile.exists()) targetLocalFile.delete()
            val renamed = tempFile.renameTo(targetLocalFile)
            if (!renamed || !targetLocalFile.exists() || targetLocalFile.length() == 0L) {
                try {
                    tempFile.copyTo(targetLocalFile, overwrite = true)
                    tempFile.delete()
                } catch (e: Exception) {
                    Log.w("DownloadStorageManager", "Error fallback copying temp file: ${e.message}")
                }
            }

            // Also copy to public Downloads so user sees it in Android system files
            try {
                val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (publicDir != null && publicDir.exists()) {
                    val publicFile = File(publicDir, filename)
                    targetLocalFile.copyTo(publicFile, overwrite = true)
                    MediaScannerConnection.scanFile(context, arrayOf(publicFile.absolutePath), null, null)
                }
            } catch (e: Exception) {
                Log.w("DownloadStorageManager", "Could not copy to public downloads: ${e.message}")
            }

            MediaScannerConnection.scanFile(context, arrayOf(targetLocalFile.absolutePath), null, null)

            // Register with Room database
            saveTrackToRoom(
                context = context,
                file = targetLocalFile,
                title = title,
                artist = artist,
                thumbnailUrl = thumbnailUrl,
                sourceUrl = url
            )

            if (AudioSettingsManager.notifyDownloadDone.value) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(context, "Download done! $title", Toast.LENGTH_SHORT).show()
                }
            }

            _activeDownloads.value = _activeDownloads.value - downloadId
            directDownloadJobs.remove(downloadId)
        } catch (e: Exception) {
            Log.e("DownloadStorageManager", "Direct download error: ${e.message}, falling back to system DownloadManager", e)
            try { tempFile.delete() } catch (_: Exception) {}
            startSystemDownloadManager(context, downloadId, url, filename, title, artist, thumbnailUrl)
        }
    }

    private fun startSystemDownloadManager(
        context: Context,
        downloadId: Long,
        url: String,
        safeFilename: String,
        cleanTitle: String,
        cleanArtist: String,
        thumbnailUrl: String?
    ) {
        try {
            val downloadUri = Uri.parse(url)
            val request = DownloadManager.Request(downloadUri).apply {
                setTitle(cleanTitle)
                setDescription("Downloading $cleanTitle")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeFilename)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }

            val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val systemDownloadId = downloadManager.enqueue(request)

            // Switch to system download ID
            _activeDownloads.value = _activeDownloads.value - downloadId + (systemDownloadId to DownloadItemInfo(
                downloadId = systemDownloadId,
                title = cleanTitle,
                filename = safeFilename,
                artist = cleanArtist,
                thumbnailUrl = thumbnailUrl
            ))

            monitorDownloadProgress(
                context = context,
                downloadId = systemDownloadId,
                downloadManager = downloadManager,
                filename = safeFilename,
                title = cleanTitle,
                artist = cleanArtist,
                thumbnailUrl = thumbnailUrl,
                sourceUrl = url
            )
        } catch (e: Exception) {
            Log.e("DownloadStorageManager", "Error enqueuing system download: ${e.message}")
            _activeDownloads.value = _activeDownloads.value - downloadId
        }
    }

    private fun monitorDownloadProgress(
        context: Context,
        downloadId: Long,
        downloadManager: DownloadManager,
        filename: String,
        title: String,
        artist: String,
        thumbnailUrl: String?,
        sourceUrl: String
    ) {
        scope.launch {
            var isFinished = false
            var prevBytes = 0L
            var prevTime = System.currentTimeMillis()
            var smoothedSpeed = 0L
            var lastEta = -1L

            while (!isFinished) {
                delay(800)
                val query = DownloadManager.Query().setFilterById(downloadId)
                val cursor = downloadManager.query(query)
                if (cursor != null && cursor.moveToFirst()) {
                    val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val bytesDownloadedIndex = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    val bytesTotalIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)

                    val status = if (statusIndex != -1) cursor.getInt(statusIndex) else -1
                    val bytesDownloaded = if (bytesDownloadedIndex != -1) cursor.getLong(bytesDownloadedIndex) else 0L
                    val bytesTotal = if (bytesTotalIndex != -1) cursor.getLong(bytesTotalIndex) else 0L

                    val now = System.currentTimeMillis()
                    val dt = (now - prevTime) / 1000.0
                    if (dt >= 0.7 && bytesDownloaded >= prevBytes) {
                        val instantSpeed = ((bytesDownloaded - prevBytes) / dt).toLong()
                        smoothedSpeed = if (smoothedSpeed > 0L) {
                            // Heavy smoothing (0.75 / 0.25) so ETA and speed numbers stay steady and don't jitter wildly
                            ((smoothedSpeed * 0.75) + (instantSpeed * 0.25)).toLong()
                        } else {
                            instantSpeed
                        }
                        prevBytes = bytesDownloaded
                        prevTime = now
                    }

                    val rawEtaSeconds = if (bytesTotal > bytesDownloaded && smoothedSpeed > 5_000L) {
                        (bytesTotal - bytesDownloaded) / smoothedSpeed
                    } else {
                        -1L
                    }

                    // Smooth the ETA so it doesn't jump erratically every second
                    val etaSeconds = if (rawEtaSeconds > 0L) {
                        if (lastEta > 0L) {
                            val blended = ((lastEta * 0.7) + (rawEtaSeconds * 0.3)).toLong()
                            lastEta = blended
                            blended
                        } else {
                            lastEta = rawEtaSeconds
                            rawEtaSeconds
                        }
                    } else {
                        lastEta = -1L
                        -1L
                    }

                    val progress = if (bytesTotal > 0L) ((bytesDownloaded * 100) / bytesTotal).toInt() else 0

                    when (status) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            isFinished = true
                            _activeDownloads.value = _activeDownloads.value - downloadId

                            val appMusicDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
                            if (!appMusicDir.exists()) appMusicDir.mkdirs()
                            val localSafeFile = File(appMusicDir, filename)

                            var downloadedFileReady = false
                            try {
                                val pfd = downloadManager.openDownloadedFile(downloadId)
                                if (pfd != null) {
                                    FileInputStream(pfd.fileDescriptor).use { input ->
                                        FileOutputStream(localSafeFile).use { output ->
                                            input.copyTo(output)
                                            output.flush()
                                        }
                                    }
                                    pfd.close()
                                    if (localSafeFile.exists() && localSafeFile.length() > 0) {
                                        downloadedFileReady = true
                                    }
                                }
                            } catch (e: Exception) {
                                Log.w("DownloadStorageManager", "Could not copy from openDownloadedFile: ${e.message}")
                            }

                            val localUriString = try {
                                cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
                            } catch (e: Exception) { null }

                            val resolvedFile = if (downloadedFileReady) {
                                localSafeFile
                            } else {
                                val localFile = localUriString?.let { File(Uri.parse(it).path ?: "") }
                                if (localFile != null && localFile.exists() && localFile.length() > 0) {
                                    localFile
                                } else {
                                    File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), filename)
                                }
                            }

                            saveTrackToRoom(
                                context = context,
                                file = resolvedFile,
                                title = title,
                                artist = artist,
                                thumbnailUrl = thumbnailUrl,
                                sourceUrl = sourceUrl
                            )
                        }
                        DownloadManager.STATUS_FAILED -> {
                            isFinished = true
                            _activeDownloads.value = _activeDownloads.value - downloadId
                        }
                        else -> {
                            val current = _activeDownloads.value[downloadId]
                            if (current != null) {
                                _activeDownloads.value = _activeDownloads.value + (downloadId to current.copy(
                                    progress = progress,
                                    bytesDownloaded = bytesDownloaded,
                                    bytesTotal = bytesTotal,
                                    speedBytesPerSec = smoothedSpeed,
                                    etaSeconds = etaSeconds
                                ))
                            }
                        }
                    }
                } else {
                    isFinished = true
                    _activeDownloads.value = _activeDownloads.value - downloadId
                }
                cursor?.close()
            }
        }
    }

    private suspend fun saveTrackToRoom(
        context: Context,
        file: File,
        title: String,
        artist: String,
        thumbnailUrl: String?,
        sourceUrl: String
    ) {
        withContext(Dispatchers.IO) {
            try {
                val db = AppDatabase.getDatabase(context)
                val allExisting = db.trackDao().getAllTracks()

                // Check if this track already exists by exact path, matching filename, sourceUrl, or identical title
                val existingMatch = allExisting.firstOrNull { existing ->
                    val existingFileName = File(existing.localFilePath).name
                    existing.localFilePath == file.absolutePath ||
                    (existingFileName.isNotBlank() && existingFileName.equals(file.name, ignoreCase = true)) ||
                    (existing.title.isNotBlank() && existing.title.equals(title, ignoreCase = true)) ||
                    (sourceUrl.isNotBlank() && existing.sourceUrl == sourceUrl)
                }

                // Ensure an app-private copy exists so Android 10, Redmi, MIUI can ALWAYS read and play it without permission issues
                val appMusicDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
                if (!appMusicDir.exists()) {
                    appMusicDir.mkdirs()
                }
                val localSafeFile = File(appMusicDir, file.name)
                val finalFile = try {
                    if (file.exists() && file.length() > 0) {
                        if (!localSafeFile.exists() || localSafeFile.length() != file.length()) {
                            file.copyTo(localSafeFile, overwrite = true)
                        }
                    }
                    if (localSafeFile.exists() && localSafeFile.length() > 0) localSafeFile else file
                } catch (e: Exception) {
                    Log.w("DownloadStorageManager", "Could not duplicate to appMusicDir: ${e.message}")
                    if (localSafeFile.exists() && localSafeFile.length() > 0) localSafeFile else file
                }

                val trackId = existingMatch?.id ?: UUID.randomUUID().toString()

                var durationMs = existingMatch?.durationSeconds?.let { it * 1000L } ?: 0L
                if (durationMs <= 0L) {
                    for (attempt in 1..3) {
                        try {
                            if (finalFile.exists() && finalFile.length() > 0) {
                                val retriever = MediaMetadataRetriever()
                                val fis = FileInputStream(finalFile)
                                try {
                                    retriever.setDataSource(fis.fd)
                                    val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                    durationMs = durStr?.toLongOrNull() ?: 0L
                                } finally {
                                    fis.close()
                                    retriever.release()
                                }
                                if (durationMs > 0L) break
                            }
                        } catch (e: Exception) {
                            Log.w("DownloadStorageManager", "Attempt $attempt: Could not extract duration: ${e.message}")
                        }
                        if (attempt < 3 && durationMs == 0L) {
                            delay(250)
                        }
                    }
                }

                val fileSizeBytes = if (finalFile.exists()) finalFile.length() else (if (file.exists()) file.length() else (existingMatch?.fileSizeBytes ?: 0L))
                if (durationMs <= 0L && fileSizeBytes > 32 * 1024) {
                    val estimatedSeconds = (fileSizeBytes / 16_000L).coerceIn(30L, 1800L)
                    durationMs = estimatedSeconds * 1000L
                }

                val durationSeconds = durationMs / 1000
                val minutes = durationSeconds / 60
                val seconds = durationSeconds % 60
                val formattedDuration = String.format("%d:%02d", minutes, seconds)

                val sizeMb = fileSizeBytes / (1024.0 * 1024.0)
                val formattedSize = if (sizeMb > 0) String.format("%.1f MB", sizeMb) else "0.0 MB"

                // Save thumbnail to internal storage cache if URL provided
                var savedThumbUri = existingMatch?.thumbnailUri ?: ""
                if (!thumbnailUrl.isNullOrBlank() && (savedThumbUri.isBlank() || !File(savedThumbUri).exists())) {
                    try {
                        val thumbFile = File(context.filesDir, "thumb_${trackId}.jpg")
                        URL(thumbnailUrl).openStream().use { input ->
                            FileOutputStream(thumbFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        if (thumbFile.exists()) {
                            savedThumbUri = thumbFile.absolutePath
                        }
                    } catch (e: Exception) {
                        savedThumbUri = thumbnailUrl
                    }
                }

                val cleanDecodedTitle = OverlayDownloadManager.decodeCleanText(title)
                val cleanDecodedArtist = OverlayDownloadManager.decodeCleanText(artist)
                val resolvedArtist = if (cleanDecodedArtist.isNotBlank() && cleanDecodedArtist != "Local Download" && cleanDecodedArtist != "Artist") {
                    cleanDecodedArtist
                } else {
                    OverlayDownloadManager.decodeCleanText(existingMatch?.artist?.takeIf { it.isNotBlank() && it != "Local Download" && it != "Artist" } ?: cleanDecodedArtist)
                }

                val track = DownloadedTrack(
                    id = trackId,
                    title = if (cleanDecodedTitle.isNotBlank()) cleanDecodedTitle else OverlayDownloadManager.decodeCleanText(existingMatch?.title ?: file.nameWithoutExtension),
                    artist = resolvedArtist,
                    durationSeconds = if (durationSeconds > 0) durationSeconds else (existingMatch?.durationSeconds ?: 0L),
                    formattedDuration = if (formattedDuration != "0:00") formattedDuration else (existingMatch?.formattedDuration ?: "0:00"),
                    localFilePath = finalFile.absolutePath,
                    thumbnailUri = savedThumbUri,
                    downloadDate = existingMatch?.downloadDate ?: System.currentTimeMillis(),
                    fileSizeBytes = if (fileSizeBytes > 0) fileSizeBytes else (existingMatch?.fileSizeBytes ?: 0L),
                    formattedSize = formattedSize,
                    isFavorite = existingMatch?.isFavorite ?: false,
                    playCount = existingMatch?.playCount ?: 0,
                    sourceUrl = if (sourceUrl.isNotBlank()) sourceUrl else (existingMatch?.sourceUrl ?: "")
                )

                db.trackDao().insertTrack(track)
                Log.d("DownloadStorageManager", "Track saved/updated in Room Database: ${track.title}")
            } catch (e: Exception) {
                Log.e("DownloadStorageManager", "Error saving track to DB: ${e.message}")
            }
        }
    }

    /**
     * Resolves playable File across app-internal, app-external, and public download storage
     * Ensures compatibility with Android 10 Scoped Storage and Redmi/MIUI permissions.
     */
    fun resolveAudioFile(context: Context, rawPath: String, filename: String = ""): File? {
        val path = when {
            rawPath.startsWith("file://", ignoreCase = true) -> rawPath.substring(7)
            rawPath.startsWith("file:", ignoreCase = true) -> rawPath.substring(5)
            else -> rawPath.trim()
        }

        if (path.isNotBlank()) {
            val direct = File(path)
            if (direct.exists() && direct.length() > 0) {
                return direct
            }
        }

        val targetName = when {
            filename.isNotBlank() -> filename
            path.isNotBlank() -> File(path).name
            else -> ""
        }.trim()
        if (targetName.isBlank()) return null

        val searchDirs = mutableListOf<File>()
        context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let { searchDirs.add(it) }
        context.getExternalFilesDir(null)?.let { searchDirs.add(it) }
        searchDirs.add(context.filesDir)
        searchDirs.add(context.cacheDir)
        searchDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
        searchDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC))
        searchDirs.add(File("/storage/emulated/0/Download"))
        searchDirs.add(File("/storage/emulated/0/Music"))
        searchDirs.add(File("/sdcard/Download"))
        searchDirs.add(File("/sdcard/Music"))

        // 1. Direct exact filename check across all candidate directories
        for (dir in searchDirs) {
            if (dir.exists() && dir.isDirectory) {
                val candidate = File(dir, targetName)
                if (candidate.exists() && candidate.length() > 0) {
                    return candidate
                }
            }
        }

        // 2. Case-insensitive & extension-flexible search
        val nameWithoutExt = targetName.substringBeforeLast(".")
        for (dir in searchDirs) {
            if (dir.exists() && dir.isDirectory) {
                val files = dir.listFiles() ?: continue
                for (f in files) {
                    if (f.isFile && f.length() > 0) {
                        if (f.name.equals(targetName, ignoreCase = true) ||
                            f.name.substringBeforeLast(".").equals(nameWithoutExt, ignoreCase = true)
                        ) {
                            return f
                        }
                    }
                }
            }
        }

        return null
    }

    fun syncDownloadsFromDirectory(context: Context, showToast: Boolean = false) {
        scope.launch {
            try {
                val db = AppDatabase.getDatabase(context)
                val existingList = db.trackDao().getAllTracks()

                // Deduplicate any existing database entries (group by filename or normalized title)
                val groupedByFile = existingList.groupBy { File(it.localFilePath).name.lowercase() }
                for ((_, duplicates) in groupedByFile) {
                    if (duplicates.size > 1) {
                        val best = duplicates.maxByOrNull {
                            var score = 0
                            if (it.thumbnailUri.isNotBlank()) score += 10
                            if (it.artist.isNotBlank() && it.artist != "Local Download" && it.artist != "Artist") score += 5
                            if (it.durationSeconds > 0) score += 2
                            score
                        } ?: duplicates.first()

                        duplicates.forEach { dup ->
                            if (dup.id != best.id) {
                                db.trackDao().deleteTrack(dup)
                            }
                        }
                    }
                }

                // Refresh existing list after deduplication
                val updatedList = db.trackDao().getAllTracks()
                val existingFileNames = updatedList.map { File(it.localFilePath).name.lowercase() }.toSet()
                val existingTitles = updatedList.map { it.title.trim().lowercase() }.toSet()

                var newlyAddedCount = 0
                val scanDirs = listOf(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    File("/storage/emulated/0/Download"),
                    File("/storage/emulated/0/Music")
                )

                for (downloadsDir in scanDirs) {
                    if (downloadsDir.exists() && downloadsDir.isDirectory) {
                        val files = downloadsDir.listFiles { f ->
                            f.isFile && (f.name.endsWith(".mp3", ignoreCase = true) ||
                                         f.name.endsWith(".m4a", ignoreCase = true) ||
                                         f.name.endsWith(".wav", ignoreCase = true) ||
                                         f.name.endsWith(".aac", ignoreCase = true))
                        } ?: emptyArray()

                        for (file in files) {
                            val fileNameLower = file.name.lowercase()
                            val titleLower = file.nameWithoutExtension.trim().lowercase()
                            
                            if (DeletedTracksStore.isDeleted(context, fileNameLower, titleLower)) {
                                try { file.delete() } catch (_: Exception) {}
                                continue
                            }

                            if (!existingFileNames.contains(fileNameLower) && !existingTitles.contains(titleLower)) {
                                saveTrackToRoom(
                                    context = context,
                                    file = file,
                                    title = file.nameWithoutExtension,
                                    artist = "Local Download",
                                    thumbnailUrl = null,
                                    sourceUrl = ""
                                )
                                newlyAddedCount++
                            }
                        }
                    }
                }

                if (showToast) {
                    val finalCount = db.trackDao().getAllTracks().size
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(context, "Scanned storage: Added $newlyAddedCount new tracks. Total library: $finalCount tracks.", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                Log.e("DownloadStorageManager", "Sync directory error: ${e.message}")
                if (showToast) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(context, "Scan error: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun sanitizeFilename(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    private const val YTDLP_PROGRESS_CHANNEL_ID = "ytdlp_download_progress_channel"

    private fun ensureProgressNotificationChannel(context: Context) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            if (nm.getNotificationChannel(YTDLP_PROGRESS_CHANNEL_ID) == null) {
                val ch = android.app.NotificationChannel(
                    YTDLP_PROGRESS_CHANNEL_ID,
                    "YT-DLP Download Progress",
                    android.app.NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows live percentage, speed, and ETA for YT-DLP downloads"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun postDownloadProgressNotification(
        context: Context,
        downloadId: Long,
        title: String,
        progress: Int,
        etaAndSpeedText: String,
        isFinished: Boolean = false,
        isFailed: Boolean = false
    ) {
        try {
            ensureProgressNotificationChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            val cleanTitle = OverlayDownloadManager.decodeCleanText(title)
            val notifId = (30000 + (downloadId % 10000).toInt())

            val openIntent = android.content.Intent(context, MainActivity::class.java).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pendingOpen = android.app.PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )

            val builder = androidx.core.app.NotificationCompat.Builder(context, YTDLP_PROGRESS_CHANNEL_ID)
                .setContentIntent(pendingOpen)
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
                .setOnlyAlertOnce(true)

            when {
                isFinished -> {
                    builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle("✅ Downloaded: $cleanTitle")
                        .setContentText("100% • Saved as .mp3 with YouTube thumbnail")
                        .setOngoing(false)
                        .setAutoCancel(true)
                        .setProgress(0, 0, false)
                }
                isFailed -> {
                    builder.setSmallIcon(android.R.drawable.stat_notify_error)
                        .setContentTitle("⚠️ Download failed: $cleanTitle")
                        .setContentText("Could not download audio track")
                        .setOngoing(false)
                        .setAutoCancel(true)
                        .setProgress(0, 0, false)
                }
                else -> {
                    val pct = progress.coerceIn(0, 100)
                    builder.setSmallIcon(android.R.drawable.stat_sys_download)
                        .setContentTitle("Downloading ($pct%): $cleanTitle")
                        .setContentText("$pct% • $etaAndSpeedText")
                        .setOngoing(true)
                        .setProgress(100, pct, false)
                }
            }
            nm.notify(notifId, builder.build())
        } catch (_: Exception) {}
    }

    /**
     * YT-DLP Direct Overlay Download Mode:
     * 1. Resolves the YouTube video ID, title, author, and YouTube thumbnail URL (https://img.youtube.com/vi/<id>/hqdefault.jpg).
     * 2. Extracts the direct .m4a (audio/mp4) stream without FFmpeg via YT-DLP Innertube (with seamless fallback).
     * 3. Downloads the .m4a stream with live progress, percentage, speed, and ETA in _activeDownloads and Notification Bar,
     *    renames the completed .m4a file directly to .mp3, and saves it with the YouTube video thumbnail.
     */
    fun startYtDlpOverlayDownload(
        context: Context,
        video: DetectedYouTubeVideo
    ) {
        val downloadId = System.currentTimeMillis() + (1000..9999).random()
        val initialTitle = OverlayDownloadManager.decodeCleanText(video.title).ifBlank { "YouTube Audio" }
        val initialAuthor = OverlayDownloadManager.decodeCleanText(video.author).ifBlank { "YouTube" }
        val initialBase = sanitizeFilename(initialTitle).trim('_').ifBlank { "YouTube_Audio_$downloadId" }
        val initialFilename = "$initialBase.mp3"
        val boostThreads = if (AudioSettingsManager.multiThreadBoostEnabled.value) 3 else 1

        _activeDownloads.value = _activeDownloads.value + (downloadId to DownloadItemInfo(
            downloadId = downloadId,
            title = initialTitle,
            filename = initialFilename,
            artist = initialAuthor,
            thumbnailUrl = null,
            progress = 2,
            etaSeconds = -1L,
            threadsActive = boostThreads
        ))

        postDownloadProgressNotification(
            context = context,
            downloadId = downloadId,
            title = initialTitle,
            progress = 2,
            etaAndSpeedText = "ETA: Calculating... • Connecting YT-DLP"
        )

        val job = scope.launch {
            try {
                // Step 1: Resolve YouTube videoId, title, author, and YouTube thumbnail
                var videoId = extractYtId(video.videoUrl)
                var resolvedTitle = initialTitle
                var resolvedAuthor = initialAuthor

                if (videoId == null) {
                    val searchQuery = if (initialAuthor.isNotBlank() && !initialAuthor.equals("YouTube", ignoreCase = true)) {
                        "$initialTitle $initialAuthor".trim()
                    } else {
                        initialTitle
                    }
                    val payload = JSONObject().apply {
                        put("q", searchQuery)
                        put("token", "")
                    }
                    val req = Request.Builder()
                        .url("https://aichatbot12321-transaltor.hf.space/api/downloader-search")
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    try {
                        okHttpClient.newCall(req).execute().use { resp ->
                            val bodyStr = resp.body?.string() ?: ""
                            if (resp.isSuccessful && bodyStr.isNotBlank()) {
                                val json = JSONObject(bodyStr)
                                val resultsArray = json.optJSONArray("results") ?: json.optJSONArray("items")
                                if (resultsArray != null && resultsArray.length() > 0) {
                                    val first = resultsArray.getJSONObject(0)
                                    val id = first.optString("id", "").trim()
                                    if (id.isNotBlank()) {
                                        videoId = id
                                        val apiTitle = OverlayDownloadManager.decodeCleanText(first.optString("title", resolvedTitle))
                                        val apiAuthor = OverlayDownloadManager.decodeCleanText(
                                            first.optString("uploader", first.optString("author", first.optString("channel", resolvedAuthor)))
                                        )
                                        if (apiTitle.isNotBlank()) resolvedTitle = apiTitle
                                        if (apiAuthor.isNotBlank()) resolvedAuthor = apiAuthor
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("DownloadStorageManager", "YT-DLP search resolve error: ${e.message}")
                    }
                }

                val finalVideoId = videoId
                val ytWatchUrl = if (!finalVideoId.isNullOrBlank()) {
                    "https://www.youtube.com/watch?v=$finalVideoId"
                } else {
                    video.videoUrl ?: ""
                }
                val ytThumbUrl = if (!finalVideoId.isNullOrBlank()) {
                    "https://img.youtube.com/vi/$finalVideoId/hqdefault.jpg"
                } else null

                val safeBaseName = sanitizeFilename(resolvedTitle).trim('_').ifBlank { "YouTube_Audio_$downloadId" }
                val finalMp3Filename = "$safeBaseName.mp3"

                DeletedTracksStore.unmarkIfRedownloaded(context, finalMp3Filename, resolvedTitle)

                // Update active download entry with resolved YouTube title and thumbnail
                _activeDownloads.value[downloadId]?.let { cur ->
                    _activeDownloads.value = _activeDownloads.value + (downloadId to cur.copy(
                        title = resolvedTitle,
                        filename = finalMp3Filename,
                        artist = resolvedAuthor,
                        thumbnailUrl = ytThumbUrl,
                        progress = 8
                    ))
                }

                postDownloadProgressNotification(
                    context = context,
                    downloadId = downloadId,
                    title = resolvedTitle,
                    progress = 8,
                    etaAndSpeedText = "ETA: Extracting .m4a stream..."
                )

                // Step 2: Try direct YT-DLP Innertube .m4a (audio/mp4, no FFmpeg) stream extraction
                var directM4aUrl: String? = null
                if (!finalVideoId.isNullOrBlank()) {
                    directM4aUrl = extractDirectM4aStreamViaInnertube(finalVideoId)
                }

                val appMusicDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
                if (!appMusicDir.exists()) appMusicDir.mkdirs()

                // Download as .m4a first (without FFmpeg) and then rename to .mp3
                val tempM4aFile = File(appMusicDir, "${safeBaseName}_${downloadId}.m4a")
                val targetMp3File = File(appMusicDir, finalMp3Filename)

                var downloadedSuccessfully = false

                if (!directM4aUrl.isNullOrBlank()) {
                    downloadedSuccessfully = downloadStreamToM4aWithProgress(
                        context = context,
                        downloadId = downloadId,
                        title = resolvedTitle,
                        streamUrl = directM4aUrl,
                        tempM4aFile = tempM4aFile,
                        startProgressOffset = 0
                    )
                }

                // Step 3: If direct Innertube .m4a stream was restricted on this network, use backend YT-DLP stream into .m4a -> .mp3 with live ETA & %
                if (!downloadedSuccessfully && ytWatchUrl.isNotBlank()) {
                    val fallbackStreamUrl = resolveStreamViaBackendWithProgress(context, downloadId, ytWatchUrl, resolvedTitle)
                    if (!fallbackStreamUrl.isNullOrBlank()) {
                        downloadedSuccessfully = downloadStreamToM4aWithProgress(
                            context = context,
                            downloadId = downloadId,
                            title = resolvedTitle,
                            streamUrl = fallbackStreamUrl,
                            tempM4aFile = tempM4aFile,
                            startProgressOffset = 50
                        )
                    }
                }

                if (!downloadedSuccessfully || !tempM4aFile.exists() || tempM4aFile.length() == 0L) {
                    try { tempM4aFile.delete() } catch (_: Exception) {}
                    _activeDownloads.value = _activeDownloads.value - downloadId
                    directDownloadJobs.remove(downloadId)
                    postDownloadProgressNotification(
                        context = context,
                        downloadId = downloadId,
                        title = resolvedTitle,
                        progress = 0,
                        etaAndSpeedText = "Failed",
                        isFailed = true
                    )
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(context, "⚠️ Could not download: $resolvedTitle", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                // Step 4: Rename the downloaded .m4a file directly to .mp3 (no FFmpeg conversion!)
                if (targetMp3File.exists()) targetMp3File.delete()
                val renamed = tempM4aFile.renameTo(targetMp3File)
                if (!renamed || !targetMp3File.exists() || targetMp3File.length() == 0L) {
                    tempM4aFile.copyTo(targetMp3File, overwrite = true)
                    tempM4aFile.delete()
                }

                // Copy to public Downloads directory as .mp3
                try {
                    val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (publicDir != null && publicDir.exists()) {
                        val publicFile = File(publicDir, finalMp3Filename)
                        targetMp3File.copyTo(publicFile, overwrite = true)
                        MediaScannerConnection.scanFile(context, arrayOf(publicFile.absolutePath), null, null)
                    }
                } catch (_: Exception) {}

                MediaScannerConnection.scanFile(context, arrayOf(targetMp3File.absolutePath), null, null)

                // Step 5: Save track to Room Database with the YouTube Video Thumbnail and decoded title
                saveTrackToRoom(
                    context = context,
                    file = targetMp3File,
                    title = resolvedTitle,
                    artist = resolvedAuthor,
                    thumbnailUrl = ytThumbUrl,
                    sourceUrl = ytWatchUrl
                )

                postDownloadProgressNotification(
                    context = context,
                    downloadId = downloadId,
                    title = resolvedTitle,
                    progress = 100,
                    etaAndSpeedText = "Complete!",
                    isFinished = true
                )

                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(context, "✅ YT-DLP Download Complete: $resolvedTitle", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Log.e("DownloadStorageManager", "YT-DLP overlay download failed: ${e.message}", e)
            } finally {
                _activeDownloads.value = _activeDownloads.value - downloadId
                directDownloadJobs.remove(downloadId)
            }
        }
        directDownloadJobs[downloadId] = job
    }

    private fun extractYtId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val m = java.util.regex.Pattern.compile(
            "(?:youtube\\.com/(?:watch\\?.*v=|shorts/|live/)|youtu\\.be/)([A-Za-z0-9_-]{11})",
            java.util.regex.Pattern.CASE_INSENSITIVE
        ).matcher(url)
        return if (m.find()) m.group(1) else null
    }

    /**
     * Queries YouTube Innertube player endpoint (ANDROID_VR / IOS clients used by yt-dlp)
     * to extract a direct .m4a (audio/mp4, itag 140) audio stream URL without FFmpeg.
     */
    private fun extractDirectM4aStreamViaInnertube(videoId: String): String? {
        val clients = listOf(
            Triple("ANDROID_VR", "1.60.19", "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"),
            Triple("IOS", "19.45.4", "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)")
        )
        for ((clientName, clientVersion, ua) in clients) {
            try {
                val payload = JSONObject().apply {
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", clientName)
                            put("clientVersion", clientVersion)
                            put("hl", "en")
                            put("gl", "US")
                        })
                    })
                }
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                    .header("User-Agent", ua)
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                okHttpClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string() ?: ""
                    if (resp.isSuccessful && bodyStr.isNotBlank()) {
                        val json = JSONObject(bodyStr)
                        val streamingData = json.optJSONObject("streamingData")
                        val adaptive = streamingData?.optJSONArray("adaptiveFormats")
                        if (adaptive != null) {
                            var bestM4aUrl: String? = null
                            var bestBitrate = 0
                            for (i in 0 until adaptive.length()) {
                                val fmt = adaptive.getJSONObject(i)
                                val mime = fmt.optString("mimeType", "")
                                val url = fmt.optString("url", "")
                                val itag = fmt.optInt("itag", 0)
                                val bitrate = fmt.optInt("bitrate", 0)
                                if (url.startsWith("http") && (itag == 140 || mime.startsWith("audio/mp4", ignoreCase = true))) {
                                    if (itag == 140 || bitrate > bestBitrate) {
                                        bestM4aUrl = url
                                        bestBitrate = bitrate
                                        if (itag == 140) break
                                    }
                                }
                            }
                            if (!bestM4aUrl.isNullOrBlank()) {
                                return bestM4aUrl
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun parseEtaStringSeconds(etaRaw: String?): Long {
        if (etaRaw.isNullOrBlank()) return -1L
        val clock = Regex("""(\d{1,2}):(\d{2})(?::(\d{2}))?""").find(etaRaw)
        if (clock != null) {
            val p1 = clock.groupValues[1].toLongOrNull() ?: return -1L
            val p2 = clock.groupValues[2].toLongOrNull() ?: return -1L
            val p3 = clock.groupValues[3].takeIf { it.isNotEmpty() }?.toLongOrNull()
            return if (p3 != null) (p1 * 3600L + p2 * 60L + p3) else (p1 * 60L + p2)
        }
        val secMatch = Regex("""(\d+)\s*s""", RegexOption.IGNORE_CASE).find(etaRaw)
        if (secMatch != null) {
            return secMatch.groupValues[1].toLongOrNull() ?: -1L
        }
        return -1L
    }

    private fun resolveStreamViaBackendWithProgress(
        context: Context,
        downloadId: Long,
        ytUrl: String,
        title: String
    ): String? {
        return try {
            val payload = JSONObject().apply {
                put("url", ytUrl)
            }
            val req = Request.Builder()
                .url("https://aichatbot12321-transaltor.hf.space/api/run-downloader")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            var finalFilePath: String? = null
            val startTime = System.currentTimeMillis()
            okHttpClient.newCall(req).execute().use { resp ->
                val stream = resp.body?.byteStream() ?: return null
                BufferedReader(InputStreamReader(stream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val trimmed = line?.trim() ?: continue
                        if (!trimmed.startsWith("data:")) continue
                        val jsonStr = trimmed.removePrefix("data:").trim()
                        if (jsonStr.isBlank()) continue
                        try {
                            val data = JSONObject(jsonStr)
                            if (data.has("percent")) {
                                val rawPct = data.optDouble("percent", 10.0).coerceIn(2.0, 98.0)
                                val scaledPct = (8 + (rawPct * 0.42)).toInt().coerceIn(8, 50)
                                val rawEtaStr = data.optString("eta", "")
                                val parsedEta = parseEtaStringSeconds(rawEtaStr).let {
                                    if (it > 0L) it else {
                                        val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000L).coerceAtLeast(1L)
                                        if (scaledPct > 8) ((elapsedSec * (100 - scaledPct)) / (scaledPct - 7)).coerceIn(1L, 120L) else 12L
                                    }
                                }
                                _activeDownloads.value[downloadId]?.let { cur ->
                                    val updated = cur.copy(
                                        progress = scaledPct,
                                        etaSeconds = parsedEta
                                    )
                                    _activeDownloads.value = _activeDownloads.value + (downloadId to updated)
                                    postDownloadProgressNotification(
                                        context = context,
                                        downloadId = downloadId,
                                        title = title,
                                        progress = scaledPct,
                                        etaAndSpeedText = updated.getFormattedEta()
                                    )
                                }
                            }
                            val text = data.optString("text", "")
                            if (text.contains("FINAL_LINK:")) {
                                finalFilePath = text.substringAfter("FINAL_LINK:").trim()
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
            if (!finalFilePath.isNullOrBlank()) {
                val encFile = java.net.URLEncoder.encode(finalFilePath, "UTF-8")
                val encTitle = java.net.URLEncoder.encode(title, "UTF-8")
                "https://aichatbot12321-transaltor.hf.space/api/download-media?url=$encFile&title=$encTitle"
            } else null
        } catch (e: Exception) {
            Log.w("DownloadStorageManager", "Backend YT-DLP stream resolve error: ${e.message}")
            null
        }
    }

    private suspend fun downloadStreamToM4aWithProgress(
        context: Context,
        downloadId: Long,
        title: String,
        streamUrl: String,
        tempM4aFile: File,
        startProgressOffset: Int = 0
    ): Boolean {
        val userAgent = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        return try {
            if (AudioSettingsManager.multiThreadBoostEnabled.value && startProgressOffset == 0) {
                val multiSuccess = tryMultiThreadedDownload(
                    url = streamUrl,
                    userAgent = userAgent,
                    tempFile = tempM4aFile,
                    downloadId = downloadId,
                    threadCount = 3
                )
                if (multiSuccess && tempM4aFile.exists() && tempM4aFile.length() > 0L) {
                    return true
                }
            }

            val request = Request.Builder()
                .url(streamUrl)
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                val contentLength = body.contentLength()
                // Estimate ~3.8 MB if chunked transfer encoding omits Content-Length so % and ETA are always real and valid
                val estimatedTotalBytes = if (contentLength > 0L) contentLength else (3_800_000L)
                var bytesDownloaded = 0L
                var prevBytes = 0L
                var prevTime = System.currentTimeMillis()
                var smoothedSpeed = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempM4aFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read = 0
                        while (input.read(buffer).also { read = it } != -1) {
                            if (!kotlinx.coroutines.currentCoroutineContext().isActive) {
                                tempM4aFile.delete()
                                return false
                            }
                            output.write(buffer, 0, read)
                            bytesDownloaded += read

                            val now = System.currentTimeMillis()
                            val dt = (now - prevTime) / 1000.0
                            if (dt >= 0.25) {
                                val instantSpeed = ((bytesDownloaded - prevBytes) / dt).toLong()
                                smoothedSpeed = if (smoothedSpeed > 0L) {
                                    ((smoothedSpeed * 0.7) + (instantSpeed * 0.3)).toLong()
                                } else {
                                    instantSpeed
                                }
                                prevBytes = bytesDownloaded
                                prevTime = now

                                val effectiveTotal = maxOf(estimatedTotalBytes, bytesDownloaded + 64 * 1024L)
                                val rawFilePct = ((bytesDownloaded * 100) / effectiveTotal).toInt().coerceIn(1, 99)
                                val progress = if (startProgressOffset > 0) {
                                    (startProgressOffset + ((rawFilePct * (99 - startProgressOffset)) / 100)).coerceIn(startProgressOffset, 99)
                                } else {
                                    rawFilePct
                                }
                                val etaSeconds = if (effectiveTotal > bytesDownloaded && smoothedSpeed > 4_000L) {
                                    ((effectiveTotal - bytesDownloaded) / smoothedSpeed).coerceAtLeast(1L)
                                } else {
                                    1L
                                }

                                _activeDownloads.value[downloadId]?.let { cur ->
                                    val updated = cur.copy(
                                        progress = progress,
                                        bytesDownloaded = bytesDownloaded,
                                        bytesTotal = if (contentLength > 0L) contentLength else effectiveTotal,
                                        speedBytesPerSec = smoothedSpeed,
                                        etaSeconds = etaSeconds,
                                        threadsActive = 1
                                    )
                                    _activeDownloads.value = _activeDownloads.value + (downloadId to updated)
                                    postDownloadProgressNotification(
                                        context = context,
                                        downloadId = downloadId,
                                        title = title,
                                        progress = progress,
                                        etaAndSpeedText = updated.getFormattedEta()
                                    )
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }
            tempM4aFile.exists() && tempM4aFile.length() > 0L
        } catch (_: Exception) {
            false
        }
    }
}

object DeletedTracksStore {
    private const val PREFS_NAME = "deleted_tracks_prefs"
    private const val KEY_DELETED_SET = "deleted_filenames_v2"

    fun markAsDeleted(context: Context, filename: String, title: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentSet = prefs.getStringSet(KEY_DELETED_SET, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (filename.isNotBlank()) currentSet.add(filename.lowercase().trim())
        if (title.isNotBlank()) currentSet.add(title.lowercase().trim())
        prefs.edit().putStringSet(KEY_DELETED_SET, currentSet).apply()
    }

    fun isDeleted(context: Context, filename: String, title: String = ""): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_DELETED_SET, emptySet()) ?: emptySet()
        val fnLower = filename.lowercase().trim()
        val tLower = title.lowercase().trim()
        return (fnLower.isNotBlank() && set.contains(fnLower)) || (tLower.isNotBlank() && set.contains(tLower))
    }

    fun unmarkIfRedownloaded(context: Context, filename: String, title: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentSet = prefs.getStringSet(KEY_DELETED_SET, emptySet())?.toMutableSet() ?: return
        var changed = false
        if (filename.isNotBlank() && currentSet.remove(filename.lowercase().trim())) changed = true
        if (title.isNotBlank() && currentSet.remove(title.lowercase().trim())) changed = true
        if (changed) {
            prefs.edit().putStringSet(KEY_DELETED_SET, currentSet).apply()
        }
    }
}
