package com.example

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * AccessibilityService that inspects the active YouTube / YouTube Music / ReVanced / Browser window
 * when Overlay Download is running.
 *
 * Strictly distinguishes between the YouTube Home Page / Feeds (shows App Icon)
 * vs an actively playing video Watch Page (< 90 minutes, shows Download Icon).
 */
class YouTubeDetectorAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instance: YouTubeDetectorAccessibilityService? = null

        fun requestImmediateScan() {
            try {
                instance?.scanCurrentWindows()
            } catch (_: Exception) {}
        }
    }

    private var lastKnownWatchTitle: String? = null
    private var lastKnownWatchAuthor: String? = null
    private var lastKnownWatchDurationSec: Long? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun isStrictYouTubePackage(pkg: String): Boolean {
        val low = pkg.lowercase()
        // Privacy rule: ONLY inspect when YouTube (or YouTube Music / Vanced / ReVanced) is the active app!
        return low.contains("youtube") ||
            low.contains("vanced") ||
            low.contains("revanced") ||
            low.contains("newpipe") ||
            low.contains("libretube")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        instance = this
        if (!OverlayDownloadManager.isOverlayActive.value) return
        val pkg = event?.packageName?.toString() ?: ""
        if (pkg == packageName) return

        scanCurrentWindows(pkg)
    }

    fun scanCurrentWindows(eventPkg: String = "") {
        if (!OverlayDownloadManager.isOverlayActive.value) return
        try {
            val activeRoot = rootInActiveWindow
            if (activeRoot != null) {
                val rootPkg = activeRoot.packageName?.toString() ?: eventPkg
                if (rootPkg != packageName) {
                    if (isStrictYouTubePackage(rootPkg)) {
                        inspectYouTubeWindow(activeRoot, rootPkg)
                        try { activeRoot.recycle() } catch (_: Exception) {}
                        return
                    } else if (rootPkg.isNotBlank() && !rootPkg.contains("systemui", ignoreCase = true)) {
                        // Privacy: User switched to a non-YouTube app -> clear detection and do NOT inspect
                        lastKnownWatchTitle = null
                        lastKnownWatchAuthor = null
                        lastKnownWatchDurationSec = null
                        OverlayDownloadManager.onDetectedYouTubeVideo(null)
                        try { activeRoot.recycle() } catch (_: Exception) {}
                        return
                    }
                }
                try { activeRoot.recycle() } catch (_: Exception) {}
            }

            // Fallback: check interactive windows in case our floating overlay window is on top of YouTube
            val winList = try { windows } catch (_: Exception) { null }
            if (winList != null) {
                var foundYouTubeWindow = false
                for (win in winList) {
                    val wRoot = try { win.root } catch (_: Exception) { null } ?: continue
                    val wPkg = wRoot.packageName?.toString() ?: ""
                    if (wPkg != packageName && isStrictYouTubePackage(wPkg)) {
                        foundYouTubeWindow = true
                        inspectYouTubeWindow(wRoot, wPkg)
                        try { wRoot.recycle() } catch (_: Exception) {}
                        break
                    }
                    try { wRoot.recycle() } catch (_: Exception) {}
                }
                if (!foundYouTubeWindow && eventPkg.isNotBlank() && !isStrictYouTubePackage(eventPkg) && !eventPkg.contains("systemui", ignoreCase = true)) {
                    lastKnownWatchTitle = null
                    lastKnownWatchAuthor = null
                    lastKnownWatchDurationSec = null
                    OverlayDownloadManager.onDetectedYouTubeVideo(null)
                }
            }
        } catch (_: Exception) {}
    }

    private fun inspectYouTubeWindow(root: AccessibilityNodeInfo, pkg: String) {
        var detectedTitle: String? = null
        var detectedAuthor: String? = null
        var detectedUrl: String? = null

        var hasWatchPanelView = false
        var hasPlayerControlNodes = false
        var hasSlashTimebar = false
        var hasSubscribeAction = false
        var hasCommentsSection = false
        var hasFullscreenOrMinimizeControl = false
        var watchActionButtonsCount = 0
        var isHomeFeedFilterChipsVisible = false
        var isBottomNavBarVisible = false

        val candidateWatchTitles = mutableListOf<String>()
        val allVisibleCandidateTitles = mutableListOf<String>()
        val playerTimebarDurations = mutableListOf<Long>()

        val watchActionLabels = setOf(
            "remix", "clip", "save", "comments", "top comments", "live chat", "dislike", "like this"
        )
        val homeFilterChipLabels = setOf(
            "all", "new to you", "gaming", "mixes", "music", "live", "podcasts", "recently uploaded", "watched"
        )
        var homeChipMatchCount = 0

        fun traverse(node: AccessibilityNodeInfo?, depth: Int, insideWatchPanel: Boolean, insidePlayer: Boolean) {
            if (node == null || depth > 38) return

            val viewId = node.viewIdResourceName ?: ""
            val text = OverlayDownloadManager.decodeCleanText(node.text?.toString())
            val desc = OverlayDownloadManager.decodeCleanText(node.contentDescription?.toString())
            val cls = node.className?.toString() ?: ""
            val lowText = text.lowercase()
            val lowDesc = desc.lowercase()

            val isNodeWatchPanel = insideWatchPanel ||
                viewId.contains("watch_panel", ignoreCase = true) ||
                viewId.contains("watch_list", ignoreCase = true) ||
                viewId.contains("video_metadata", ignoreCase = true) ||
                viewId.contains("watch_while", ignoreCase = true) ||
                viewId.contains("engagement_panel", ignoreCase = true) ||
                viewId.contains("slim_metadata", ignoreCase = true) ||
                viewId.contains("slim_owner", ignoreCase = true)

            val isNodePlayer = insidePlayer ||
                viewId.contains("player_view", ignoreCase = true) ||
                viewId.contains("watch_player", ignoreCase = true) ||
                viewId.contains("reel_player", ignoreCase = true) ||
                viewId.contains("player_overlays", ignoreCase = true) ||
                viewId.contains("controls_layout", ignoreCase = true)

            if (viewId.contains("watch_panel", ignoreCase = true) ||
                viewId.contains("watch_list", ignoreCase = true) ||
                viewId.contains("video_metadata", ignoreCase = true) ||
                viewId.contains("reel_player_page_container", ignoreCase = true) ||
                viewId.contains("slim_metadata", ignoreCase = true) ||
                viewId.contains("comments_entry_point", ignoreCase = true) ||
                viewId.contains("watch_player", ignoreCase = true)
            ) {
                hasWatchPanelView = true
            }

            if (viewId.contains("player_collapse_button", ignoreCase = true) ||
                viewId.contains("fullscreen_button", ignoreCase = true) ||
                viewId.contains("player_control_play_pause_replay_button", ignoreCase = true) ||
                viewId.contains("player_control", ignoreCase = true) ||
                viewId.contains("autoplay", ignoreCase = true) ||
                viewId.contains("time_bar", ignoreCase = true) ||
                lowDesc == "minimize" ||
                lowDesc == "collapse" ||
                lowDesc == "close video player" ||
                lowDesc.contains("enter full screen") ||
                lowDesc.contains("exit full screen") ||
                lowDesc == "full screen" ||
                lowDesc == "video player" ||
                lowDesc == "hide controls" ||
                lowDesc == "pause video" ||
                lowDesc == "play video"
            ) {
                hasPlayerControlNodes = true
            }

            if (viewId.contains("player_collapse_button", ignoreCase = true) ||
                viewId.contains("fullscreen_button", ignoreCase = true) ||
                lowDesc == "minimize" ||
                lowDesc.contains("enter full screen") ||
                lowDesc.contains("exit full screen") ||
                lowDesc == "full screen"
            ) {
                hasFullscreenOrMinimizeControl = true
            }

            // Detect YouTube Home Page top filter chips ("All", "New to you", "Gaming", "Mixes")
            if (viewId.contains("chip_cloud", ignoreCase = true)) {
                isHomeFeedFilterChipsVisible = true
            }
            if (homeFilterChipLabels.contains(lowText)) {
                homeChipMatchCount++
            }
            if (viewId.contains("pivot_bar", ignoreCase = true) ||
                lowDesc == "subscriptions" ||
                (lowText == "subscriptions" && cls.contains("TextView"))
            ) {
                isBottomNavBarVisible = true
            }

            // Detect Watch Page action buttons ("Subscribe", "Remix", "Clip", "Save", "Comments")
            if (lowText == "subscribe" || lowText == "subscribed" ||
                lowDesc.startsWith("subscribe to") || lowDesc.startsWith("subscribed to") ||
                viewId.contains("subscribe_button", ignoreCase = true)
            ) {
                hasSubscribeAction = true
            }
            if (lowText.startsWith("comments") || lowDesc.startsWith("comments") ||
                lowText.contains("add a comment") || lowDesc.contains("add a comment")
            ) {
                hasCommentsSection = true
            }
            if (watchActionLabels.contains(lowText) || watchActionLabels.any { lowDesc.startsWith(it) }) {
                watchActionButtonsCount++
            }

            // Player Timebar duration (never single thumbnail duration badges on the Home Page!)
            val isTimeBarNode = viewId.contains("time_bar", ignoreCase = true) ||
                viewId.contains("total_time", ignoreCase = true) ||
                viewId.contains("player_time", ignoreCase = true) ||
                viewId.contains("time_bar_total_time", ignoreCase = true)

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

            // Extract Video Title from Watch Panel, Player, or general Litho text/contentDescription
            if (viewId.contains("title", ignoreCase = true) &&
                !viewId.contains("channel", ignoreCase = true) &&
                text.length in 4..180 &&
                !isUiLabel(text)
            ) {
                if (isNodeWatchPanel || isNodePlayer || viewId.contains("video_title", ignoreCase = true) || viewId.contains("player_video_title", ignoreCase = true)) {
                    if (detectedTitle == null) {
                        detectedTitle = text
                    }
                } else {
                    candidateWatchTitles.add(text)
                }
            }

            if (text.length in 5..160 && !isUiLabel(text)) {
                if (isNodeWatchPanel || isNodePlayer) {
                    candidateWatchTitles.add(text)
                } else {
                    allVisibleCandidateTitles.add(text)
                }
            }

            // Modern YouTube uses Litho views where video title & metadata are inside contentDescription!
            if (desc.length in 8..240 && !isUiLabel(desc)) {
                val cleanedDescTitle = cleanTitleFromContentDescription(desc)
                if (cleanedDescTitle.length in 5..160 && !isUiLabel(cleanedDescTitle)) {
                    if (isNodeWatchPanel || isNodePlayer) {
                        candidateWatchTitles.add(cleanedDescTitle)
                    } else {
                        allVisibleCandidateTitles.add(cleanedDescTitle)
                    }
                }
            }

            // Extract Channel / Author
            if ((viewId.contains("channel", ignoreCase = true) ||
                 viewId.contains("owner", ignoreCase = true) ||
                 viewId.contains("author", ignoreCase = true) ||
                 viewId.contains("subtitle", ignoreCase = true)) &&
                text.length in 2..80 &&
                !isUiLabel(text)
            ) {
                if (detectedAuthor == null) {
                    detectedAuthor = text
                }
            } else if (lowDesc.startsWith("subscribe to ") && desc.length > 14) {
                val extractedChannel = desc.substring(13).substringBefore(".").trim()
                if (extractedChannel.length in 2..80 && detectedAuthor == null) {
                    detectedAuthor = extractedChannel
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

        if (homeChipMatchCount >= 3) {
            isHomeFeedFilterChipsVisible = true
        }

        // Determine if an actual video Watch Page / Shorts Player is open and playing:
        // Note: on the full Watch Page in YouTube, the bottom navigation bar (Home, Shorts, Subscriptions, You) is covered by the Watch Panel.
        val hasStrongWatchSignals = hasSlashTimebar ||
            hasWatchPanelView ||
            hasFullscreenOrMinimizeControl ||
            hasCommentsSection ||
            hasSubscribeAction ||
            hasPlayerControlNodes ||
            (watchActionButtonsCount >= 1) ||
            (!isBottomNavBarVisible && !isHomeFeedFilterChipsVisible && (candidateWatchTitles.isNotEmpty() || allVisibleCandidateTitles.isNotEmpty()))

        val isLikelyOnHomeFeed = (isHomeFeedFilterChipsVisible || isBottomNavBarVisible) &&
            !hasWatchPanelView &&
            !hasSlashTimebar &&
            !hasFullscreenOrMinimizeControl &&
            !hasCommentsSection &&
            !hasSubscribeAction &&
            !hasPlayerControlNodes

        if (!hasStrongWatchSignals || isLikelyOnHomeFeed) {
            // User is on the YouTube Home Page, Search results, or Subscriptions feed -> show App Icon!
            lastKnownWatchTitle = null
            lastKnownWatchAuthor = null
            lastKnownWatchDurationSec = null
            OverlayDownloadManager.onDetectedYouTubeVideo(null)
            return
        }

        val finalTitle = OverlayDownloadManager.decodeCleanText(
            detectedTitle
                ?: candidateWatchTitles.firstOrNull { !isUiLabel(it) }
                ?: allVisibleCandidateTitles.firstOrNull { !isUiLabel(it) }
                ?: lastKnownWatchTitle
        )

        val finalAuthor = OverlayDownloadManager.decodeCleanText(
            detectedAuthor ?: lastKnownWatchAuthor ?: "YouTube"
        ).ifBlank { "YouTube" }

        val timebarDuration = playerTimebarDurations.maxOrNull()
        if (timebarDuration != null) {
            lastKnownWatchDurationSec = timebarDuration
        }
        if (finalTitle.isNotBlank()) {
            if (finalTitle != lastKnownWatchTitle && timebarDuration == null) {
                lastKnownWatchDurationSec = 240L
            }
            lastKnownWatchTitle = finalTitle
            lastKnownWatchAuthor = finalAuthor
        }

        val finalDuration = timebarDuration ?: lastKnownWatchDurationSec ?: 240L

        if (finalTitle.isNotBlank() && finalDuration in 1L until OverlayDownloadManager.MAX_DURATION_SECONDS) {
            val normalizedKey = (detectedUrl ?: finalTitle).lowercase().replace(Regex("[^a-z0-9]"), "").take(45)
            if (normalizedKey.isNotBlank()) {
                OverlayDownloadManager.onDetectedYouTubeVideo(
                    DetectedYouTubeVideo(
                        key = normalizedKey,
                        title = finalTitle,
                        author = finalAuthor,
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

    private fun cleanTitleFromContentDescription(desc: String): String {
        var s = desc.trim()
        // Strip accessibility suffixes like " - 3 minutes, 45 seconds - Go to channel - ..."
        val splitIndex = Regex("""\s+-\s+\d+\s+(hours?|minutes?|seconds?)|•|\s+by\s+|\s+\d+[KMB]?\s+views""", RegexOption.IGNORE_CASE)
            .find(s)?.range?.first
        if (splitIndex != null && splitIndex >= 5) {
            s = s.substring(0, splitIndex).trim()
        }
        return s.removeSuffix(",").removeSuffix("-").trim()
    }

    private fun isUiLabel(s: String): Boolean {
        val low = s.lowercase().trim()
        if (low.length < 4) return true
        val ignoredExact = setOf(
            "home", "shorts", "subscriptions", "library", "you", "trending",
            "search", "share", "remix", "download", "clip", "save", "report",
            "subscribe", "subscribed", "comments", "top comments", "newest first",
            "up next", "autoplay", "youtube", "all", "music", "gaming", "live",
            "mixes", "podcasts", "watched", "new to you", "explore", "notifications",
            "minimize", "full screen", "enter full screen", "exit full screen",
            "play video", "pause video", "hide controls", "show controls", "video player",
            "more actions", "action menu", "cast", "captions", "settings", "add a comment...",
            "add a comment", "live chat", "shop", "thanks", "stop", "cancel"
        )
        if (ignoredExact.contains(low)) return true
        if (low.startsWith("subscribe to ") || low.startsWith("subscribed to ")) return true
        if (low.matches(Regex("""^[\d.,]+[kmb]?\s*(views|likes|subscribers|comments).*"""))) return true
        if (low.matches(Regex("""^\d+\s*(hours?|days?|weeks?|months?|years?|minutes?|seconds?)\s+ago$"""))) return true
        if (low.matches(Regex("""^\d{1,2}:\d{2}(:\d{2})?(\s*/\s*\d{1,2}:\d{2}(:\d{2})?)?$"""))) return true
        return false
    }

    override fun onInterrupt() {}
}
