package com.example

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * AccessibilityService that inspects the active YouTube / YouTube Music / Chrome window
 * when Overlay Download is running.
 *
 * Strictly distinguishes between the YouTube Home Page / Feeds (shows App Icon)
 * vs an actively playing video Watch Page (< 90 minutes, shows Download Icon).
 */
class YouTubeDetectorAccessibilityService : AccessibilityService() {

    private val youtubePackages = setOf(
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music",
        "com.android.chrome"
    )

    private var lastKnownWatchTitle: String? = null
    private var lastKnownWatchDurationSec: Long? = null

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
        var detectedUrl: String? = null

        var hasWatchPanelView = false
        var hasPlayerControlNodes = false
        var hasSlashTimebar = false
        var hasSubscribeAction = false
        var watchActionButtonsCount = 0
        var isHomeFeedHeaderVisible = false

        val candidateWatchTitles = mutableListOf<String>()
        val playerTimebarDurations = mutableListOf<Long>()

        val watchActionLabels = setOf(
            "remix", "clip", "save", "comments", "top comments", "live chat"
        )

        fun traverse(node: AccessibilityNodeInfo?, depth: Int, insideWatchPanel: Boolean, insidePlayer: Boolean) {
            if (node == null || depth > 30) return

            val viewId = node.viewIdResourceName ?: ""
            val text = node.text?.toString()?.trim() ?: ""
            val desc = node.contentDescription?.toString()?.trim() ?: ""
            val cls = node.className?.toString() ?: ""

            val isNodeWatchPanel = insideWatchPanel ||
                viewId.contains("watch_panel", ignoreCase = true) ||
                viewId.contains("video_metadata_layout", ignoreCase = true) ||
                viewId.contains("watch_while", ignoreCase = true)

            val isNodePlayer = insidePlayer ||
                viewId.contains("player_view", ignoreCase = true) ||
                viewId.contains("watch_player", ignoreCase = true) ||
                viewId.contains("reel_player", ignoreCase = true) ||
                viewId.contains("player_overlays", ignoreCase = true)

            if (viewId.contains("watch_panel", ignoreCase = true) ||
                viewId.contains("video_metadata_layout", ignoreCase = true) ||
                viewId.contains("reel_player_page_container", ignoreCase = true)
            ) {
                hasWatchPanelView = true
            }

            if (viewId.contains("player_collapse_button", ignoreCase = true) ||
                viewId.contains("fullscreen_button", ignoreCase = true) ||
                viewId.contains("player_control_play_pause_replay_button", ignoreCase = true) ||
                viewId.contains("time_bar", ignoreCase = true) ||
                desc.equals("Minimize", ignoreCase = true) ||
                desc.equals("Enter full screen", ignoreCase = true) ||
                desc.equals("Full screen", ignoreCase = true)
            ) {
                hasPlayerControlNodes = true
            }

            // Detect YouTube Home Page top bar / filter chips (All, New to you, etc.)
            if (viewId.contains("chip_cloud", ignoreCase = true) ||
                viewId.contains("home_feed", ignoreCase = true) ||
                viewId.contains("pivot_bar", ignoreCase = true)
            ) {
                if (!hasWatchPanelView) {
                    isHomeFeedHeaderVisible = true
                }
            }

            // Detect URL bar in Chrome if user is watching a video on m.youtube.com/watch
            if (viewId.contains("url_bar", ignoreCase = true)) {
                if (text.contains("youtube.com/watch", ignoreCase = true) ||
                    text.contains("youtube.com/shorts/", ignoreCase = true) ||
                    text.contains("youtu.be/", ignoreCase = true)
                ) {
                    detectedUrl = if (text.startsWith("http")) text else "https://$text"
                    hasWatchPanelView = true
                    hasPlayerControlNodes = true
                } else if (pkg == "com.android.chrome" && text.isNotBlank()) {
                    // On m.youtube.com home page in Chrome
                    OverlayDownloadManager.onDetectedYouTubeVideo(null)
                    return
                }
            }

            // Detect Watch Page action buttons ("Subscribe", "Remix", "Clip", "Save", "Comments")
            val lowText = text.lowercase()
            val lowDesc = desc.lowercase()
            if (lowText == "subscribe" || lowText == "subscribed" ||
                lowDesc.startsWith("subscribe to") || lowDesc.startsWith("subscribed to")
            ) {
                hasSubscribeAction = true
            }
            if (watchActionLabels.contains(lowText) || watchActionLabels.any { lowDesc.startsWith(it) }) {
                watchActionButtonsCount++
            }

            // Player Timebar duration ONLY (never single thumbnail duration badges on the Home Page!)
            val isTimeBarNode = viewId.contains("time_bar", ignoreCase = true) ||
                viewId.contains("total_time", ignoreCase = true) ||
                viewId.contains("player_time", ignoreCase = true)

            if (text.contains("/") && Regex(""".*\d{1,2}:\d{2}\s*/\s*\d{1,2}:\d{2}(:\d{2})?.*""").matches(text)) {
                OverlayDownloadManager.parseYouTubeDurationSeconds(text)?.let { dur ->
                    if (dur > 0L) {
                        playerTimebarDurations.add(dur)
                        hasSlashTimebar = true
                    }
                }
            } else if (isTimeBarNode && text.isNotEmpty()) {
                OverlayDownloadManager.parseYouTubeDurationSeconds(text)?.let { dur ->
                    if (dur > 0L) {
                        playerTimebarDurations.add(dur)
                        hasSlashTimebar = true
                    }
                }
            }

            if (isTimeBarNode || desc.contains(" of ", ignoreCase = true)) {
                if (desc.contains("minutes", ignoreCase = true) || desc.contains("seconds", ignoreCase = true)) {
                    OverlayDownloadManager.parseYouTubeDurationSeconds(desc)?.let { dur ->
                        if (dur > 0L) {
                            playerTimebarDurations.add(dur)
                            hasSlashTimebar = true
                        }
                    }
                }
            }

            // Extract Video Title ONLY from Watch Panel / Player or primary watch title nodes
            if (viewId.contains("title", ignoreCase = true) &&
                !viewId.contains("channel", ignoreCase = true) &&
                text.length in 4..160 &&
                !isUiLabel(text)
            ) {
                if (isNodeWatchPanel || isNodePlayer || viewId.contains("video_title", ignoreCase = true)) {
                    if (detectedTitle == null) {
                        detectedTitle = text
                    }
                } else {
                    candidateWatchTitles.add(text)
                }
            } else if ((isNodeWatchPanel || isNodePlayer) &&
                cls.contains("TextView") &&
                text.length in 6..150 &&
                !isUiLabel(text)
            ) {
                candidateWatchTitles.add(text)
            }

            // Extract Channel / Author
            if ((viewId.contains("channel", ignoreCase = true) ||
                 viewId.contains("owner", ignoreCase = true) ||
                 viewId.contains("author", ignoreCase = true)) &&
                text.length in 2..80 &&
                !isUiLabel(text)
            ) {
                if (detectedAuthor == null) {
                    detectedAuthor = text
                }
            }

            for (i in 0 until node.childCount) {
                val child = try { node.getChild(i) } catch (_: Exception) { null }
                if (child != null) {
                    traverse(child, depth + 1, isNodeWatchPanel, isNodePlayer)
                    try { child.recycle() } catch (_: Exception) {}
                }
            }
        }

        traverse(root, 0, insideWatchPanel = false, insidePlayer = false)

        // Determine if an actual video Watch Page / Shorts Player is open and playing
        // (and NOT the YouTube Home Page or Search Feed)
        val isActivelyPlayingWatchVideo = hasSlashTimebar ||
            hasWatchPanelView ||
            (hasPlayerControlNodes && (hasSubscribeAction || watchActionButtonsCount >= 1)) ||
            (hasSubscribeAction && watchActionButtonsCount >= 1) ||
            (detectedUrl != null)

        if (!isActivelyPlayingWatchVideo || (isHomeFeedHeaderVisible && !hasWatchPanelView && !hasSlashTimebar && !hasSubscribeAction)) {
            // User is on the YouTube Home Page, Search results, or Subscriptions feed -> show App Icon!
            lastKnownWatchTitle = null
            lastKnownWatchDurationSec = null
            OverlayDownloadManager.onDetectedYouTubeVideo(null)
            return
        }

        val finalTitle = (detectedTitle ?: candidateWatchTitles.firstOrNull { !isUiLabel(it) } ?: lastKnownWatchTitle)?.trim()

        val timebarDuration = playerTimebarDurations.maxOrNull()
        if (timebarDuration != null) {
            lastKnownWatchDurationSec = timebarDuration
        }
        if (!finalTitle.isNullOrBlank()) {
            if (finalTitle != lastKnownWatchTitle && timebarDuration == null) {
                // New watch video opened whose timebar hasn't been read yet; default to valid <90m until timebar shows
                lastKnownWatchDurationSec = 240L
            }
            lastKnownWatchTitle = finalTitle
        }

        val finalDuration = timebarDuration ?: lastKnownWatchDurationSec ?: 240L

        if (!finalTitle.isNullOrBlank() && finalDuration in 1L until OverlayDownloadManager.MAX_DURATION_SECONDS) {
            val normalizedKey = (detectedUrl ?: finalTitle).lowercase().replace(Regex("[^a-z0-9]"), "").take(45)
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
        } else if (finalDuration >= OverlayDownloadManager.MAX_DURATION_SECONDS) {
            // Video is >= 90 minutes -> revert to App Icon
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
            "mixes", "podcasts", "watched", "new to you", "explore", "notifications"
        )
        if (ignoredExact.contains(low)) return true
        if (low.matches(Regex("""^[\d.,]+[km]?\s*(views|likes|subscribers|comments).*"""))) return true
        if (low.matches(Regex("""^\d+\s*(hours?|days?|weeks?|months?|years?|minutes?|seconds?)\s+ago$"""))) return true
        if (low.matches(Regex("""^\d{1,2}:\d{2}(:\d{2})?(\s*/\s*\d{1,2}:\d{2}(:\d{2})?)?$"""))) return true
        return false
    }

    override fun onInterrupt() {}
}
