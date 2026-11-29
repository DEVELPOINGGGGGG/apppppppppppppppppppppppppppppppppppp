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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object DownloadStorageManager {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val _activeDownloads = MutableStateFlow<Map<Long, DownloadItemInfo>>(emptyMap())
    val activeDownloads = _activeDownloads.asStateFlow()
    private val directDownloadJobs = ConcurrentHashMap<Long, Job>()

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
    val thumbnailUrl: String?
)

private val _pendingDuplicateDownload = MutableStateFlow<PendingDuplicateDownload?>(null)
val pendingDuplicateDownload: StateFlow<PendingDuplicateDownload?> = _pendingDuplicateDownload.asStateFlow()

fun clearPendingDuplicate() {
    _pendingDuplicateDownload.value = null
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
            val rawTitle = title?.trim()?.takeIf { it.isNotBlank() } ?: filename.removeSuffix(".mp3").replace("_", " ")
            val db = AppDatabase.getDatabase(context)
            val existing = db.trackDao().getAllTracks()
            val isDuplicated = existing.any { it.title.equals(rawTitle, ignoreCase = true) || File(it.localFilePath).name.equals(filename, ignoreCase = true) }
            val isDownloading = _activeDownloads.value.values.any { it.title.equals(rawTitle, ignoreCase = true) || it.filename.equals(filename, ignoreCase = true) }

            if (isDuplicated || isDownloading) {
                _pendingDuplicateDownload.value = PendingDuplicateDownload(
                    url = url,
                    filename = filename,
                    title = rawTitle,
                    artist = artist ?: "Music Downloader",
                    thumbnailUrl = thumbnailUrl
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
                val rawTitle = title?.trim()?.takeIf { it.isNotBlank() }
                val cleanTitle = if (rawTitle != null && !rawTitle.equals("download-media", ignoreCase = true) && !rawTitle.startsWith("download-media", ignoreCase = true)) {
                    rawTitle
                } else {
                    val fromFile = filename.removeSuffix(".mp3").removeSuffix(".m4a").replace("_", " ").trim()
                    if (fromFile.isNotBlank() && !fromFile.equals("download-media", ignoreCase = true)) {
                        fromFile
                    } else {
                        "Downloaded Track"
                    }
                }

                val safeFilename = sanitizeFilename("${cleanTitle.replace(" ", "_")}.mp3")
                val cleanArtist = artist?.trim()?.takeIf { it.isNotBlank() } ?: "Music Downloader"
                val downloadId = System.currentTimeMillis()

                _activeDownloads.value = _activeDownloads.value + (downloadId to DownloadItemInfo(
                    downloadId = downloadId,
                    title = cleanTitle,
                    filename = safeFilename,
                    artist = cleanArtist,
                    thumbnailUrl = thumbnailUrl,
                    progress = 1
                ))

                withContext(Dispatchers.Main) {
                    if (AudioSettingsManager.notifyDownloadStarted.value) {
                        Toast.makeText(context, "Download started: $cleanTitle", Toast.LENGTH_SHORT).show()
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

        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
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
                        val buffer = ByteArray(32 * 1024)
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
                                        etaSeconds = etaSeconds
                                    ))
                                }
                            }
                        }
                        output.flush()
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
            }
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

                val resolvedArtist = if (artist.isNotBlank() && artist != "Local Download" && artist != "Artist") {
                    artist
                } else {
                    existingMatch?.artist?.takeIf { it.isNotBlank() && it != "Local Download" && it != "Artist" } ?: artist
                }

                val track = DownloadedTrack(
                    id = trackId,
                    title = if (title.isNotBlank()) title else (existingMatch?.title ?: file.nameWithoutExtension),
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
}
