package com.example

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.math.abs

/**
 * Floating Draggable Overlay Download Service:
 * - Displays the movable App Icon on screen when browsing other apps.
 * - Automatically switches to a glowing Download Icon when a valid YouTube video (< 90 min) is opened.
 * - When the user taps the Download Icon:
 *   1. Checks for duplicate music filename/title; if a match exists, shows the "2 Music Duplicate Alert" overlay dialog.
 *   2. Sends the video to the background URL Downloader WebView (pasting the link and executing the webpage's download flow).
 *   3. Disables the Download Icon for that video so it won't download twice, and re-enables automatically when a new valid video (< 90 min) is opened.
 * - Displays a foreground notification with a "Stop" button to close the overlay and return to the app.
 */
class OverlayDownloadService : Service() {

    companion object {
        const val CHANNEL_ID = "overlay_download_floating_channel"
        const val NOTIFICATION_ID = 2005
        const val ACTION_START_OVERLAY = "com.example.action.START_OVERLAY"
        const val ACTION_STOP_OVERLAY = "com.example.action.STOP_OVERLAY"
        const val ACTION_STOP_AND_OPEN_APP = "com.example.action.STOP_AND_OPEN_APP"

        fun startOverlay(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, OverlayDownloadService::class.java).apply {
                action = ACTION_START_OVERLAY
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {}
        }

        fun stopOverlay(context: Context) {
            OverlayDownloadManager.setOverlayActive(false)
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.cancel(NOTIFICATION_ID)
            } catch (_: Exception) {}
            try {
                val stopIntent = Intent(context, OverlayDownloadService::class.java).apply {
                    action = ACTION_STOP_OVERLAY
                }
                context.startService(stopIntent)
            } catch (_: Exception) {}
            try {
                context.stopService(Intent(context, OverlayDownloadService::class.java))
            } catch (_: Exception) {}
        }
    }

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private var windowManager: WindowManager? = null
    private var floatingRootView: FrameLayout? = null
    private var iconView: ImageView? = null
    private var badgeTextView: TextView? = null
    private var duplicateOverlayView: View? = null

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private var lastClipboardText: String = ""
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var audioPlaybackCallback: AudioManager.AudioPlaybackCallback? = null
    private var externalVideoCounter = 0
    private var wasExternalMediaPlaying = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_OVERLAY
        when (action) {
            ACTION_STOP_OVERLAY -> {
                OverlayDownloadManager.setOverlayActive(false)
                removeFloatingViews()
                try {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                } catch (_: Exception) {}
                try {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.cancel(NOTIFICATION_ID)
                } catch (_: Exception) {}
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_AND_OPEN_APP -> {
                OverlayDownloadManager.setOverlayActive(false)
                removeFloatingViews()
                try {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                } catch (_: Exception) {}
                try {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.cancel(NOTIFICATION_ID)
                } catch (_: Exception) {}
                stopSelf()
                val openIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                try {
                    startActivity(openIntent)
                } catch (_: Exception) {}
                return START_NOT_STICKY
            }
            else -> {
                if (!Settings.canDrawOverlays(this)) {
                    OverlayDownloadManager.setOverlayActive(false)
                    stopSelf()
                    return START_NOT_STICKY
                }
                OverlayDownloadManager.setOverlayActive(true)
                startForegroundWithNotification("Browsing mode • Play a YouTube video (<90m) to download")
                showFloatingBubble()
                observeVideoDetection()
                startClipboardYouTubeWatcher()
            }
        }
        return START_STICKY
    }

    private fun startForegroundWithNotification(statusText: String) {
        val notification = buildNotification(statusText)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {}
    }

    private fun updateNotification(statusText: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification(statusText))
        } catch (_: Exception) {}
    }

    private fun buildNotification(statusText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, OverlayDownloadService::class.java).apply {
            action = ACTION_STOP_AND_OPEN_APP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Overlay Download Running")
            .setContentText(statusText)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop",
                stopPendingIntent
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Overlay Download Controls",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows floating YouTube overlay downloader status with Stop button"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingBubble() {
        if (floatingRootView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val dp = { value: Int ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value.toFloat(),
                resources.displayMetrics
            ).toInt()
        }

        val container = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        val bubbleSize = dp(60)
        val bubbleFrame = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(bubbleSize, bubbleSize).apply {
                gravity = Gravity.CENTER
                setMargins(dp(4), dp(4), dp(4), dp(10))
            }
            background = createBubbleDrawable(isDownloadMode = false, isDisabled = false)
            elevation = dp(8).toFloat()
        }

        val icon = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(34), dp(34)).apply {
                gravity = Gravity.CENTER
            }
            setImageResource(R.mipmap.ic_launcher_round)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        bubbleFrame.addView(icon)

        val badge = TextView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            setPadding(dp(7), dp(2), dp(7), dp(2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#0F172A"))
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
            text = "APP"
            visibility = View.VISIBLE
        }

        container.addView(bubbleFrame)
        container.addView(badge)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(180)
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragged = false

        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragged = false
                    container.animate().scaleX(0.92f).scaleY(0.92f).setDuration(100).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        isDragged = true
                    }
                    val screenWidth = resources.displayMetrics.widthPixels
                    val screenHeight = resources.displayMetrics.heightPixels
                    params.x = (initialX + dx).coerceIn(0, (screenWidth - dp(68)).coerceAtLeast(0))
                    params.y = (initialY + dy).coerceIn(dp(24), (screenHeight - dp(100)).coerceAtLeast(dp(24)))
                    try {
                        wm.updateViewLayout(container, params)
                    } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    container.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    if (!isDragged) {
                        onOverlayBubbleClicked()
                    }
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(container, params)
            bubbleParams = params
            floatingRootView = container
            iconView = icon
            badgeTextView = badge
            refreshBubbleVisualState(bubbleFrame)
        } catch (_: Exception) {}
    }

    private fun createBubbleDrawable(isDownloadMode: Boolean, isDisabled: Boolean): GradientDrawable {
        val dp = { value: Int ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value.toFloat(),
                resources.displayMetrics
            ).toInt()
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            when {
                isDownloadMode && isDisabled -> {
                    colors = intArrayOf(
                        Color.parseColor("#334155"),
                        Color.parseColor("#1E293B")
                    )
                    setStroke(dp(2), Color.parseColor("#64748B"))
                }
                isDownloadMode -> {
                    colors = intArrayOf(
                        Color.parseColor("#10B981"),
                        Color.parseColor("#0284C7")
                    )
                    setStroke(dp(2), Color.parseColor("#38BDF8"))
                }
                else -> {
                    colors = intArrayOf(
                        Color.parseColor("#1E293B"),
                        Color.parseColor("#0F172A")
                    )
                    setStroke(dp(2), Color.parseColor("#38BDF8"))
                }
            }
        }
    }

    private fun observeVideoDetection() {
        serviceScope.launch {
            OverlayDownloadManager.detectedVideo.collect { video ->
                val bubbleFrame = floatingRootView?.getChildAt(0) as? FrameLayout
                if (bubbleFrame != null) {
                    refreshBubbleVisualState(bubbleFrame)
                }
                if (video != null) {
                    updateNotification("Ready (<90m): ${video.title.take(36)}")
                } else {
                    updateNotification("Overlay active • Open a YouTube video (<90m) to download")
                }
            }
        }
        serviceScope.launch {
            OverlayDownloadManager.isButtonDisabledForCurrentVideo.collect {
                val bubbleFrame = floatingRootView?.getChildAt(0) as? FrameLayout
                if (bubbleFrame != null) {
                    refreshBubbleVisualState(bubbleFrame)
                }
            }
        }
        serviceScope.launch {
            DownloadStorageManager.pendingDuplicateDownload.collect { dup ->
                if (dup != null && OverlayDownloadManager.isOverlayActive.value) {
                    val dummyExisting = DownloadedTrack(
                        id = "existing_dup",
                        title = dup.existingTitle,
                        artist = dup.artist,
                        durationSeconds = 0,
                        formattedDuration = "",
                        fileSizeBytes = 0L,
                        formattedSize = dup.existingSize,
                        localFilePath = dup.existingFilename,
                        downloadDate = System.currentTimeMillis()
                    )
                    val dummyNew = DetectedYouTubeVideo(
                        key = dup.title.lowercase(),
                        title = dup.title,
                        author = dup.artist,
                        durationSeconds = 210L,
                        formattedDuration = "< 90m",
                        videoUrl = dup.url
                    )
                    showTwoMusicDuplicateOverlayAlert(
                        existingTrack = dummyExisting,
                        newVideo = dummyNew,
                        newFilename = dup.filename,
                        onConfirmOverride = {
                            DownloadStorageManager.clearPendingDuplicate()
                            DownloadStorageManager.startDownload(
                                context = applicationContext,
                                url = dup.url,
                                filename = dup.filename,
                                title = dup.title,
                                artist = dup.artist,
                                thumbnailUrl = dup.thumbnailUrl
                            )
                            Toast.makeText(applicationContext, "📥 Downloading track again...", Toast.LENGTH_SHORT).show()
                        },
                        onCancelOverride = {
                            DownloadStorageManager.clearPendingDuplicate()
                        }
                    )
                }
            }
        }
        serviceScope.launch {
            DownloadStorageManager.activeDownloads.collect { activeMap ->
                if (!OverlayDownloadManager.isOverlayActive.value) return@collect
                val activeItem = activeMap.values.firstOrNull()
                if (activeItem != null) {
                    badgeTextView?.text = "⬇ ${activeItem.progress}%"
                    updateNotification("Downloading (${activeItem.progress}%): ${activeItem.title.take(30)}")
                } else {
                    val bubbleFrame = floatingRootView?.getChildAt(0) as? FrameLayout
                    if (bubbleFrame != null) {
                        refreshBubbleVisualState(bubbleFrame)
                    }
                }
            }
        }
    }

    /**
     * Also watches clipboard for any copied/shared YouTube video link while in YouTube app,
     * verifying its duration (< 90 min) automatically so the overlay works on every device even if
     * Accessibility isn't toggled yet.
     */
    private fun startClipboardYouTubeWatcher() {
        serviceScope.launch(Dispatchers.IO) {
            while (isActive && OverlayDownloadManager.isOverlayActive.value) {
                try {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
                    if (clip.isNotBlank() && clip != lastClipboardText) {
                        lastClipboardText = clip
                        val ytId = extractYouTubeVideoId(clip)
                        if (ytId != null) {
                            verifyYouTubeLinkForOverlay("https://www.youtube.com/watch?v=$ytId", ytId)
                        }
                    }
                } catch (_: Exception) {}
                delay(1800)
            }
        }
    }

    private suspend fun verifyYouTubeLinkForOverlay(url: String, videoId: String) {
        try {
            val req = Request.Builder()
                .url("https://aichatbot12321-transaltor.hf.space/api/youtube-info?url=${URLEncoder.encode(url, "UTF-8")}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: return
                val json = JSONObject(body)
                val title = json.optString("title", "").trim()
                val author = json.optString("author", "YouTube").trim()
                val durationSec = json.optLong("durationSeconds", 240L).let { if (it <= 0L) 240L else it }
                if (title.isNotBlank() && durationSec < OverlayDownloadManager.MAX_DURATION_SECONDS) {
                    OverlayDownloadManager.onDetectedYouTubeVideo(
                        DetectedYouTubeVideo(
                            key = videoId,
                            title = title,
                            author = author,
                            durationSeconds = durationSec,
                            formattedDuration = OverlayDownloadManager.formatDuration(durationSec),
                            videoUrl = url
                        )
                    )
                }
            }
        } catch (_: Exception) {}
    }

    private fun extractYouTubeVideoId(text: String): String? {
        val pattern = Pattern.compile(
            "(?:youtube\\.com/(?:watch\\?v=|shorts/|live/)|youtu\\.be/)([A-Za-z0-9_-]{11})",
            Pattern.CASE_INSENSITIVE
        )
        val matcher = pattern.matcher(text)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun refreshBubbleVisualState(bubbleFrame: FrameLayout) {
        val video = OverlayDownloadManager.detectedVideo.value
        val isDisabled = OverlayDownloadManager.isButtonDisabledForCurrentVideo.value
        val isDownloadMode = video != null && video.durationSeconds in 1L until OverlayDownloadManager.MAX_DURATION_SECONDS

        bubbleFrame.background = createBubbleDrawable(isDownloadMode, isDisabled)
        if (isDownloadMode) {
            iconView?.setImageResource(android.R.drawable.stat_sys_download)
            iconView?.setColorFilter(if (isDisabled) Color.parseColor("#94A3B8") else Color.WHITE)
            badgeTextView?.text = if (isDisabled) "DONE ✓" else "⬇ ${video!!.formattedDuration}"
        } else {
            iconView?.clearColorFilter()
            iconView?.setImageResource(R.mipmap.ic_launcher_round)
            badgeTextView?.text = "APP"
        }
    }

    private fun onOverlayBubbleClicked() {
        serviceScope.launch {
            // Briefly grant window focus to read clipboard on Android 10+ in case user copied a YouTube link
            val clipUrl = readClipboardWithTemporaryFocus()
            if (!clipUrl.isNullOrBlank()) {
                val ytId = extractYouTubeVideoId(clipUrl)
                if (ytId != null) {
                    withContext(Dispatchers.IO) {
                        verifyYouTubeLinkForOverlay("https://www.youtube.com/watch?v=$ytId", ytId)
                    }
                }
            }

            val video = OverlayDownloadManager.detectedVideo.value
            val isDisabled = OverlayDownloadManager.isButtonDisabledForCurrentVideo.value

            if (video == null) {
                Toast.makeText(
                    this@OverlayDownloadService,
                    "Open a valid YouTube video (< 90 min) to download!",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            if (video.durationSeconds >= OverlayDownloadManager.MAX_DURATION_SECONDS) {
                Toast.makeText(
                    this@OverlayDownloadService,
                    "Video is 90+ minutes. Only videos under 90 minutes can be downloaded.",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            if (isDisabled) {
                Toast.makeText(
                    this@OverlayDownloadService,
                    "This video is already downloading/downloaded. Open a new video to download again!",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            // Check if file name or title matches an existing track in database or disk (2 Music Alert!)
            val cleanTitle = video.title.trim()
            val expectedFilename = "${cleanTitle.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim()}.mp3"

            val matchedTrack = withContext(Dispatchers.IO) {
                try {
                    val db = AppDatabase.getDatabase(applicationContext)
                    val all = db.trackDao().getAllTracks()
                    all.firstOrNull {
                        it.title.equals(cleanTitle, ignoreCase = true) ||
                            File(it.localFilePath).name.equals(expectedFilename, ignoreCase = true)
                    }
                } catch (_: Exception) {
                    null
                }
            }

            if (matchedTrack != null) {
                showTwoMusicDuplicateOverlayAlert(
                    existingTrack = matchedTrack,
                    newVideo = video,
                    newFilename = expectedFilename
                )
            } else {
                triggerBackgroundOverlayDownload(video)
            }
        }
    }

    private suspend fun readClipboardWithTemporaryFocus(): String? {
        val root = floatingRootView ?: return null
        val wm = windowManager ?: return null
        val params = bubbleParams ?: return null
        return try {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            wm.updateViewLayout(root, params)
            delay(90)
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val text = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            wm.updateViewLayout(root, params)
            text
        } catch (_: Exception) {
            try {
                params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                wm.updateViewLayout(root, params)
            } catch (_: Exception) {}
            null
        }
    }

    private fun triggerBackgroundOverlayDownload(video: DetectedYouTubeVideo) {
        val method = AudioSettingsManager.overlayDownloadMethod.value
        if (method == AudioSettingsManager.OverlayDownloadMethod.YT_DLP) {
            OverlayDownloadManager.markCurrentVideoAsDownloaded(video.key)
            DownloadStorageManager.startYtDlpOverlayDownload(applicationContext, video)
            val bubbleFrame = floatingRootView?.getChildAt(0) as? FrameLayout
            if (bubbleFrame != null) {
                refreshBubbleVisualState(bubbleFrame)
            }
            updateNotification("⚡ YT-DLP Downloading: ${video.title.take(32)}")
            Toast.makeText(
                this,
                "⚡ [YT-DLP] Downloading .m4a → .mp3: ${video.title}",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            OverlayDownloadManager.requestOverlayDownload(video)
            val bubbleFrame = floatingRootView?.getChildAt(0) as? FrameLayout
            if (bubbleFrame != null) {
                refreshBubbleVisualState(bubbleFrame)
            }
            updateNotification("🌐 Website Downloading: ${video.title.take(32)}")
            Toast.makeText(
                this,
                "🌐 [Website] Downloading via URL Downloader: ${video.title}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * Shows an overlay alert comparing the 2 musics when the file name/title matches an existing song.
     */
    private fun showTwoMusicDuplicateOverlayAlert(
        existingTrack: DownloadedTrack,
        newVideo: DetectedYouTubeVideo,
        newFilename: String,
        onConfirmOverride: (() -> Unit)? = null,
        onCancelOverride: (() -> Unit)? = null
    ) {
        removeDuplicateOverlayAlert()
        val wm = windowManager ?: return
        val dp = { value: Int ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value.toFloat(),
                resources.displayMetrics
            ).toInt()
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#0F172A"))
                setStroke(dp(2), Color.parseColor("#38BDF8"))
            }
        }

        val titleView = TextView(this).apply {
            text = "⚠️ Duplicate Music Detected (2 Musics Match)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        card.addView(titleView)

        val infoView = TextView(this).apply {
            setPadding(0, dp(10), 0, dp(14))
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            text = "1️⃣ Existing Music in Library:\n" +
                "• Title: ${existingTrack.title}\n" +
                "• File: ${File(existingTrack.localFilePath).name} (${existingTrack.formattedSize})\n\n" +
                "2️⃣ New YouTube Music to Download:\n" +
                "• Title: ${newVideo.title}\n" +
                "• File: $newFilename (${newVideo.formattedDuration})"
        }
        card.addView(infoView)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        val cancelBtn = TextView(this).apply {
            text = "Cancel"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener {
                OverlayDownloadManager.markCurrentVideoAsDownloaded(newVideo.key)
                removeDuplicateOverlayAlert()
                onCancelOverride?.invoke()
            }
        }

        val downloadAgainBtn = TextView(this).apply {
            text = "Download Again"
            setTextColor(Color.parseColor("#090D16"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#38BDF8"))
            }
            setOnClickListener {
                removeDuplicateOverlayAlert()
                if (onConfirmOverride != null) {
                    onConfirmOverride.invoke()
                } else {
                    triggerBackgroundOverlayDownload(newVideo)
                }
            }
        }

        btnRow.addView(cancelBtn)
        btnRow.addView(downloadAgainBtn)
        card.addView(btnRow)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.88).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            wm.addView(card, params)
            duplicateOverlayView = card
        } catch (_: Exception) {}
    }

    private fun removeDuplicateOverlayAlert() {
        duplicateOverlayView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {}
        }
        duplicateOverlayView = null
    }

    private fun removeFloatingViews() {
        removeDuplicateOverlayAlert()
        floatingRootView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {}
        }
        floatingRootView = null
        iconView = null
        badgeTextView = null
    }

    override fun onDestroy() {
        OverlayDownloadManager.setOverlayActive(false)
        removeFloatingViews()
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
