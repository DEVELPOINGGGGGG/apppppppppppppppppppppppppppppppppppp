package com.example

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DetectedYouTubeVideo(
    val key: String,
    val title: String,
    val author: String = "",
    val durationSeconds: Long,
    val formattedDuration: String,
    val videoUrl: String? = null
)

object OverlayDownloadManager {
    const val MAX_DURATION_SECONDS = 90 * 60L // strictly lower than 90 minutes (< 5400s)

    private val _isOverlayActive = MutableStateFlow(false)
    val isOverlayActive: StateFlow<Boolean> = _isOverlayActive.asStateFlow()

    private val _detectedVideo = MutableStateFlow<DetectedYouTubeVideo?>(null)
    val detectedVideo: StateFlow<DetectedYouTubeVideo?> = _detectedVideo.asStateFlow()

    private val _lastDownloadedVideoKey = MutableStateFlow<String?>(null)
    val lastDownloadedVideoKey: StateFlow<String?> = _lastDownloadedVideoKey.asStateFlow()

    private val _isButtonDisabledForCurrentVideo = MutableStateFlow(false)
    val isButtonDisabledForCurrentVideo: StateFlow<Boolean> = _isButtonDisabledForCurrentVideo.asStateFlow()

    private val _pendingOverlayDownloadRequest = MutableStateFlow<DetectedYouTubeVideo?>(null)
    val pendingOverlayDownloadRequest: StateFlow<DetectedYouTubeVideo?> = _pendingOverlayDownloadRequest.asStateFlow()

    @Volatile
    var lastOverlayStartedAtMs: Long = 0L

    fun setOverlayActive(active: Boolean) {
        _isOverlayActive.value = active
        if (active) {
            lastOverlayStartedAtMs = System.currentTimeMillis()
        } else {
            _detectedVideo.value = null
            _isButtonDisabledForCurrentVideo.value = false
        }
    }

    fun decodeCleanText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var text = raw.trim()
        try {
            text = androidx.core.text.HtmlCompat.fromHtml(
                text,
                androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY
            ).toString()
        } catch (_: Exception) {
            text = text
                .replace("&amp;", "&", ignoreCase = true)
                .replace("&quot;", "\"", ignoreCase = true)
                .replace("&#39;", "'", ignoreCase = true)
                .replace("&apos;", "'", ignoreCase = true)
                .replace("&lt;", "<", ignoreCase = true)
                .replace("&gt;", ">", ignoreCase = true)
        }
        return text.trim()
    }

    fun onDetectedYouTubeVideo(video: DetectedYouTubeVideo?) {
        if (video == null || video.durationSeconds <= 0L || video.durationSeconds >= MAX_DURATION_SECONDS) {
            _detectedVideo.value = null
            _isButtonDisabledForCurrentVideo.value = false
            return
        }

        val cleanedVideo = video.copy(
            title = decodeCleanText(video.title),
            author = decodeCleanText(video.author).ifBlank { "YouTube" }
        )

        val prevKey = _detectedVideo.value?.key
        _detectedVideo.value = cleanedVideo
        val alreadyClicked = (_lastDownloadedVideoKey.value != null && _lastDownloadedVideoKey.value == cleanedVideo.key)
        _isButtonDisabledForCurrentVideo.value = alreadyClicked
        if (prevKey != cleanedVideo.key && !alreadyClicked) {
            _isButtonDisabledForCurrentVideo.value = false
        }
    }

    fun markCurrentVideoAsDownloaded(videoKey: String) {
        _lastDownloadedVideoKey.value = videoKey
        if (_detectedVideo.value?.key == videoKey) {
            _isButtonDisabledForCurrentVideo.value = true
        }
    }

    fun requestOverlayDownload(video: DetectedYouTubeVideo) {
        markCurrentVideoAsDownloaded(video.key)
        _pendingOverlayDownloadRequest.value = video
    }

    fun consumeOverlayDownloadRequest() {
        _pendingOverlayDownloadRequest.value = null
    }

    fun hasOverlayPermission(context: Context): Boolean {
        return Settings.canDrawOverlays(context)
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        return try {
            val expected = ComponentName(context, YouTubeDetectorAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val colonSplitter = TextUtils.SimpleStringSplitter(':')
            colonSplitter.setString(enabledServices)
            while (colonSplitter.hasNext()) {
                val componentNameString = colonSplitter.next()
                val enabledComponent = ComponentName.unflattenFromString(componentNameString)
                if (enabledComponent != null && enabledComponent == expected) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Parses YouTube duration formats such as:
     * "3:45", "12:04 / 45:30", "1:25:10", "89:59",
     * or spoken contentDescription like "1 hour 25 minutes 10 seconds", "4 minutes 12 seconds".
     * Returns total seconds of the video, or null if not parseable / live.
     */
    fun parseYouTubeDurationSeconds(rawInput: String?): Long? {
        if (rawInput.isNullOrBlank()) return null
        val text = rawInput.trim()
        if (text.contains("LIVE", ignoreCase = true)) return null

        // If "current / total" format (e.g., "1:20 / 4:15"), take the total part after '/'
        val candidate = if (text.contains("/")) {
            text.substringAfterLast("/").trim()
        } else {
            text
        }

        // Standard colon-separated clock duration: MM:SS or H:MM:SS
        val clockMatch = Regex("""\b(\d{1,2}):(\d{2})(?::(\d{2}))?\b""").find(candidate)
        if (clockMatch != null) {
            val p1 = clockMatch.groupValues[1].toLongOrNull() ?: return null
            val p2 = clockMatch.groupValues[2].toLongOrNull() ?: return null
            val p3 = clockMatch.groupValues[3].takeIf { it.isNotEmpty() }?.toLongOrNull()
            return if (p3 != null) {
                // H:MM:SS
                (p1 * 3600L) + (p2 * 60L) + p3
            } else {
                // MM:SS
                if (p2 >= 60L) return null
                (p1 * 60L) + p2
            }
        }

        // Spoken accessibility description e.g. "1 hour 20 minutes 5 seconds" or "3 minutes, 45 seconds"
        var total = 0L
        var matchedSpoken = false
        Regex("""(\d+)\s*hours?""", RegexOption.IGNORE_CASE).find(candidate)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L) * 3600L
            matchedSpoken = true
        }
        Regex("""(\d+)\s*minutes?""", RegexOption.IGNORE_CASE).find(candidate)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L) * 60L
            matchedSpoken = true
        }
        Regex("""(\d+)\s*seconds?""", RegexOption.IGNORE_CASE).find(candidate)?.let {
            total += (it.groupValues[1].toLongOrNull() ?: 0L)
            matchedSpoken = true
        }
        if (matchedSpoken && total > 0L) return total

        return null
    }

    fun formatDuration(seconds: Long): String {
        val h = seconds / 3600L
        val m = (seconds % 3600L) / 60L
        val s = seconds % 60L
        return if (h > 0) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(java.util.Locale.US, "%d:%02d", m, s)
        }
    }
}
