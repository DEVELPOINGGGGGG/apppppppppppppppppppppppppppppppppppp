package com.example

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.content.ClipboardManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import java.util.regex.Pattern

class MainActivity : ComponentActivity(), BackgroundAudioService.PlaybackControlListener {

    companion object {
        const val TARGET_URL = "https://aichatbot12321-transaltor.hf.space/downloader.html"
    }

    private var webView: PersistentAudioWebView? = null
    private var pendingSharedUrl by mutableStateOf<String?>(null)

    private val downloadsViewModel: DownloadsViewModel by viewModels {
        val db = AppDatabase.getDatabase(applicationContext)
        DownloadsViewModelFactory(db.trackDao(), applicationContext)
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            Toast.makeText(this, "Notification permission needed for system media controls", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Soft keyboard auto-resizes layout and pops up upon input field tap
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        // Request notification permission on Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        AudioSettingsManager.init(applicationContext)
        BackgroundAudioService.setPlaybackListener(this)
        handleIncomingIntent(intent)

        lifecycleScope.launch {
            if (AppUpdateManager.isOnline(applicationContext)) {
                AppUpdateManager.checkForUpdates(applicationContext, isManual = false)
            }
        }

        // Observe overlay download requests in lifecycleScope so it runs even when Activity is in background
        lifecycleScope.launch {
            OverlayDownloadManager.pendingOverlayDownloadRequest.collect { req ->
                if (req != null && webView != null) {
                    triggerOverlayVideoDownloadInWebView(req)
                    OverlayDownloadManager.consumeOverlayDownloadRequest()
                }
            }
        }

        setContent {
            MyApplicationTheme {
                MainAppScreen(
                    pendingUrl = pendingSharedUrl,
                    downloadsViewModel = downloadsViewModel,
                    onUrlInjected = { pendingSharedUrl = null },
                    onWebViewCreated = { wv -> webView = wv }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (System.currentTimeMillis() - OverlayDownloadManager.lastOverlayStartedAtMs > 600L) {
            OverlayDownloadService.stopOverlay(this)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && System.currentTimeMillis() - OverlayDownloadManager.lastOverlayStartedAtMs > 600L) {
            OverlayDownloadService.stopOverlay(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        val action = intent.action
        val type = intent.type

        if (Intent.ACTION_SEND == action && type != null) {
            if ("text/plain" == type) {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!sharedText.isNullOrBlank()) {
                    val extractedUrl = extractUrlFromText(sharedText)
                    pendingSharedUrl = extractedUrl ?: sharedText.trim()
                    injectUrlIntoWebView(pendingSharedUrl ?: "")
                }
            }
        }
    }

    private fun extractUrlFromText(text: String): String? {
        val urlPattern = Pattern.compile(
            "(https?://[\\w\\d:#@%/;$()~_?\\+-=\\\\\\.&]+)",
            Pattern.CASE_INSENSITIVE
        )
        val matcher = urlPattern.matcher(text)
        return if (matcher.find()) {
            matcher.group(1)
        } else null
    }

    fun injectUrlIntoWebView(url: String) {
        if (url.isBlank()) return
        val escapedUrl = url.replace("'", "\\'").replace("\"", "\\\"").trim()

        val js = """
            (function() {
                var input = document.getElementById('ytUrl') 
                    || document.getElementById('urlInput') 
                    || document.getElementById('videoUrl') 
                    || document.querySelector('input[type="url"]') 
                    || document.querySelector('input[placeholder*="http"]') 
                    || document.querySelector('input[placeholder*="link"]') 
                    || document.querySelector('input[placeholder*="URL"]')
                    || document.querySelector('input[type="text"]');
                if (input) {
                    input.value = '$escapedUrl';
                    input.dispatchEvent(new Event('input', { bubbles: true }));
                    input.dispatchEvent(new Event('change', { bubbles: true }));
                    if (typeof switchMode === 'function') {
                        switchMode('url');
                    }
                    var fetchBtn = document.getElementById('fetchBtn') 
                        || document.getElementById('searchBtn') 
                        || document.querySelector('.btn-fetch') 
                        || document.querySelector('.btn-search') 
                        || document.querySelector('button[type="submit"]');
                    if (fetchBtn) {
                        fetchBtn.scrollIntoView({ behavior: 'smooth', block: 'center' });
                        fetchBtn.classList.add('pulse-btn');
                        setTimeout(function() {
                            fetchBtn.click();
                        }, 200);
                    }
                    if (typeof showToast === 'function') {
                        showToast('🎵 Fetching music from link...');
                    }
                }
            })();
        """.trimIndent()

        runOnUiThread {
            webView?.evaluateJavascript(js, null)
            Toast.makeText(this, "🎵 Music link loaded! Showing tracks...", Toast.LENGTH_SHORT).show()
        }
    }

    fun triggerOverlayVideoDownloadInWebView(video: DetectedYouTubeVideo) {
        val escapedTitle = video.title.replace("\\", "\\\\").replace("'", "\\'").replace("\"", "\\\"").trim()
        val escapedChannel = video.author.replace("\\", "\\\\").replace("'", "\\'").replace("\"", "\\\"").trim()
        val directUrl = video.videoUrl?.replace("\\", "\\\\")?.replace("'", "\\'")?.replace("\"", "\\\"")?.trim() ?: ""

        val js = """
            (function() {
                try {
                    if (window.AndroidBridge && window.AndroidBridge.updateCurrentVideoMeta) {
                        window.AndroidBridge.updateCurrentVideoMeta('$escapedTitle', '$escapedChannel', '');
                    }
                    var pasteAndStartUrlDownload = function(targetUrl, vidId, vidTitle, vidAuthor, vidThumb) {
                        if (typeof switchMode === 'function') {
                            switchMode('url');
                        }
                        var input = document.getElementById('ytUrl')
                            || document.getElementById('urlInput')
                            || document.querySelector('input[type="text"]');
                        if (input) {
                            input.value = targetUrl;
                            input.dispatchEvent(new Event('input', { bubbles: true }));
                            input.dispatchEvent(new Event('change', { bubbles: true }));
                        }
                        if (window.AndroidBridge && window.AndroidBridge.updateCurrentVideoMeta) {
                            window.AndroidBridge.updateCurrentVideoMeta(
                                vidTitle || '$escapedTitle',
                                vidAuthor || '$escapedChannel',
                                vidThumb || ''
                            );
                        }
                        if (typeof runBg !== 'undefined') {
                            runBg = false;
                        }
                        if (typeof startProcess === 'function') {
                            startProcess(
                                vidTitle || '$escapedTitle',
                                vidAuthor || '$escapedChannel',
                                vidThumb || '',
                                vidId || null
                            );
                        } else {
                            var fetchBtn = document.getElementById('fetchBtn');
                            if (fetchBtn) fetchBtn.click();
                        }
                    };

                    var directLink = '$directUrl';
                    if (directLink && directLink.length > 5) {
                        var matchId = directLink.match(/(?:v=|youtu\.be\/|shorts\/)([a-zA-Z0-9_-]{11})/);
                        var extractedId = matchId ? matchId[1] : null;
                        var extractedThumb = extractedId ? ('https://img.youtube.com/vi/' + extractedId + '/hqdefault.jpg') : '';
                        pasteAndStartUrlDownload(directLink, extractedId, '$escapedTitle', '$escapedChannel', extractedThumb);
                    } else {
                        var query = '$escapedTitle' + ('$escapedChannel' ? (' ' + '$escapedChannel') : '');
                        var apiBase = (typeof API !== 'undefined' && API) ? API : 'https://aichatbot12321-transaltor.hf.space';
                        fetch(apiBase + '/api/downloader-search', {
                            method: 'POST',
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify({ q: query, token: '' })
                        })
                            .then(function(res) { return res.json(); })
                            .then(function(data) {
                                var list = (data && data.results) ? data.results : ((data && data.items) ? data.items : []);
                                if (list && list.length > 0 && list[0].id) {
                                    var item = list[0];
                                    var ytUrl = 'https://www.youtube.com/watch?v=' + item.id;
                                    var ytThumb = item.thumbnail || ('https://img.youtube.com/vi/' + item.id + '/hqdefault.jpg');
                                    pasteAndStartUrlDownload(
                                        ytUrl,
                                        item.id,
                                        item.title || '$escapedTitle',
                                        item.uploader || item.channel || '$escapedChannel',
                                        ytThumb
                                    );
                                } else if (typeof dlSearchQuery !== 'undefined' && typeof executeSearch === 'function') {
                                    if (typeof switchMode === 'function') switchMode('search');
                                    var sInput = document.getElementById('dlSearchInput');
                                    if (sInput) sInput.value = '$escapedTitle';
                                    dlSearchQuery = '$escapedTitle';
                                    executeSearch('dl', false).then(function() {
                                        if (typeof downloadDlResult === 'function') {
                                            setTimeout(function() { downloadDlResult(0); }, 400);
                                        }
                                    });
                                }
                            })
                            .catch(function() {
                                if (typeof switchMode === 'function') switchMode('url');
                            });
                    }
                } catch(e) {}
            })();
        """.trimIndent()

        runOnUiThread {
            webView?.resumeTimers()
            webView?.evaluateJavascript(js, null)
        }
    }

    override fun onTogglePlayPause() {
        runOnUiThread {
            val js = """
                (function() {
                    if (typeof toggleStreamPlayback === 'function') {
                        toggleStreamPlayback();
                    } else if (typeof ytPlayerStream !== 'undefined' && ytPlayerStream && ytPlayerStream.getPlayerState) {
                        var s = ytPlayerStream.getPlayerState();
                        if (s === 1) ytPlayerStream.pauseVideo();
                        else ytPlayerStream.playVideo();
                    } else if (typeof ytPlayerNormal !== 'undefined' && ytPlayerNormal && ytPlayerNormal.getPlayerState) {
                        var state = ytPlayerNormal.getPlayerState();
                        if (state === 1) {
                            ytPlayerNormal.pauseVideo();
                        } else {
                            ytPlayerNormal.playVideo();
                        }
                    } else if (typeof nativeAudioPlayer !== 'undefined' && nativeAudioPlayer && nativeAudioPlayer.src) {
                        if (nativeAudioPlayer.paused) {
                            nativeAudioPlayer.play();
                        } else {
                            nativeAudioPlayer.pause();
                        }
                    }
                })();
            """.trimIndent()
            webView?.evaluateJavascript(js, null)
        }
    }

    override fun onPausePlayback() {
        runOnUiThread {
            val js = """
                (function() {
                    if (typeof pauseStreamPlayback === 'function') {
                        pauseStreamPlayback();
                    }
                    if (typeof ytPlayerStream !== 'undefined' && ytPlayerStream && typeof ytPlayerStream.pauseVideo === 'function') {
                        ytPlayerStream.pauseVideo();
                    }
                    if (typeof ytPlayerNormal !== 'undefined' && ytPlayerNormal && typeof ytPlayerNormal.pauseVideo === 'function') {
                        ytPlayerNormal.pauseVideo();
                    }
                    if (typeof nativeAudioPlayer !== 'undefined' && nativeAudioPlayer && typeof nativeAudioPlayer.pause === 'function') {
                        nativeAudioPlayer.pause();
                    }
                })();
            """.trimIndent()
            webView?.evaluateJavascript(js, null)
        }
    }

    override fun onResumePlayback() {
        runOnUiThread {
            val js = """
                (function() {
                    if (typeof resumeStreamPlayback === 'function') {
                        resumeStreamPlayback();
                    }
                    if (typeof ytPlayerStream !== 'undefined' && ytPlayerStream && typeof ytPlayerStream.playVideo === 'function') {
                        ytPlayerStream.playVideo();
                    }
                    if (typeof ytPlayerNormal !== 'undefined' && ytPlayerNormal && typeof ytPlayerNormal.playVideo === 'function') {
                        ytPlayerNormal.playVideo();
                    }
                    if (typeof nativeAudioPlayer !== 'undefined' && nativeAudioPlayer && typeof nativeAudioPlayer.play === 'function') {
                        nativeAudioPlayer.play();
                    }
                })();
            """.trimIndent()
            webView?.evaluateJavascript(js, null)
        }
    }

    override fun onNextTrack() {
        runOnUiThread {
            val js = """
                (function() {
                    if (typeof playNextTrack === 'function') {
                        playNextTrack();
                    }
                })();
            """.trimIndent()
            webView?.evaluateJavascript(js, null)
        }
    }

    override fun onPreviousTrack() {
        runOnUiThread {
            val js = """
                (function() {
                    if (typeof playPreviousTrack === 'function') {
                        playPreviousTrack();
                    }
                })();
            """.trimIndent()
            webView?.evaluateJavascript(js, null)
        }
    }

    override fun onSeekRelative(seconds: Int) {
        runOnUiThread {
            val js = """
                (function() {
                    if (typeof ytPlayerStream !== 'undefined' && ytPlayerStream && ytPlayerStream.getCurrentTime) {
                        var cur = ytPlayerStream.getCurrentTime() || 0;
                        ytPlayerStream.seekTo(Math.max(0, cur + ($seconds)), true);
                    } else if (typeof ytPlayerNormal !== 'undefined' && ytPlayerNormal && ytPlayerNormal.getCurrentTime) {
                        var cur = ytPlayerNormal.getCurrentTime() || 0;
                        ytPlayerNormal.seekTo(Math.max(0, cur + ($seconds)), true);
                    } else if (typeof nativeAudioPlayer !== 'undefined' && nativeAudioPlayer && !isNaN(nativeAudioPlayer.duration)) {
                        nativeAudioPlayer.currentTime = Math.max(0, Math.min(nativeAudioPlayer.duration, nativeAudioPlayer.currentTime + ($seconds)));
                    }
                })();
            """.trimIndent()
            webView?.evaluateJavascript(js, null)
        }
    }

    override fun onStopPlayback() {
        runOnUiThread {
            val js = """
                (function() {
                    if (typeof closePlayer === 'function') {
                        closePlayer();
                    }
                    if (typeof closeVideoModalNormal === 'function') {
                        closeVideoModalNormal();
                    }
                    if (typeof nativeAudioPlayer !== 'undefined' && nativeAudioPlayer) {
                        nativeAudioPlayer.pause();
                        nativeAudioPlayer.currentTime = 0;
                    }
                    if (typeof ytPlayerStream !== 'undefined' && ytPlayerStream && ytPlayerStream.stopVideo) {
                        ytPlayerStream.stopVideo();
                    }
                    if (typeof ytPlayerNormal !== 'undefined' && ytPlayerNormal && ytPlayerNormal.stopVideo) {
                        ytPlayerNormal.stopVideo();
                    }
                })();
            """.trimIndent()
            webView?.evaluateJavascript(js, null)
            BackgroundAudioService.stopAudioService(this)
        }
    }

    override fun onDestroy() {
        BackgroundAudioService.setPlaybackListener(null)
        if (isFinishing) {
            BackgroundAudioService.stopAudioService(this)
        }
        webView?.destroy()
        super.onDestroy()
    }
}

fun isNetworkConnected(context: Context): Boolean {
    val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return false
    val activeNetwork = connectivityManager.activeNetwork ?: return false
    val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

enum class AppBottomTab {
    DOWNLOADER, DOWNLOADS
}

@Composable
fun MainAppScreen(
    pendingUrl: String?,
    downloadsViewModel: DownloadsViewModel,
    onUrlInjected: () -> Unit,
    onWebViewCreated: (PersistentAudioWebView) -> Unit
) {
    val context = LocalContext.current
    var isOffline by remember { mutableStateOf(!isNetworkConnected(context)) }
    var isOfflineDismissed by remember { mutableStateOf(false) }
    var selectedTab by remember {
        mutableStateOf(AppBottomTab.DOWNLOADER)
    }

    LaunchedEffect(isOffline) {
        if (!isOffline) {
            isOfflineDismissed = false
        }
    }

    DisposableEffect(context) {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                isOffline = true
            }
            override fun onAvailable(network: Network) {
                isOffline = false
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivityManager?.registerNetworkCallback(request, callback)

        onDispose {
            try {
                connectivityManager?.unregisterNetworkCallback(callback)
            } catch (e: Exception) {
                // Safe ignore
            }
        }
    }

    var webViewInstance by remember { mutableStateOf<PersistentAudioWebView?>(null) }
    var pageProgress by remember { mutableFloatStateOf(0f) }
    var isLoading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }

    // Audio Playback State
    val isPlaying by BackgroundAudioService.isPlayingState.collectAsState()
    val currentTrack by BackgroundAudioService.currentTrackState.collectAsState()
    val currentPositionMs by BackgroundAudioService.currentPositionMsState.collectAsState()
    val durationMs by BackgroundAudioService.durationMsState.collectAsState()
    val playbackSpeed by BackgroundAudioService.playbackSpeedState.collectAsState()
    val isAutoplay by BackgroundAudioService.isAutoplayEnabledState.collectAsState()
    val isRepeatOne by BackgroundAudioService.isRepeatOneState.collectAsState()
    val isShuffle by BackgroundAudioService.isShuffleState.collectAsState()
    val sleepTimerSeconds by BackgroundAudioService.sleepTimerRemainingSecondsState.collectAsState()
    val isBassBoost by BackgroundAudioService.isBassBoostEnabledState.collectAsState()

    var showFullPlayerModal by remember { mutableStateOf(false) }
    var fullPlayerTrack by remember { mutableStateOf<DownloadedTrack?>(null) }
    var showTrackDetailsModal by remember { mutableStateOf(false) }
    var showPasteLinkDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var isBottomBarVisible by remember { mutableStateOf(true) }
    var showLeaveDownloadAlert by remember { mutableStateOf(false) }

    val activeDownloads by DownloadStorageManager.activeDownloads.collectAsState()
    val isWebDownloadInProgress by DownloadStorageManager.isWebDownloadInProgress.collectAsState()
    val isAnyDownloadRunning = activeDownloads.isNotEmpty() || isWebDownloadInProgress

    val pendingOverlayReq by OverlayDownloadManager.pendingOverlayDownloadRequest.collectAsState()
    LaunchedEffect(pendingOverlayReq, webViewInstance) {
        val req = pendingOverlayReq
        if (req != null && webViewInstance != null) {
            (context as? MainActivity)?.triggerOverlayVideoDownloadInWebView(req)
            OverlayDownloadManager.consumeOverlayDownloadRequest()
        }
    }

    LaunchedEffect(pendingUrl, webViewInstance) {
        if (!pendingUrl.isNullOrBlank() && webViewInstance != null) {
            selectedTab = AppBottomTab.DOWNLOADER
            (context as? MainActivity)?.injectUrlIntoWebView(pendingUrl)
            onUrlInjected()
        }
    }

    BackHandler(enabled = true) {
        when {
            showFullPlayerModal -> {
                showFullPlayerModal = false
            }
            showSettingsSheet -> {
                showSettingsSheet = false
            }
            showPasteLinkDialog -> {
                showPasteLinkDialog = false
            }
            showTrackDetailsModal -> {
                showTrackDetailsModal = false
            }
            isAnyDownloadRunning -> {
                showLeaveDownloadAlert = true
            }
            selectedTab == AppBottomTab.DOWNLOADER && canGoBack -> {
                webViewInstance?.goBack()
            }
            else -> {
                showLeaveDownloadAlert = true
            }
        }
    }

    Scaffold(
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                // Floating Mini Audio Player when audio is active, full player is collapsed, and we are ON the Downloads tab
                androidx.compose.animation.AnimatedVisibility(
                    visible = currentTrack != null && !showFullPlayerModal && selectedTab == AppBottomTab.DOWNLOADS,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Surface(
                        onClick = {
                            fullPlayerTrack = currentTrack
                            showFullPlayerModal = true
                        },
                        color = Color.Transparent,
                        shape = RoundedCornerShape(8.dp),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .testTag("mini_audio_player_bar")
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            Color(0xFFFF7E5F), // Warm sunset orange
                                            Color(0xFFFEB47B), // Soft peach
                                            Color(0xFF86A8E7), // Cool blue
                                            Color(0xFF91EAE4)  // Aqua cyan
                                        )
                                    )
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = 8.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(0xFF0F172A)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (currentTrack!!.thumbnailUri.isNotBlank()) {
                                            AsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(File(currentTrack!!.thumbnailUri).takeIf { it.exists() } ?: currentTrack!!.thumbnailUri)
                                                    .crossfade(true)
                                                    .build(),
                                                contentDescription = "Thumbnail",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.MusicNote,
                                                contentDescription = null,
                                                tint = Color(0xFF38BDF8),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = currentTrack!!.title,
                                            color = Color(0xFF1E293B),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = currentTrack!!.artist.ifBlank { "Offline Audio" },
                                            color = Color(0xFF334155),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        BackgroundAudioService.togglePlayPause(context)
                                    },
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = Color(0xFF1E293B),
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                            
                            val progress = if (durationMs > 0) {
                                (currentPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .align(Alignment.BottomCenter),
                                color = Color(0xFF1E293B),
                                trackColor = Color(0xFF1E293B).copy(alpha = 0.2f)
                            )
                        }
                    }
                }

                // Sleek Navigation Bar
                AnimatedVisibility(
                    visible = isBottomBarVisible,
                    enter = fadeIn(animationSpec = tween(220)) + slideInVertically(
                        initialOffsetY = { it },
                        animationSpec = tween(220)
                    ),
                    exit = fadeOut(animationSpec = tween(220)) + slideOutVertically(
                        targetOffsetY = { it },
                        animationSpec = tween(220)
                    )
                ) {
                    NavigationBar(
                        containerColor = Color(0xFF0B0F19),
                        contentColor = Color(0xFFF1F5F9),
                        tonalElevation = 8.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("app_bottom_navigation")
                    ) {
                    NavigationBarItem(
                        selected = selectedTab == AppBottomTab.DOWNLOADER,
                        onClick = { selectedTab = AppBottomTab.DOWNLOADER },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = "Downloader",
                                modifier = Modifier.size(24.dp)
                            )
                        },
                        label = {
                            Text(
                                "Downloader",
                                fontSize = 12.sp,
                                fontWeight = if (selectedTab == AppBottomTab.DOWNLOADER) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color(0xFF38BDF8),
                            selectedTextColor = Color(0xFF38BDF8),
                            unselectedIconColor = Color(0xFF64748B),
                            unselectedTextColor = Color(0xFF64748B),
                            indicatorColor = Color(0xFF1E293B)
                        ),
                        modifier = Modifier.testTag("tab_downloader")
                    )

                    NavigationBarItem(
                        selected = selectedTab == AppBottomTab.DOWNLOADS,
                        onClick = {
                            selectedTab = AppBottomTab.DOWNLOADS
                            downloadsViewModel.syncFromDisk()
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = "Downloads",
                                modifier = Modifier.size(24.dp)
                            )
                        },
                        label = {
                            Text(
                                "Downloads",
                                fontSize = 12.sp,
                                fontWeight = if (selectedTab == AppBottomTab.DOWNLOADS) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color(0xFF38BDF8),
                            selectedTextColor = Color(0xFF38BDF8),
                            unselectedIconColor = Color(0xFF64748B),
                            unselectedTextColor = Color(0xFF64748B),
                            indicatorColor = Color(0xFF1E293B)
                        ),
                        modifier = Modifier.testTag("tab_downloads")
                    )
                }
            }
        }
    },
    containerColor = Color(0xFF06090F),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Downloader Web Screen without Top Bar (Full Screen Clean WebView)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF06090F))
            ) {
                // Persistent WebView kept alive across tab switches
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("main_downloader_webview"),
                    factory = { ctx ->
                        PersistentAudioWebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )

                            isFocusable = true
                            isFocusableInTouchMode = true
                            isClickable = true

                            setBackgroundColor(android.graphics.Color.parseColor("#0F172A"))
                            setupWebViewSettings(this)

                            val webAppInterface = WebAppInterface(
                                context = ctx,
                                onPlaybackChange = { _, _, _ -> },
                                onDownloadTriggered = {
                                    // Keep user on the Downloader screen without auto redirecting
                                }
                            )
                            addJavascriptInterface(webAppInterface, "AndroidBridge")

                            setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                                val js = """
                                    (function() {
                                        var meta = (typeof window.__getVideoMeta === 'function') ? window.__getVideoMeta() : {
                                            title: (document.getElementById('vidTitle') || document.querySelector('.video-title') || document.getElementById('playerTitleText') || document.title || '').innerText || document.title || '',
                                            author: (document.getElementById('vidAuthor') || document.querySelector('.video-author') || '').innerText || '',
                                            thumb: (document.getElementById('vidThumb') || document.querySelector('.video-thumb') || {}).src || ''
                                        };
                                        return JSON.stringify(meta);
                                    })();
                                """.trimIndent()

                                evaluateJavascript(js) { result ->
                                    var pageTitle: String? = null
                                    var pageAuthor: String? = null
                                    var pageThumb: String? = null
                                    try {
                                        if (!result.isNullOrBlank() && result != "null") {
                                            val cleanJson = if (result.startsWith("\"") && result.endsWith("\"")) {
                                                org.json.JSONTokener(result).nextValue() as? String ?: result
                                            } else {
                                                result
                                            }
                                            val obj = org.json.JSONObject(cleanJson)
                                            pageTitle = obj.optString("title", "").takeIf { it.isNotBlank() }
                                            pageAuthor = obj.optString("author", "").takeIf { it.isNotBlank() }
                                            pageThumb = obj.optString("thumb", "").takeIf { it.isNotBlank() }
                                        }
                                    } catch (e: Exception) {
                                        // Ignore parse errors
                                    }

                                    val filename = URLUtil.guessFileName(url, contentDisposition, mimeType)
                                    webAppInterface.downloadMediaWithMeta(
                                        url = url,
                                        filename = filename,
                                        title = pageTitle,
                                        artist = pageAuthor,
                                        thumbUrl = pageThumb
                                    )
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    val online = isNetworkConnected(ctx)
                                    isOffline = !online
                                    isLoading = online
                                    canGoBack = view?.canGoBack() == true
                                    injectBackgroundAudioFixes(view)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    isLoading = false
                                    canGoBack = view?.canGoBack() == true
                                    injectBackgroundAudioFixes(view)

                                    if (!pendingUrl.isNullOrBlank()) {
                                        (ctx as? MainActivity)?.injectUrlIntoWebView(pendingUrl)
                                        onUrlInjected()
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true) {
                                        isOffline = true
                                        isLoading = false
                                        selectedTab = AppBottomTab.DOWNLOADS
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    errorCode: Int,
                                    description: String?,
                                    failingUrl: String?
                                ) {
                                    super.onReceivedError(view, errorCode, description, failingUrl)
                                    if (failingUrl == MainActivity.TARGET_URL || failingUrl?.startsWith("https://aichatbot12321") == true) {
                                        isOffline = true
                                        isLoading = false
                                        selectedTab = AppBottomTab.DOWNLOADS
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val uri = request?.url ?: return false
                                    val urlString = uri.toString()
                                    val host = uri.host?.lowercase() ?: ""
                                    val path = uri.path ?: ""

                                    // Allowed downloader page host and path
                                    val isAllowedDownloader = host == "aichatbot12321-transaltor.hf.space" &&
                                            (path.isEmpty() || path == "/" || path == "/downloader.html" || path.startsWith("/downloader"))

                                    if (isAllowedDownloader) {
                                        // Allow navigating inside the official downloader page
                                        return false
                                    }

                                    // For all other websites (YouTube, external links, social apps, redirects),
                                    // open in external browser (Chrome) or native app (e.g. YouTube app)
                                    return try {
                                        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        ctx.startActivity(intent)
                                        true
                                    } catch (e: Exception) {
                                        Log.w("MainActivity", "Failed to open external URL $urlString: ${e.message}")
                                        false
                                    }
                                }
                            }

                            onScrollChangeListener = { scrollY, oldScrollY ->
                                val delta = scrollY - oldScrollY
                                if (delta > 12 && scrollY > 40) {
                                    isBottomBarVisible = false
                                } else if (delta < -12 || scrollY <= 15) {
                                    isBottomBarVisible = true
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    pageProgress = newProgress / 100f
                                    if (newProgress >= 100) {
                                        isLoading = false
                                    }
                                    if (newProgress > 25) {
                                        injectBackgroundAudioFixes(view)
                                    }
                                }
                            }

                            if (!isOffline) {
                                loadUrl(MainActivity.TARGET_URL)
                            }
                            webViewInstance = this
                            onWebViewCreated(this)
                        }
                    }
                )

                // Loading Screen Animation
                androidx.compose.animation.AnimatedVisibility(
                    visible = isLoading && !isOffline && selectedTab == AppBottomTab.DOWNLOADER,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    LoadingScreenAnimation(progress = pageProgress)
                }

                // Offline Alert Banner with Close Button
                if (isOffline && !isOfflineDismissed && selectedTab == AppBottomTab.DOWNLOADER) {
                    Surface(
                        color = Color(0xFF1E293B).copy(alpha = 0.95f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("offline_alert_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.WifiOff,
                                contentDescription = null,
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "No internet connection. Some features may be offline.",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { isOfflineDismissed = true },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close",
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                // Minimal Top Loading Bar when web page is loading (No Top Bar!)
                if (isLoading) {
                    LinearProgressIndicator(
                        progress = { pageProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.TopCenter),
                        color = Color(0xFF38BDF8),
                        trackColor = Color(0xFF1E293B)
                    )
                }
            }

            // Downloads Tab Overlay
            androidx.compose.animation.AnimatedVisibility(
                visible = selectedTab == AppBottomTab.DOWNLOADS,
                enter = slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(300)) + fadeIn(animationSpec = tween(300)),
                exit = slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(300)) + fadeOut(animationSpec = tween(300))
            ) {
                DownloadsScreen(
                    viewModel = downloadsViewModel,
                    onNavigateToDownloader = {
                        selectedTab = AppBottomTab.DOWNLOADER
                    },
                    onTrackClick = { clickedTrack, trackList, index ->
                        fullPlayerTrack = clickedTrack
                        showFullPlayerModal = true
                        BackgroundAudioService.playLocalTrack(
                            context = context,
                            track = clickedTrack,
                            playlist = trackList,
                            index = index,
                            forcePlay = true
                        )
                    },
                    onScrollDirectionChange = { _ ->
                        isBottomBarVisible = true
                    },
                    onPasteMusicLink = {
                        showPasteLinkDialog = true
                    },
                    onOpenSettings = {
                        showSettingsSheet = true
                    }
                )
            }

            // Full Player Modal with Draggable GUI and controls
            AnimatedVisibility(
                visible = showFullPlayerModal && fullPlayerTrack != null,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it }),
                modifier = Modifier.fillMaxSize()
            ) {
                val activeTrack = currentTrack ?: fullPlayerTrack
                if (activeTrack != null) {
                    FullAudioPlayerModal(
                        track = activeTrack,
                        isPlaying = isPlaying,
                        currentPositionMs = currentPositionMs,
                        durationMs = if (durationMs > 0) durationMs else (activeTrack.durationSeconds * 1000),
                        playbackSpeed = playbackSpeed,
                        isAutoplay = isAutoplay,
                        isRepeatOne = isRepeatOne,
                        isShuffle = isShuffle,
                        sleepTimerSeconds = sleepTimerSeconds,
                        isBassBoost = isBassBoost,
                        onClose = { showFullPlayerModal = false },
                        onSwitchToDownloader = {
                            showFullPlayerModal = false
                            selectedTab = AppBottomTab.DOWNLOADER
                        },
                        onTogglePlay = {
                            BackgroundAudioService.togglePlayPause(context)
                        },
                        onSeekTo = { seekPosMs ->
                            BackgroundAudioService.seekTo(context, seekPosMs)
                        },
                        onSeekRelative = { deltaSec ->
                            BackgroundAudioService.seekRelative(context, deltaSec)
                        },
                        onNext = {
                            BackgroundAudioService.playNextTrack(context)
                        },
                        onPrev = {
                            BackgroundAudioService.playPreviousTrack(context)
                        },
                        onSpeedChange = { speed ->
                            BackgroundAudioService.setPlaybackSpeed(context, speed)
                        },
                        onAutoplayToggle = {
                            BackgroundAudioService.isAutoplayEnabledState.value = !BackgroundAudioService.isAutoplayEnabledState.value
                        },
                        onRepeatOneToggle = {
                            BackgroundAudioService.isRepeatOneState.value = !BackgroundAudioService.isRepeatOneState.value
                        },
                        onShuffleToggle = {
                            BackgroundAudioService.isShuffleState.value = !BackgroundAudioService.isShuffleState.value
                        },
                        onSetSleepTimer = { mins ->
                            BackgroundAudioService.setSleepTimer(context, mins)
                        },
                        onCancelSleepTimer = {
                            BackgroundAudioService.cancelSleepTimer(context)
                        },
                        onToggleBassBoost = {
                            val nextMult = when (AudioSettingsManager.bassMultiplier.value) {
                                0.0f -> 1.0f
                                1.0f -> 2.0f
                                2.0f -> 3.0f
                                else -> 0.0f
                            }
                            AudioSettingsManager.setBassMultiplier(context, nextMult)
                            val msg = if (nextMult > 0f) "🔊 Bass Boost: ${nextMult.toInt()}x" else "Bass Boost: OFF"
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        },
                        onShare = {
                            shareAudioFile(context, activeTrack)
                        },
                        onShowDetails = {
                            showTrackDetailsModal = true
                        }
                    )
                }
            }

            if (showTrackDetailsModal && (currentTrack ?: fullPlayerTrack) != null) {
                TrackDetailsDialog(
                    track = (currentTrack ?: fullPlayerTrack)!!,
                    onDismiss = { showTrackDetailsModal = false },
                    onShare = { shareAudioFile(context, (currentTrack ?: fullPlayerTrack)!!) }
                )
            }

            if (showPasteLinkDialog) {
                PasteMusicDialog(
                    onDismiss = { showPasteLinkDialog = false },
                    onLoadInDownloader = { url ->
                        selectedTab = AppBottomTab.DOWNLOADER
                        (context as? MainActivity)?.injectUrlIntoWebView(url)
                    },
                    onDirectDownload = { url ->
                        val cleanName = "Pasted_Song_${System.currentTimeMillis() % 10000}.mp3"
                        DownloadStorageManager.startDownloadWithDuplicateCheck(
                            context = context,
                            url = url,
                            filename = cleanName,
                            title = "Pasted Music Track",
                            artist = "External Source"
                        )
                        Toast.makeText(context, "📥 Downloading music track...", Toast.LENGTH_SHORT).show()
                    }
                )
            }
            if (showSettingsSheet) {
                SettingsBottomSheet(
                    onDismiss = { showSettingsSheet = false },
                    onOpenOverlayAndExitApp = {
                        (context as? MainActivity)?.moveTaskToBack(true)
                    }
                )
            }

            if (showLeaveDownloadAlert) {
                AlertDialog(
                    onDismissRequest = { showLeaveDownloadAlert = false },
                    containerColor = Color(0xFF0F172A),
                    shape = RoundedCornerShape(20.dp),
                    title = {
                        Text(
                            text = if (isAnyDownloadRunning) "⚠️ Download in Progress" else "⚠️ Leave App?",
                            color = Color(0xFFF8FAFC),
                            fontWeight = FontWeight.Black,
                            fontSize = 18.sp
                        )
                    },
                    text = {
                        Text(
                            text = if (isAnyDownloadRunning) {
                                "A music download is currently in progress. Leaving or closing the app right now might interrupt your active download.\n\nAre you sure you want to leave the app?"
                            } else {
                                "Are you sure you want to leave the app? You can stay here to keep browsing and playing music, or leave the app to background."
                            },
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showLeaveDownloadAlert = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("stay_in_app_btn")
                        ) {
                            Text(
                                text = "Stay in App",
                                color = Color(0xFF090D16),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                showLeaveDownloadAlert = false
                                (context as? MainActivity)?.moveTaskToBack(true)
                            },
                            modifier = Modifier.testTag("leave_app_confirm_btn")
                        ) {
                            Text(
                                text = "Leave App",
                                color = Color(0xFFF43F5E),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                )
            }

            AppUpdateDialog()

            val pendingDuplicate by DownloadStorageManager.pendingDuplicateDownload.collectAsState()
            if (pendingDuplicate != null) {
                val dup = pendingDuplicate!!
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { DownloadStorageManager.clearPendingDuplicate() },
                    title = {
                        Text(
                            text = "⚠️ Duplicate Music Detected (2 Tracks)",
                            color = Color(0xFFE2E8F0),
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "A music file with a matching name already exists in your library:",
                                color = Color(0xFF94A3B8),
                                fontSize = 13.sp
                            )
                            Surface(
                                color = Color(0xFF0F172A),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "🎵 1. Existing Music in Library",
                                        color = Color(0xFF10B981),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = dup.existingTitle,
                                        color = Color(0xFFF8FAFC),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${dup.existingFilename} • ${dup.existingSize}",
                                        color = Color(0xFF64748B),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Surface(
                                color = Color(0xFF0F172A),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "📥 2. New Music to Download",
                                        color = Color(0xFF38BDF8),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = dup.title,
                                        color = Color(0xFFF8FAFC),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = dup.filename,
                                        color = Color(0xFF64748B),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = "Do you want to download this music again anyway?",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.5.sp
                            )
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            val item = pendingDuplicate!!
                            DownloadStorageManager.clearPendingDuplicate()
                            DownloadStorageManager.startDownload(
                                context = context,
                                url = item.url,
                                filename = item.filename,
                                title = item.title,
                                artist = item.artist,
                                thumbnailUrl = item.thumbnailUrl
                            )
                            Toast.makeText(context, "📥 Downloading track again...", Toast.LENGTH_SHORT).show()
                        }) {
                            Text(text = "DOWNLOAD AGAIN", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            DownloadStorageManager.clearPendingDuplicate()
                        }) {
                            Text(text = "SKIP", color = Color(0xFF94A3B8))
                        }
                    },
                    containerColor = Color(0xFF1E293B),
                    shape = RoundedCornerShape(16.dp)
                )
            }
        }
    }
}

/**
 * Modern M3 Dialog for pasting music links from other sources (YouTube, web, MP3, etc.)
 */
@Composable
fun PasteMusicDialog(
    onDismiss: () -> Unit,
    onLoadInDownloader: (String) -> Unit,
    onDirectDownload: (String) -> Unit
) {
    val context = LocalContext.current
    var urlText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = clipboard?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            if (!clipText.isNullOrBlank() && (clipText.startsWith("http://", true) || clipText.startsWith("https://", true))) {
                urlText = clipText
            }
        } catch (e: Exception) {}
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F172A),
        shape = RoundedCornerShape(22.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Link,
                    contentDescription = null,
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Paste Music Link",
                    color = Color(0xFFF8FAFC),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Paste any audio or video link from YouTube, web streams, or direct MP3 sources to fetch and play.",
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )

                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    placeholder = { Text("https://...", color = Color(0xFF64748B), fontSize = 13.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF38BDF8),
                        unfocusedBorderColor = Color(0xFF334155),
                        focusedTextColor = Color(0xFFF8FAFC),
                        unfocusedTextColor = Color(0xFFE2E8F0),
                        cursorColor = Color(0xFF38BDF8)
                    ),
                    trailingIcon = {
                        if (urlText.isNotBlank()) {
                            IconButton(onClick = { urlText = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear", tint = Color(0xFF94A3B8), modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = {
                        try {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clipText = clipboard?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
                            if (!clipText.isNullOrBlank()) {
                                urlText = clipText
                            } else {
                                Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) {
                            Toast.makeText(context, "Could not read clipboard", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Paste from Clipboard", color = Color(0xFF38BDF8), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }

                if (urlText.isNotBlank()) {
                    val isDirectAudio = urlText.endsWith(".mp3", true) || urlText.endsWith(".m4a", true) || urlText.endsWith(".wav", true)
                    Text(
                        text = if (isDirectAudio) "Detected: Direct Audio Stream" else "Detected: Media / Video Link",
                        color = Color(0xFF38BDF8),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val isDirectAudio = urlText.endsWith(".mp3", true) || urlText.endsWith(".m4a", true) || urlText.endsWith(".wav", true)
                if (isDirectAudio) {
                    Button(
                        onClick = {
                            if (urlText.isNotBlank()) {
                                onDirectDownload(urlText.trim())
                                onDismiss()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("📥 Download", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                Button(
                    onClick = {
                        if (urlText.isNotBlank()) {
                            onLoadInDownloader(urlText.trim())
                            onDismiss()
                        }
                    },
                    enabled = urlText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), disabledContainerColor = Color(0xFF334155)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("🎵 Show Music", color = Color(0xFF090D16), fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color(0xFF94A3B8))
            }
        }
    )
}

/**
 * Loading screen animation with glowing logo and progress indicator
 */
@Composable
fun LoadingScreenAnimation(progress: Float) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_alpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F172A)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(100.dp)
                    .scale(pulseScale)
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF38BDF8).copy(alpha = glowAlpha),
                                Color(0xFF6366F1),
                                Color(0xFFEC4899).copy(alpha = glowAlpha)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = "Loading Music Downloader",
                    tint = Color.White,
                    modifier = Modifier.size(54.dp)
                )
            }

            Text(
                text = "MUSIC DOWNLOADER",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.2.sp
                ),
                color = Color(0xFFF8FAFC)
            )

            val isCheckingUpdates by AppUpdateManager.isCheckingUpdates.collectAsState()

            Text(
                text = if (isCheckingUpdates) "Checking for updates..." else "Initializing music engine...",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF94A3B8),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1E293B))
            ) {
                if (progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxSize(),
                        color = Color(0xFF38BDF8),
                        trackColor = Color(0xFF1E293B)
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxSize(),
                        color = Color(0xFF38BDF8),
                        trackColor = Color(0xFF1E293B)
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun setupWebViewSettings(webView: WebView) {
    val settings = webView.settings
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.databaseEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.allowFileAccess = true
    settings.allowContentAccess = true
    settings.loadWithOverviewMode = true
    settings.useWideViewPort = true
    settings.builtInZoomControls = false
    settings.displayZoomControls = false
    settings.setSupportZoom(false)
    settings.javaScriptCanOpenWindowsAutomatically = true
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
    settings.cacheMode = WebSettings.LOAD_DEFAULT

    settings.userAgentString =
        "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)
}

/**
 * Injects scripts and styles for background audio continuity and status bar / notification bridge
 */
private fun injectBackgroundAudioFixes(webView: WebView?) {
    if (webView == null) return

    val js = """
        (function() {
            try {
                Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                Object.defineProperty(document, 'webkitHidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true });
                Object.defineProperty(document, 'hasFocus', { value: function() { return true; }, configurable: true });
            } catch(e) {}

            var stopVisibilityEvent = function(e) {
                if (e && (e.type === 'visibilitychange' || e.type === 'webkitvisibilitychange' || e.type === 'blur' || e.type === 'pagehide')) {
                    e.stopImmediatePropagation();
                }
            };
            window.addEventListener('visibilitychange', stopVisibilityEvent, true);
            window.addEventListener('webkitvisibilitychange', stopVisibilityEvent, true);
            window.addEventListener('blur', stopVisibilityEvent, true);
            document.addEventListener('visibilitychange', stopVisibilityEvent, true);
            document.addEventListener('webkitvisibilitychange', stopVisibilityEvent, true);

            var styleId = 'android-bg-audio-style';
            if (!document.getElementById(styleId)) {
                var style = document.createElement('style');
                style.id = styleId;
                style.innerHTML = `
                    .universal-overlay.minimized-bar .video-player-wrap {
                        display: block !important;
                        position: fixed !important;
                        top: -9999px !important;
                        left: -9999px !important;
                        width: 200px !important;
                        height: 200px !important;
                        opacity: 0.001 !important;
                        pointer-events: none !important;
                        z-index: -999 !important;
                    }
                `;
                document.head.appendChild(style);
            }

            var rewriteWebBranding = function() {
                try {
                    if (document.title && /AI Pro|AI PRO|AI Downloader/i.test(document.title)) {
                        document.title = document.title
                            .replace(/AI Pro Downloader & Player/gi, 'Music Downloader & Player')
                            .replace(/AI Pro Downloader/gi, 'Music Downloader')
                            .replace(/AI PRO SUITE/gi, 'MUSIC DOWNLOADER')
                            .replace(/AI PRO/gi, 'MUSIC');
                    }
                    var appTitles = document.querySelectorAll('.appTitle, .logo, h1, h2, .header-title');
                    for (var i = 0; i < appTitles.length; i++) {
                        var el = appTitles[i];
                        if (el && el.innerText && /AI PRO|AI Pro|AI Downloader/i.test(el.innerText)) {
                            el.innerText = el.innerText
                                .replace(/AI PRO SUITE/gi, 'MUSIC DOWNLOADER')
                                .replace(/AI PRO DOWNLOADER/gi, 'MUSIC DOWNLOADER')
                                .replace(/AI PRO/gi, 'MUSIC');
                        }
                    }
                } catch(e) {}
            };
            rewriteWebBranding();
            setInterval(rewriteWebBranding, 800);
            try {
                if (window.MutationObserver) {
                    var observer = new MutationObserver(function() {
                        rewriteWebBranding();
                    });
                    if (document.documentElement) {
                        observer.observe(document.documentElement, { childList: true, subtree: true });
                    }
                }
            } catch(e) {}

            window.__getVideoMeta = function() {
                var ytTitle = '';
                var ytAuthor = '';
                try {
                    if (typeof ytPlayerStream !== 'undefined' && ytPlayerStream && ytPlayerStream.getVideoData) {
                        var d = ytPlayerStream.getVideoData();
                        if (d && d.title) { ytTitle = d.title; ytAuthor = d.author || ''; }
                    }
                } catch(e) {}
                try {
                    if (!ytTitle && typeof ytPlayerNormal !== 'undefined' && ytPlayerNormal && ytPlayerNormal.getVideoData) {
                        var d = ytPlayerNormal.getVideoData();
                        if (d && d.title) { ytTitle = d.title; ytAuthor = d.author || ''; }
                    }
                } catch(e) {}

                var titleEl = document.getElementById('vidTitle') 
                    || document.getElementById('playerTitleText')
                    || document.getElementById('miniTitleTextStream')
                    || document.getElementById('modalVideoTitleNormal')
                    || document.querySelector('.video-title')
                    || document.querySelector('.player-title')
                    || document.querySelector('.song-title')
                    || document.querySelector('.track-title');

                var authorEl = document.getElementById('vidAuthor')
                    || document.getElementById('playerAuthorText')
                    || document.getElementById('miniAuthorTextStream')
                    || document.querySelector('.video-author')
                    || document.querySelector('.artist')
                    || document.querySelector('.channel-name');

                var thumbEl = document.getElementById('vidThumb')
                    || document.getElementById('modalThumbNormal')
                    || document.querySelector('.video-thumb')
                    || document.querySelector('img.thumbnail')
                    || document.querySelector('.thumb img');

                var rawTitle = (ytTitle || (titleEl ? (titleEl.innerText || titleEl.textContent || '') : '')).trim();
                var rawAuthor = (ytAuthor || (authorEl ? (authorEl.innerText || authorEl.textContent || '') : '')).trim();
                var rawThumb = thumbEl ? (thumbEl.src || thumbEl.getAttribute('src') || '') : '';

                // Clean generic and placeholder titles if present
                var low = rawTitle.toLowerCase();
                if (low === 'download-media' || low === 'download media' || low === 'loading info...' || low === 'loading info' || low === 'fetching info...' || low === 'fetching info' || low === 'loading...' || low === 'loading' || low === 'streaming audio' || low === 'youtube audio' || low.includes('ai downloader') || low.includes('ai pro downloader') || low === 'ai downloader - music' || low === 'music downloader & player') {
                    rawTitle = '';
                }
                if (rawAuthor.toLowerCase().includes('ai downloader')) {
                    rawAuthor = '';
                }

                return {
                    title: rawTitle,
                    author: (rawAuthor && rawAuthor !== 'Artist' && rawAuthor !== 'Publisher') ? rawAuthor : "Music",
                    thumb: rawThumb
                };
            };

            if (!window.__androidBridgeHooksInjected) {
                window.__androidBridgeHooksInjected = true;

                var syncMetaToAndroid = function() {
                    try {
                        var m = window.__getVideoMeta();
                        if (m.title && window.AndroidBridge && window.AndroidBridge.updateCurrentVideoMeta) {
                            window.AndroidBridge.updateCurrentVideoMeta(m.title, m.author, m.thumb);
                        }
                    } catch(e) {}
                };

                // Sync video metadata and active web download state periodically
                var lastWebDlActive = false;
                setInterval(function() {
                    syncMetaToAndroid();
                    try {
                        var dlCardEl = document.getElementById('dlCard');
                        var dlBarBgEl = document.querySelector('.dl-bar-bg');
                        var fetchBtnEl = document.getElementById('fetchBtn');
                        var queueBtnEl = document.getElementById('queueFloatBtn');
                        var fgConverting = Boolean(dlCardEl && dlCardEl.style.display === 'block' && dlBarBgEl && dlBarBgEl.style.display !== 'none');
                        var checkingLink = Boolean(fetchBtnEl && fetchBtnEl.disabled);
                        var queueBadgeActive = Boolean(queueBtnEl && queueBtnEl.classList && queueBtnEl.classList.contains('active'));
                        var jsVarsActive = Boolean(
                            (typeof isDownloading !== 'undefined' && isDownloading) ||
                            (typeof activeDownloads !== 'undefined' && activeDownloads && activeDownloads.length > 0) ||
                            (typeof downloadQueue !== 'undefined' && downloadQueue && downloadQueue.length > 0)
                        );
                        var webDlActive = Boolean(fgConverting || checkingLink || queueBadgeActive || jsVarsActive);
                        if (webDlActive !== lastWebDlActive) {
                            lastWebDlActive = webDlActive;
                            if (window.AndroidBridge && window.AndroidBridge.setWebDownloadInProgress) {
                                window.AndroidBridge.setWebDownloadInProgress(webDlActive);
                            }
                        }

                        if (typeof window.finishDownloadUI === 'function' && !window.finishDownloadUI.__androidHooked) {
                            var origFinish = window.finishDownloadUI;
                            var wrappedFinish = async function(downloadUrl, title, updateForegroundCard) {
                                try {
                                    var fullUrl = new URL(downloadUrl, window.location.href).href;
                                    var cleanTitle = (title || 'YouTube_Audio').trim();
                                    var author = (typeof currentAuthor !== 'undefined' && currentAuthor) ? currentAuthor : 'YouTube';
                                    var thumb = (typeof currentThumb !== 'undefined' && currentThumb) ? currentThumb : '';
                                    if (window.AndroidBridge && window.AndroidBridge.downloadMediaWithMeta) {
                                        window.AndroidBridge.downloadMediaWithMeta(fullUrl, cleanTitle + '.mp3', cleanTitle, author, thumb);
                                    }
                                } catch(e) {}
                                return origFinish.apply(this, arguments);
                            };
                            wrappedFinish.__androidHooked = true;
                            window.finishDownloadUI = wrappedFinish;
                        }
                    } catch(e) {}
                }, 450);

                // Hook YouTube Player State changes for streaming & video
                var lastYtState = -1;
                setInterval(function() {
                    try {
                        var streamState = (typeof ytPlayerStream !== 'undefined' && ytPlayerStream && ytPlayerStream.getPlayerState) ? ytPlayerStream.getPlayerState() : -1;
                        var normalState = (typeof ytPlayerNormal !== 'undefined' && ytPlayerNormal && ytPlayerNormal.getPlayerState) ? ytPlayerNormal.getPlayerState() : -1;
                        var activeState = (streamState === 1 || normalState === 1) ? 1 : ((streamState === 2 || normalState === 2) ? 2 : -1);
                        
                        if (activeState !== lastYtState) {
                            lastYtState = activeState;
                            if (activeState === 1) {
                                var m = window.__getVideoMeta();
                                if (window.AndroidBridge && window.AndroidBridge.onPlaybackStarted) {
                                    window.AndroidBridge.onPlaybackStarted(m.title, m.author, m.thumb);
                                }
                            } else if (activeState === 2) {
                                if (window.AndroidBridge && window.AndroidBridge.onPlaybackPaused) {
                                    window.AndroidBridge.onPlaybackPaused();
                                }
                            }
                        }
                    } catch(e) {}
                }, 1000);

                // Hook download triggers in web page to also capture title, artist, thumbnail
                document.addEventListener('click', function(e) {
                    var target = e.target;
                    while (target && target !== document.body) {
                        var isDl = false;
                        if (target.matches) {
                            var tag = (target.tagName || '').toLowerCase();
                            var text = (target.innerText || target.textContent || '').toLowerCase();
                            var cls = (target.className || '').toString().toLowerCase();
                            var href = target.getAttribute ? (target.getAttribute('href') || target.getAttribute('data-url') || '') : '';
                            isDl = target.matches('.btn-download, [data-download], .dl-btn, a[download]') ||
                                   text.includes('download') ||
                                   cls.includes('download') ||
                                   href.includes('download');
                        }

                        if (isDl) {
                            var m = window.__getVideoMeta();
                            if (window.AndroidBridge) {
                                if (window.AndroidBridge.updateCurrentVideoMeta) {
                                    window.AndroidBridge.updateCurrentVideoMeta(m.title, m.author, m.thumb);
                                }
                                var dlUrl = target.getAttribute ? (target.getAttribute('href') || target.getAttribute('data-url')) : null;
                                if (dlUrl && dlUrl.startsWith('http') && window.AndroidBridge.downloadMediaWithMeta) {
                                    window.AndroidBridge.downloadMediaWithMeta(dlUrl, (m.title || "audio") + ".mp3", m.title, m.author, m.thumb);
                                }
                            }
                        }
                        target = target.parentElement;
                    }
                }, true);

                // Hook HTMLAudioElement
                var origAudioPlay = HTMLAudioElement.prototype.play;
                HTMLAudioElement.prototype.play = function() {
                    try {
                        var m = (typeof window.__getVideoMeta === 'function') ? window.__getVideoMeta() : { title: '', author: '', thumb: '' };
                        var title = m.title || "Playing Audio";
                        var author = m.author || "Online Music";
                        if (window.AndroidBridge && window.AndroidBridge.onPlaybackStarted) {
                            window.AndroidBridge.onPlaybackStarted(title, author, m.thumb || "");
                        }
                    } catch(e) {}
                    return origAudioPlay.apply(this, arguments);
                };

                var origAudioPause = HTMLAudioElement.prototype.pause;
                HTMLAudioElement.prototype.pause = function() {
                    try {
                        if (window.AndroidBridge && window.AndroidBridge.onPlaybackPaused) {
                            window.AndroidBridge.onPlaybackPaused();
                        }
                    } catch(e) {}
                    return origAudioPause.apply(this, arguments);
                };

                // Hook YouTube iframe player
                var origStateChange = window.onPlayerStateChangeNormal;
                window.onPlayerStateChangeNormal = function(event) {
                    try {
                        var m = (typeof window.__getVideoMeta === 'function') ? window.__getVideoMeta() : { title: '', author: '', thumb: '' };
                        var title = m.title || "YouTube Audio Stream";
                        var author = m.author || "YouTube";
                        if (event && event.data === 1) { // PLAYING
                            if (window.AndroidBridge && window.AndroidBridge.onPlaybackStarted) {
                                window.AndroidBridge.onPlaybackStarted(title, author, m.thumb || "");
                            }
                        } else if (event && (event.data === 2 || event.data === 0)) { // PAUSED or ENDED
                            if (window.AndroidBridge && window.AndroidBridge.onPlaybackPaused) {
                                window.AndroidBridge.onPlaybackPaused();
                            }
                        }
                    } catch(e) {}
                    if (origStateChange) origStateChange(event);
                };
            }
        })();
    """.trimIndent()

    webView.evaluateJavascript(js, null)
}
