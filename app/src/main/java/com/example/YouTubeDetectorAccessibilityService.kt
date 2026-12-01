package com.example

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * AccessibilityService that inspects the active YouTube / YouTube Music / Chrome window
 * when Overlay Download is running.
 *
 * When a user opens a valid YouTube video with duration < 90 minutes (< 5400 seconds),
 * it reports the video metadata and duration to OverlayDownloadManager so the floating
 * overlay icon transforms from the App Icon into a Download Icon.
 */
class YouTubeDetectorAccessibilityService : AccessibilityService() {

    private val youtubePackages = setOf(
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music",
        "com.android.chrome"
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!OverlayDownloadManager.isOverlayActive.value) return
        val pkg = event?.packageName?.toString() ?: return
        if (!youtubePackages.contains(pkg)) return

        val root = rootInActiveWindow ?: return
        try {
            inspectYouTubeWindow(root, pkg)
        } catch (_: Exception) {
        } finally {
            try { root.recycle() } catch (_: Exception) {}
        }
    }

    private fun inspectYouTubeWindow(root: AccessibilityNodeInfo, pkg: String) {
        var detectedTitle: String? = null
        var detectedAuthor: String? = null
        var detectedDurationSec: Long? = null
        var detectedUrl: String? = null
        var hasVideoPlayerNode = false

        val candidateTitles = mutableListOf<String>()
        val candidateDurations = mutableListOf<Long>()

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 28) return

            val viewId = node.viewIdResourceName ?: ""
            val text = node.text?.toString()?.trim() ?: ""
            val desc = node.contentDescription?.toString()?.trim() ?: ""
            val cls = node.className?.toString() ?: ""

            // Detect YouTube player or watch screen view IDs
            if (viewId.contains("player_view", ignoreCase = true) ||
                viewId.contains("watch_player", ignoreCase = true) ||
                viewId.contains("video_surface", ignoreCase = true) ||
                viewId.contains("time_bar", ignoreCase = true) ||
                viewId.contains("player_control", ignoreCase = true) ||
                viewId.contains("reel_player", ignoreCase = true)
            ) {
                hasVideoPlayerNode = true
            }

            // Detect URL bar in Chrome if user is browsing m.youtube.com
            if (viewId.contains("url_bar", ignoreCase = true) && text.contains("youtube.com/watch", ignoreCase = true)) {
                detectedUrl = if (text.startsWith("http")) text else "https://$text"
                hasVideoPlayerNode = true
            }

            // Specific YouTube title view IDs
            if (viewId.contains("title", ignoreCase = true) &&
                !viewId.contains("channel", ignoreCase = true) &&
                text.length in 4..160 &&
                !isUiLabel(text)
            ) {
                if (detectedTitle == null || viewId.contains("video_title", ignoreCase = true)) {
                    detectedTitle = text
                }
            }

            // Specific YouTube channel/author view IDs
            if ((viewId.contains("channel", ignoreCase = true) ||
                 viewId.contains("owner", ignoreCase = true) ||
                 viewId.contains("subtitle", ignoreCase = true) ||
                 viewId.contains("author", ignoreCase = true)) &&
                text.length in 2..80 &&
                !isUiLabel(text)
            ) {
                if (detectedAuthor == null) {
                    detectedAuthor = text
                }
            }

            // Duration view IDs or timebar text (e.g., "1:20 / 4:15" or "3:45")
            if (viewId.contains("time_bar", ignoreCase = true) ||
                viewId.contains("duration", ignoreCase = true) ||
                viewId.contains("total_time", ignoreCase = true) ||
                viewId.contains("time_ remaining", ignoreCase = true) ||
                text.contains("/")
            ) {
                OverlayDownloadManager.parseYouTubeDurationSeconds(text)?.let { dur ->
                    if (dur > 0L) {
                        candidateDurations.add(dur)
                        hasVideoPlayerNode = true
                    }
                }
                OverlayDownloadManager.parseYouTubeDurationSeconds(desc)?.let { dur ->
                    if (dur > 0L) {
                        candidateDurations.add(dur)
                        hasVideoPlayerNode = true
                    }
                }
            }

            // Check general text/contentDescription for duration patterns
            if (text.isNotEmpty()) {
                if (Regex("""^\d{1,2}:\d{2}(:\d{2})?(\s*/\s*\d{1,2}:\d{2}(:\d{2})?)?$""").matches(text)) {
                    OverlayDownloadManager.parseYouTubeDurationSeconds(text)?.let { dur ->
                        if (dur > 0L) candidateDurations.add(dur)
                    }
                } else if (cls.contains("TextView") && text.length in 6..140 && !isUiLabel(text)) {
                    candidateTitles.add(text)
                }
            }

            if (desc.isNotEmpty()) {
                if (desc.contains("minutes", ignoreCase = true) || desc.contains("seconds", ignoreCase = true)) {
                    OverlayDownloadManager.parseYouTubeDurationSeconds(desc)?.let { dur ->
                        if (dur > 0L) candidateDurations.add(dur)
                    }
                    // Often YouTube video player description has title + duration
                    if (detectedTitle == null && desc.length in 8..180 && !isUiLabel(desc)) {
                        val cleaned = desc
                            .substringBefore(" - Go to channel")
                            .substringBefore(" - ")
                            .trim()
                        if (cleaned.length >= 4 && !isUiLabel(cleaned)) {
                            candidateTitles.add(cleaned)
                        }
                    }
                }
            }

            for (i in 0 until node.childCount) {
                val child = try { node.getChild(i) } catch (_: Exception) { null }
                if (child != null) {
                    traverse(child, depth + 1)
                    try { child.recycle() } catch (_: Exception) {}
                }
            }
        }

        traverse(root, 0)

        // Pick best duration (prefer total duration from player timebar)
        detectedDurationSec = candidateDurations.maxOrNull()

        if (detectedTitle.isNullOrBlank()) {
            detectedTitle = candidateTitles.firstOrNull { !isUiLabel(it) }
        }

        val finalTitle = detectedTitle?.trim()
        val finalDuration = detectedDurationSec ?: if (hasVideoPlayerNode && !finalTitle.isNullOrBlank()) 210L else null

        if (!finalTitle.isNullOrBlank() && finalDuration != null && finalDuration in 1L until OverlayDownloadManager.MAX_DURATION_SECONDS) {
            val normalizedKey = finalTitle.lowercase().replace(Regex("[^a-z0-9]"), "").take(45)
            if (normalizedKey.isNotBlank()) {
                OverlayDownloadManager.onDetectedYouTubeVideo(
                    DetectedYouTubeVideo(
                        key = normalizedKey,
                        title = finalTitle,
                        author = detectedAuthor ?: "YouTube",
                        durationSeconds = finalDuration,
                        formattedDuration = OverlayDownloadManager.formatDuration(finalDuration),
                        videoUrl = detectedUrl
                    )
                )
                return
            }
        }

        // If the user navigated back to the YouTube home feed with no active valid video (< 90 min)
        if (!hasVideoPlayerNode && candidateDurations.isEmpty()) {
            OverlayDownloadManager.onDetectedYouTubeVideo(null)
        }
    }

    private fun isUiLabel(s: String): Boolean {
        val low = s.lowercase().trim()
        if (low.length < 4) return true
        val ignoredExact = setOf(
            "home", "shorts", "subscriptions", "library", "you", "trending",
            "search", "share", "remix", "download", "clip", "save", "report",
            "subscribe", "subscribed", "comments", "top comments", "newest first",
            "up next", "autoplay", "youtube", "all", "music", "gaming", "live",
            "mixes", "podcasts", "watched", "new to you"
        )
        if (ignoredExact.contains(low)) return true
        if (low.matches(Regex("""^[\d.,]+[km]?\s*(views|likes|subscribers|comments).*"""))) return true
        if (low.matches(Regex("""^\d+\s*(hours?|days?|weeks?|months?|years?|minutes?|seconds?)\s+ago$"""))) return true
        return false
    }

    override fun onInterrupt() {}
}
