package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.widget.Toast

class WebAppInterface(
    private val context: Context,
    private val onPlaybackChange: (isPlaying: Boolean, title: String, author: String) -> Unit,
    private val onDownloadTriggered: (title: String) -> Unit = {}
) {
    companion object {
        var currentVideoTitle: String? = null
        var currentVideoAuthor: String? = null
        var currentVideoThumb: String? = null

        fun isGenericDownloadName(name: String?): Boolean {
            if (name.isNullOrBlank()) return true
            val lower = name.lowercase().trim()
            val withoutExt = lower.removeSuffix(".mp3").removeSuffix(".m4a").removeSuffix(".bin").trim()
            return withoutExt == "download-media" ||
                   withoutExt == "download_media" ||
                   withoutExt == "download" ||
                   withoutExt == "downloadfile" ||
                   withoutExt == "downloaded_audio" ||
                   withoutExt == "audio" ||
                   withoutExt == "media" ||
                   withoutExt == "track" ||
                   withoutExt == "fetching info..." ||
                   withoutExt == "fetching info" ||
                   withoutExt == "loading info..." ||
                   withoutExt == "loading info" ||
                   withoutExt == "loading..." ||
                   withoutExt == "loading" ||
                   withoutExt == "streaming audio" ||
                   withoutExt == "youtube audio" ||
                   withoutExt == "video name" ||
                   withoutExt == "youtube_audio" ||
                   withoutExt == "ai downloader - music" ||
                   withoutExt == "ai downloader" ||
                   withoutExt == "ai pro downloader" ||
                   withoutExt == "music downloader & player" ||
                   withoutExt == "music downloader and player" ||
                   withoutExt == "music player" ||
                   withoutExt == "ai music player" ||
                   withoutExt == "downloader" ||
                   withoutExt.contains("ai downloader") ||
                   withoutExt.startsWith("download-media") ||
                   withoutExt.startsWith("download_media") ||
                   withoutExt.startsWith("track_") ||
                   withoutExt.startsWith("downloaded_audio_") ||
                   withoutExt == "undefined" ||
                   withoutExt == "null"
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun updateCurrentVideoMeta(title: String?, author: String?, thumb: String?) {
        var updated = false
        if (!title.isNullOrBlank() && !isGenericDownloadName(title) && title != "Streaming Audio") {
            currentVideoTitle = title.trim()
            updated = true
        }
        if (!author.isNullOrBlank() && author != "Artist" && author != "Publisher" && !author.contains("AI Downloader", ignoreCase = true) && !author.contains("AI Pro", ignoreCase = true)) {
            currentVideoAuthor = author.trim()
            updated = true
        }
        if (!thumb.isNullOrBlank()) {
            currentVideoThumb = thumb.trim()
            updated = true
        }

        if (updated && BackgroundAudioService.isPlayingState.value) {
            val cleanTitle = currentVideoTitle ?: "Playing Audio"
            val cleanAuthor = currentVideoAuthor ?: "Music Player"
            val cleanThumb = currentVideoThumb ?: ""
            BackgroundAudioService.updateTrackInfo(context, cleanTitle, cleanAuthor, cleanThumb)
            mainHandler.post {
                onPlaybackChange(true, cleanTitle, cleanAuthor)
            }
        }
    }

    @JavascriptInterface
    fun onPlaybackStarted(title: String?, author: String?, thumbUrl: String?) {
        if (!title.isNullOrBlank() && !isGenericDownloadName(title) && title != "Streaming Audio") {
            currentVideoTitle = title.trim()
        }
        if (!author.isNullOrBlank() && author != "Artist" && author != "Publisher" && !author.contains("AI Downloader", ignoreCase = true) && !author.contains("AI Pro", ignoreCase = true)) {
            currentVideoAuthor = author.trim()
        }
        if (!thumbUrl.isNullOrBlank()) {
            currentVideoThumb = thumbUrl.trim()
        }

        val cleanTitle = if (!currentVideoTitle.isNullOrBlank() && !isGenericDownloadName(currentVideoTitle)) {
            currentVideoTitle!!
        } else if (!title.isNullOrBlank() && !isGenericDownloadName(title)) {
            title.trim()
        } else if (!currentVideoAuthor.isNullOrBlank() && !currentVideoAuthor!!.contains("AI Downloader", ignoreCase = true) && !currentVideoAuthor!!.contains("AI Pro", ignoreCase = true)) {
            "${currentVideoAuthor} - Music"
        } else {
            "Playing Music"
        }

        val cleanAuthor = currentVideoAuthor ?: author?.takeIf { it.isNotBlank() && it != "Artist" && !it.contains("AI Downloader", ignoreCase = true) && !it.contains("AI Pro", ignoreCase = true) } ?: "Music Downloader"
        val cleanThumb = currentVideoThumb ?: thumbUrl ?: ""

        BackgroundAudioService.startWebAudio(context, cleanTitle, cleanAuthor, cleanThumb)
        mainHandler.post {
            onPlaybackChange(true, cleanTitle, cleanAuthor)
        }
    }

    @JavascriptInterface
    fun onPlaybackPaused() {
        val intent = android.content.Intent(context, BackgroundAudioService::class.java).apply {
            action = BackgroundAudioService.ACTION_PAUSE
        }
        context.startService(intent)
        mainHandler.post {
            onPlaybackChange(false, "", "")
        }
    }

    @JavascriptInterface
    fun onPlaybackStopped() {
        BackgroundAudioService.stopAudioService(context)
        mainHandler.post {
            onPlaybackChange(false, "", "")
        }
    }

    @JavascriptInterface
    fun showToast(message: String?) {
        if (!message.isNullOrBlank()) {
            mainHandler.post {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    @JavascriptInterface
    fun copyToClipboard(text: String?) {
        if (!text.isNullOrBlank()) {
            mainHandler.post {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Music Downloader", text)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @JavascriptInterface
    fun setWebDownloadInProgress(active: Boolean) {
        DownloadStorageManager.setWebDownloadInProgress(active)
    }

    @JavascriptInterface
    fun downloadMedia(url: String?, filename: String?) {
        if (url.isNullOrBlank()) return

        val cleanVideoTitle = when {
            !currentVideoTitle.isNullOrBlank() && !isGenericDownloadName(currentVideoTitle) -> currentVideoTitle!!.trim()
            !filename.isNullOrBlank() && !isGenericDownloadName(filename) -> filename.removeSuffix(".mp3").replace("_", " ").trim()
            else -> "Downloaded Song"
        }

        val cleanAuthor = currentVideoAuthor ?: "Music Downloader"
        val cleanThumb = currentVideoThumb
        val safeFilename = "${cleanVideoTitle.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim()}.mp3"

        DownloadStorageManager.startDownloadWithDuplicateCheck(
            context = context,
            url = url,
            filename = safeFilename,
            title = cleanVideoTitle,
            artist = cleanAuthor,
            thumbnailUrl = cleanThumb,
            onStarted = { name ->
                Toast.makeText(context, "📥 Downloading: $name", Toast.LENGTH_SHORT).show()
                mainHandler.post {
                    onDownloadTriggered(name)
                }
            }
        )
    }

    @JavascriptInterface
    fun downloadMediaWithMeta(url: String?, filename: String?, title: String?, artist: String?, thumbUrl: String?) {
        if (url.isNullOrBlank()) return

        if (!title.isNullOrBlank() && !isGenericDownloadName(title)) {
            currentVideoTitle = title.trim()
        }
        if (!artist.isNullOrBlank()) {
            currentVideoAuthor = artist.trim()
        }
        if (!thumbUrl.isNullOrBlank()) {
            currentVideoThumb = thumbUrl.trim()
        }

        val cleanVideoTitle = when {
            !title.isNullOrBlank() && !isGenericDownloadName(title) -> title.trim()
            !currentVideoTitle.isNullOrBlank() && !isGenericDownloadName(currentVideoTitle) -> currentVideoTitle!!.trim()
            !filename.isNullOrBlank() && !isGenericDownloadName(filename) -> filename.removeSuffix(".mp3").replace("_", " ").trim()
            else -> "Downloaded Song"
        }

        val cleanArtist = when {
            !artist.isNullOrBlank() -> artist.trim()
            !currentVideoAuthor.isNullOrBlank() -> currentVideoAuthor!!.trim()
            else -> "Music Downloader"
        }

        val cleanThumb = thumbUrl?.takeIf { it.isNotBlank() } ?: currentVideoThumb
        val safeFilename = "${cleanVideoTitle.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim()}.mp3"

        DownloadStorageManager.startDownloadWithDuplicateCheck(
            context = context,
            url = url,
            filename = safeFilename,
            title = cleanVideoTitle,
            artist = cleanArtist,
            thumbnailUrl = cleanThumb,
            onStarted = { name ->
                Toast.makeText(context, "📥 Downloading: $name", Toast.LENGTH_SHORT).show()
                mainHandler.post {
                    onDownloadTriggered(name)
                }
            }
        )
    }
}
