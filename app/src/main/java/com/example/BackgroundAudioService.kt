package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.CountDownTimer
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream

class BackgroundAudioService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSessionCompat? = null
    private var mediaPlayer: MediaPlayer? = null
    private var bassBoost: android.media.audiofx.BassBoost? = null
    private var equalizer: android.media.audiofx.Equalizer? = null
    private var loudnessEnhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var currentFileInputStream: FileInputStream? = null

    private var currentPlayingTitle = "Now Playing"
    private var currentPlayingArtist = "Music Downloader"
    private var currentThumbnailUri = ""
    private var currentFilePath = ""
    private var isLocalPlayback = false

    private var audioFocusRequest: AudioFocusRequest? = null
    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                handlePause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                mediaPlayer?.setVolume(0.2f, 0.2f)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                mediaPlayer?.setVolume(1.0f, 1.0f)
                // Optionally resume playback if we were playing before
                // handleResume()
            }
        }
    }

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())

    companion object {
        const val CHANNEL_ID = "ai_downloader_media_player_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_WEB = "com.example.action.START_WEB"
        const val ACTION_PLAY_LOCAL = "com.example.action.PLAY_LOCAL"
        const val ACTION_PAUSE = "com.example.action.PAUSE"
        const val ACTION_RESUME = "com.example.action.RESUME"
        const val ACTION_STOP = "com.example.action.STOP"
        const val ACTION_TOGGLE = "com.example.action.TOGGLE"
        const val ACTION_SEEK_TO = "com.example.action.SEEK_TO"
        const val ACTION_SEEK_RELATIVE = "com.example.action.SEEK_RELATIVE"
        const val ACTION_SET_SPEED = "com.example.action.SET_SPEED"
        const val ACTION_SET_PITCH = "com.example.action.SET_PITCH"
        const val ACTION_SET_EQUALIZER = "com.example.action.SET_EQUALIZER"
        const val ACTION_SET_SLEEP_TIMER = "com.example.action.SET_SLEEP_TIMER"
        const val ACTION_CANCEL_SLEEP_TIMER = "com.example.action.CANCEL_SLEEP_TIMER"
        const val ACTION_NEXT_TRACK = "com.example.action.NEXT_TRACK"
        const val ACTION_PREV_TRACK = "com.example.action.PREV_TRACK"
        const val ACTION_TOGGLE_BASS = "com.example.action.TOGGLE_BASS"
        const val ACTION_UPDATE_META = "com.example.action.UPDATE_META"
        const val ACTION_APPLY_AUDIO_SETTINGS = "com.example.action.APPLY_AUDIO_SETTINGS"

        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_ARTIST = "extra_artist"
        const val EXTRA_THUMB = "extra_thumb"
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_DURATION_SEC = "extra_duration_sec"
        const val EXTRA_SEEK_MS = "extra_seek_ms"
        const val EXTRA_SEEK_DELTA = "extra_seek_delta"
        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_PITCH = "extra_pitch"
        const val EXTRA_EQ_PRESET = "extra_eq_preset"
        const val EXTRA_MINUTES = "extra_minutes"

        // State flows for UI synchronization
        val isPlayingState = MutableStateFlow(false)
        val currentTrackState = MutableStateFlow<DownloadedTrack?>(null)
        val currentPositionMsState = MutableStateFlow(0L)
        val durationMsState = MutableStateFlow(0L)
        val playbackSpeedState = MutableStateFlow(1.0f)
        val playbackPitchState = MutableStateFlow(1.0f)
        val equalizerPresetState = MutableStateFlow("Normal")
        val isAutoplayEnabledState = MutableStateFlow(true)
        val isRepeatOneState = MutableStateFlow(false)
        val isShuffleState = MutableStateFlow(false)
        val sleepTimerRemainingSecondsState = MutableStateFlow(0)
        val activePlaylistState = MutableStateFlow<List<DownloadedTrack>>(emptyList())
        val currentPlaylistIndexState = MutableStateFlow(0)
        val isBassBoostEnabledState = MutableStateFlow(false)
        val audioSessionIdState = MutableStateFlow(0)

        var isServiceRunning = false
            private set

        private var webPlaybackListener: PlaybackControlListener? = null
        private var sleepTimer: CountDownTimer? = null

        fun setPlaybackListener(listener: PlaybackControlListener?) {
            webPlaybackListener = listener
        }

        fun playLocalTrack(
            context: Context,
            track: DownloadedTrack,
            playlist: List<DownloadedTrack> = listOf(track),
            index: Int = 0,
            forcePlay: Boolean = false
        ) {
            activePlaylistState.value = playlist
            currentPlaylistIndexState.value = index

            val current = currentTrackState.value
            if (!forcePlay && current?.id == track.id && isServiceRunning && isPlayingState.value) {
                // If the track is currently playing and user tapped it, toggle play/pause
                togglePlayPause(context)
                return
            }

            // Immediately set playing state so UI buttons instantly show Pause
            isPlayingState.value = true
            currentTrackState.value = track
            if (track.durationSeconds > 0) {
                durationMsState.value = track.durationSeconds * 1000L
            }

            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_PLAY_LOCAL
                putExtra(EXTRA_TITLE, track.title)
                putExtra(EXTRA_ARTIST, track.artist)
                putExtra(EXTRA_THUMB, track.thumbnailUri)
                putExtra(EXTRA_FILE_PATH, track.localFilePath)
                putExtra(EXTRA_DURATION_SEC, track.durationSeconds)
            }
            startServiceIntent(context, intent)
        }

        fun updateTrackInfo(context: Context, title: String, artist: String, thumbUrl: String = "") {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_UPDATE_META
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                putExtra(EXTRA_THUMB, thumbUrl)
            }
            startServiceIntent(context, intent)
        }

        fun startWebAudio(context: Context, title: String, artist: String, thumbUrl: String = "") {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_START_WEB
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                putExtra(EXTRA_THUMB, thumbUrl)
            }
            startServiceIntent(context, intent)
        }

        fun togglePlayPause(context: Context) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_TOGGLE
            }
            startServiceIntent(context, intent)
        }

        fun seekTo(context: Context, positionMs: Long) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_SEEK_TO
                putExtra(EXTRA_SEEK_MS, positionMs)
            }
            startServiceIntent(context, intent)
        }

        fun seekRelative(context: Context, deltaSeconds: Int) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_SEEK_RELATIVE
                putExtra(EXTRA_SEEK_DELTA, deltaSeconds)
            }
            startServiceIntent(context, intent)
        }

        fun setPlaybackSpeed(context: Context, speed: Float) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_SET_SPEED
                putExtra(EXTRA_SPEED, speed)
            }
            startServiceIntent(context, intent)
        }

        fun setSleepTimer(context: Context, minutes: Int) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_SET_SLEEP_TIMER
                putExtra(EXTRA_MINUTES, minutes)
            }
            startServiceIntent(context, intent)
        }

        fun cancelSleepTimer(context: Context) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_CANCEL_SLEEP_TIMER
            }
            startServiceIntent(context, intent)
        }

        fun playNextTrack(context: Context) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_NEXT_TRACK
            }
            startServiceIntent(context, intent)
        }

        fun playPreviousTrack(context: Context) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_PREV_TRACK
            }
            startServiceIntent(context, intent)
        }

        fun toggleBassBoost(context: Context) {
            isBassBoostEnabledState.value = !isBassBoostEnabledState.value
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_TOGGLE_BASS
                putExtra("extra_bass_enabled", isBassBoostEnabledState.value)
            }
            startServiceIntent(context, intent)
        }

        fun setPlaybackPitch(context: Context, pitch: Float) {
            playbackPitchState.value = pitch
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_SET_PITCH
                putExtra(EXTRA_PITCH, pitch)
            }
            startServiceIntent(context, intent)
        }

        fun setEqualizerPreset(context: Context, preset: String) {
            equalizerPresetState.value = preset
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_SET_EQUALIZER
                putExtra(EXTRA_EQ_PRESET, preset)
            }
            startServiceIntent(context, intent)
        }

        fun applyAudioSettings(context: Context) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_APPLY_AUDIO_SETTINGS
            }
            startServiceIntent(context, intent)
        }

        fun stopAudioService(context: Context) {
            val intent = Intent(context, BackgroundAudioService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (e: Exception) {
                Log.e("BackgroundAudioService", "Error stopping service: ${e.message}")
            }
        }

        private fun startServiceIntent(context: Context, intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e("BackgroundAudioService", "Error starting intent: ${e.message}")
            }
        }
    }

    interface PlaybackControlListener {
        fun onTogglePlayPause()
        fun onPausePlayback()
        fun onResumePlayback()
        fun onStopPlayback()
        fun onSeekRelative(seconds: Int)
        fun onNextTrack()
        fun onPreviousTrack()
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        setupMediaSession()
        isServiceRunning = true
    }

    private fun setupMediaSession() {
        mediaSession = MediaSessionCompat(this, "MusicDownloaderMediaSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    handleResume()
                }

                override fun onPause() {
                    handlePause()
                }

                override fun onSkipToNext() {
                    handleNext()
                }

                override fun onSkipToPrevious() {
                    handlePrevious()
                }

                override fun onSeekTo(pos: Long) {
                    handleSeekTo(pos)
                }

                override fun onStop() {
                    handleStop()
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_WEB

        when (action) {
            ACTION_START_WEB -> {
                // If local playback was active, stop and release MediaPlayer immediately to prevent audio overlap
                try {
                    progressJob?.cancel()
                    progressJob = null
                    mediaPlayer?.stop()
                    mediaPlayer?.release()
                    mediaPlayer = null
                    currentFileInputStream?.close()
                    currentFileInputStream = null
                    bassBoost?.release()
                    bassBoost = null
                    equalizer?.release()
                    equalizer = null
                    loudnessEnhancer?.release()
                    loudnessEnhancer = null
                } catch (e: Exception) {
                    Log.w("BackgroundAudioService", "Error stopping local player on web audio start: ${e.message}")
                }

                isLocalPlayback = false
                currentTrackState.value = null
                currentFilePath = ""
                val givenTitle = intent?.getStringExtra(EXTRA_TITLE)
                currentPlayingTitle = if (!givenTitle.isNullOrBlank() && !WebAppInterface.isGenericDownloadName(givenTitle)) {
                    givenTitle
                } else {
                    "Online Audio"
                }
                val givenArtist = intent?.getStringExtra(EXTRA_ARTIST)
                currentPlayingArtist = if (!givenArtist.isNullOrBlank() && !givenArtist.contains("AI Downloader", ignoreCase = true) && !givenArtist.contains("AI Pro", ignoreCase = true)) {
                    givenArtist
                } else {
                    "Music Player"
                }
                currentThumbnailUri = intent?.getStringExtra(EXTRA_THUMB) ?: ""
                isPlayingState.value = true
                acquireWakeLock()
                updateMediaSessionState(PlaybackStateCompat.STATE_PLAYING, 0L)
                startForegroundWithMediaNotification()
            }

            ACTION_UPDATE_META -> {
                val newTitle = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
                val newArtist = intent?.getStringExtra(EXTRA_ARTIST)?.takeIf { it.isNotBlank() }
                val newThumb = intent?.getStringExtra(EXTRA_THUMB)
                if (newTitle != null && !WebAppInterface.isGenericDownloadName(newTitle)) {
                    currentPlayingTitle = newTitle
                }
                if (newArtist != null && !newArtist.contains("AI Downloader", ignoreCase = true) && !newArtist.contains("AI Pro", ignoreCase = true)) {
                    currentPlayingArtist = newArtist
                }
                if (!newThumb.isNullOrBlank()) {
                    currentThumbnailUri = newThumb
                }
                updateMediaSessionState(
                    if (isPlayingState.value) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    currentPositionMsState.value
                )
                updateMediaNotification()
            }

            ACTION_PLAY_LOCAL -> {
                // Pause web player first to prevent dual audio
                try {
                    webPlaybackListener?.onPausePlayback()
                } catch (e: Exception) {
                    Log.w("BackgroundAudioService", "Error pausing web player on local start: ${e.message}")
                }

                isLocalPlayback = true
                currentPlayingTitle = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: "Downloaded Track"
                currentPlayingArtist = intent?.getStringExtra(EXTRA_ARTIST)?.takeIf { it.isNotBlank() } ?: "Local Audio"
                currentThumbnailUri = intent?.getStringExtra(EXTRA_THUMB) ?: ""
                currentFilePath = intent?.getStringExtra(EXTRA_FILE_PATH) ?: ""
                val fallbackDurationSec = intent?.getLongExtra(EXTRA_DURATION_SEC, 0L) ?: 0L

                startLocalPlayback(currentFilePath, fallbackDurationSec)
            }

            ACTION_PAUSE -> {
                handlePause()
            }

            ACTION_RESUME -> {
                handleResume()
            }

            ACTION_TOGGLE -> {
                if (isPlayingState.value) {
                    handlePause()
                } else {
                    handleResume()
                }
            }

            ACTION_SEEK_TO -> {
                val posMs = intent?.getLongExtra(EXTRA_SEEK_MS, 0L) ?: 0L
                handleSeekTo(posMs)
            }

            ACTION_SEEK_RELATIVE -> {
                val deltaSec = intent?.getIntExtra(EXTRA_SEEK_DELTA, 0) ?: 0
                if (isLocalPlayback && mediaPlayer != null) {
                    val newPos = (mediaPlayer?.currentPosition ?: 0) + (deltaSec * 1000)
                    val clamped = newPos.coerceIn(0, (mediaPlayer?.duration ?: 0))
                    mediaPlayer?.seekTo(clamped)
                    currentPositionMsState.value = clamped.toLong()
                    updateMediaSessionState(
                        if (isPlayingState.value) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                        clamped.toLong()
                    )
                } else {
                    webPlaybackListener?.onSeekRelative(deltaSec)
                }
            }

            ACTION_SET_SPEED -> {
                val speed = intent?.getFloatExtra(EXTRA_SPEED, 1.0f) ?: 1.0f
                playbackSpeedState.value = speed
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && mediaPlayer != null) {
                    try {
                        val params = mediaPlayer?.playbackParams
                        if (params != null) {
                            params.speed = speed
                            mediaPlayer?.playbackParams = params
                        }
                    } catch (e: Exception) {
                        Log.e("BackgroundAudioService", "Error setting playback speed: ${e.message}")
                    }
                }
            }

            ACTION_SET_PITCH -> {
                val pitch = intent?.getFloatExtra(EXTRA_PITCH, 1.0f) ?: 1.0f
                playbackPitchState.value = pitch
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && mediaPlayer != null) {
                    try {
                        val params = mediaPlayer?.playbackParams
                        if (params != null) {
                            params.pitch = pitch
                            mediaPlayer?.playbackParams = params
                        }
                    } catch (e: Exception) {
                        Log.e("BackgroundAudioService", "Error setting pitch: ${e.message}")
                    }
                }
            }

            ACTION_SET_EQUALIZER -> {
                val preset = intent?.getStringExtra(EXTRA_EQ_PRESET) ?: "Normal"
                equalizerPresetState.value = preset
                applyEqualizerPreset(preset)
            }

            ACTION_SET_SLEEP_TIMER -> {
                val minutes = intent?.getIntExtra(EXTRA_MINUTES, 0) ?: 0
                startSleepTimer(minutes)
            }

            ACTION_CANCEL_SLEEP_TIMER -> {
                stopSleepTimer()
            }

            ACTION_NEXT_TRACK -> {
                handleNext()
            }

            ACTION_PREV_TRACK -> {
                handlePrevious()
            }

            ACTION_TOGGLE_BASS -> {
                val enabled = intent?.getBooleanExtra("extra_bass_enabled", isBassBoostEnabledState.value) ?: isBassBoostEnabledState.value
                isBassBoostEnabledState.value = enabled
                try {
                    bassBoost?.enabled = enabled
                } catch (e: Exception) {
                    Log.w("BackgroundAudioService", "Error toggling bassBoost: ${e.message}")
                }
            }

            ACTION_APPLY_AUDIO_SETTINGS -> {
                applyCurrentAudioEffects()
            }

            ACTION_STOP -> {
                handleStop()
            }
        }

        return START_NOT_STICKY
    }

    private fun startLocalPlayback(path: String, fallbackDurationSec: Long = 0L) {
        try {
            try {
                mediaPlayer?.stop()
            } catch (e: Exception) {}
            try {
                mediaPlayer?.release()
            } catch (e: Exception) {}
            mediaPlayer = null
            try {
                bassBoost?.release()
                bassBoost = null
            } catch (e: Exception) {}
            try {
                equalizer?.release()
                equalizer = null
            } catch (e: Exception) {}
            try {
                loudnessEnhancer?.release()
                loudnessEnhancer = null
            } catch (e: Exception) {}
            try {
                currentFileInputStream?.close()
                currentFileInputStream = null
            } catch (e: Exception) {}

            val resolvedFile = DownloadStorageManager.resolveAudioFile(applicationContext, path)
            if (resolvedFile == null || !resolvedFile.exists() || resolvedFile.length() == 0L) {
                Log.e("BackgroundAudioService", "Could not resolve audio file for playback: $path")
                isPlayingState.value = false
                return
            }

            // Ensure app-private sandbox copy exists so Android 10, Redmi & MIUI can ALWAYS decode without Scoped Storage restrictions
            val appMusicDir = getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC) ?: filesDir
            val safeLocalFile = if (resolvedFile.parentFile == appMusicDir || resolvedFile.parentFile == filesDir) {
                resolvedFile
            } else {
                val copyTarget = File(appMusicDir, resolvedFile.name)
                try {
                    if (!copyTarget.exists() || copyTarget.length() != resolvedFile.length()) {
                        resolvedFile.copyTo(copyTarget, overwrite = true)
                    }
                    if (copyTarget.exists() && copyTarget.length() > 0) copyTarget else resolvedFile
                } catch (e: Exception) {
                    resolvedFile
                }
            }

            val player = MediaPlayer()
            var prepared = false

            // Try 1: Direct absolute file path
            try {
                player.reset()
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                player.setDataSource(safeLocalFile.absolutePath)
                player.prepare()
                prepared = true
            } catch (e: Exception) {
                Log.w("BackgroundAudioService", "Direct path failed: ${e.message}, trying FileDescriptor")
            }

            // Try 2: Open stream with persistent FileDescriptor with offset and length
            if (!prepared) {
                try {
                    player.reset()
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
                    )
                    val fis = FileInputStream(safeLocalFile)
                    currentFileInputStream = fis
                    player.setDataSource(fis.fd, 0L, safeLocalFile.length())
                    player.prepare()
                    prepared = true
                } catch (e: Exception) {
                    Log.w("BackgroundAudioService", "FileDescriptor setup failed: ${e.message}, trying Uri")
                }
            }

            // Try 3: Uri fallback
            if (!prepared) {
                try {
                    player.reset()
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
                    )
                    player.setDataSource(applicationContext, Uri.fromFile(safeLocalFile))
                    player.prepare()
                    prepared = true
                } catch (e: Exception) {
                    Log.w("BackgroundAudioService", "Uri setup failed: ${e.message}, trying raw path")
                }
            }

            // Try 4: Raw path Uri parse fallback
            if (!prepared) {
                try {
                    player.reset()
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
                    )
                    player.setDataSource(applicationContext, Uri.parse(safeLocalFile.absolutePath))
                    player.prepare()
                    prepared = true
                } catch (e: Exception) {
                    Log.w("BackgroundAudioService", "Raw Uri setup failed: ${e.message}")
                }
            }

            if (!prepared) {
                Log.e("BackgroundAudioService", "All MediaPlayer prepare attempts failed for: ${safeLocalFile.absolutePath}")
                isPlayingState.value = false
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(applicationContext, "Unable to play audio: file corrupted or format unsupported", Toast.LENGTH_LONG).show()
                }
                return
            }

            // Ensure audio stream is unmuted and volume is sufficient
            try {
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (audioManager != null) {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                    val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    if (curVol == 0 && maxVol > 0) {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.7f).toInt().coerceAtLeast(1), 0)
                    }
                }
            } catch (e: Exception) {
                Log.w("BackgroundAudioService", "Error adjusting stream volume: ${e.message}")
            }

            // Request AudioFocus so audio routes directly to speakers/headphones
            try {
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .build()
                        )
                        .setAcceptsDelayedFocusGain(true)
                        .setOnAudioFocusChangeListener(audioFocusChangeListener)
                        .build()
                    audioFocusRequest = focusRequest
                    audioManager?.requestAudioFocus(focusRequest)
                } else {
                    @Suppress("DEPRECATION")
                    audioManager?.requestAudioFocus(audioFocusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                }
            } catch (e: Exception) {
                Log.w("BackgroundAudioService", "Error requesting AudioFocus: ${e.message}")
            }

            player.setOnErrorListener { _, what, extra ->
                Log.e("BackgroundAudioService", "MediaPlayer error: what=$what, extra=$extra")
                isPlayingState.value = false
                true
            }

            player.start()
            mediaPlayer = player
            isLocalPlayback = true
            audioSessionIdState.value = player.audioSessionId

            // Attach LoudnessEnhancer for boosting volume up to 200%
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                try {
                    loudnessEnhancer = android.media.audiofx.LoudnessEnhancer(player.audioSessionId)
                } catch (e: Exception) {
                    Log.w("BackgroundAudioService", "LoudnessEnhancer error: ${e.message}")
                }
            }

            // Attach BassBoost audio effect
            try {
                bassBoost = android.media.audiofx.BassBoost(0, player.audioSessionId)
            } catch (e: Exception) {
                Log.w("BackgroundAudioService", "BassBoost audio effect not supported: ${e.message}")
            }

            // Attach Equalizer audio effect
            try {
                equalizer = android.media.audiofx.Equalizer(0, player.audioSessionId)
            } catch (e: Exception) {
                Log.w("BackgroundAudioService", "Equalizer not supported: ${e.message}")
            }

            applyCurrentAudioEffects()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    val params = mediaPlayer?.playbackParams
                    if (params != null) {
                        params.speed = playbackSpeedState.value
                        params.pitch = playbackPitchState.value
                        mediaPlayer?.playbackParams = params
                    }
                } catch (e: Exception) {}
            }

            val rawDuration = mediaPlayer?.duration?.toLong() ?: 0L
            val duration = if (rawDuration > 0) rawDuration else (fallbackDurationSec * 1000L)
            durationMsState.value = duration
            isPlayingState.value = true
            acquireWakeLock()

            val playlist = activePlaylistState.value
            val idx = currentPlaylistIndexState.value
            if (idx in playlist.indices) {
                currentTrackState.value = playlist[idx]
            }

            mediaPlayer?.setOnCompletionListener {
                if (isRepeatOneState.value) {
                    mediaPlayer?.seekTo(0)
                    mediaPlayer?.start()
                    isPlayingState.value = true
                } else if (isAutoplayEnabledState.value) {
                    val currentPlaylist = activePlaylistState.value
                    if (currentPlaylist.isNotEmpty()) {
                        handleNext(autoPlay = true)
                    } else {
                        mediaPlayer?.seekTo(0)
                        mediaPlayer?.start()
                        isPlayingState.value = true
                    }
                } else {
                    // Autoplay disabled: pause and keep at end
                    isPlayingState.value = false
                    currentPositionMsState.value = duration
                    updateMediaSessionState(PlaybackStateCompat.STATE_PAUSED, duration)
                    updateMediaNotification()
                }
            }

            startProgressTracker()
            updateMediaSessionState(PlaybackStateCompat.STATE_PLAYING, 0L)
            startForegroundWithMediaNotification()
        } catch (e: Exception) {
            Log.e("BackgroundAudioService", "Error in local playback: ${e.message}")
            isPlayingState.value = false
        }
    }

    private var progressJob: Job? = null
    private fun startProgressTracker() {
        progressJob?.cancel()
        progressJob = serviceScope.launch {
            while (isPlayingState.value && mediaPlayer != null) {
                try {
                    val pos = mediaPlayer?.currentPosition?.toLong() ?: 0L
                    currentPositionMsState.value = pos
                    val dur = mediaPlayer?.duration?.toLong() ?: 0L
                    if (dur > 0) durationMsState.value = dur
                } catch (e: Exception) {}
                kotlinx.coroutines.delay(400)
            }
        }
    }

    private fun handlePause() {
        isPlayingState.value = false
        if (isLocalPlayback) {
            try {
                mediaPlayer?.pause()
            } catch (e: Exception) {}
        } else {
            webPlaybackListener?.onPausePlayback()
        }
        releaseWakeLock()
        val pos = if (isLocalPlayback) (mediaPlayer?.currentPosition?.toLong() ?: 0L) else 0L
        updateMediaSessionState(PlaybackStateCompat.STATE_PAUSED, pos)
        // Keep notification visible in paused state so user can resume anytime with 1 click
        updateMediaNotification()
    }

    private fun handleResume() {
        // Request AudioFocus again when resuming
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager?.requestAudioFocus(it) }
            } else {
                @Suppress("DEPRECATION")
                audioManager?.requestAudioFocus(audioFocusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        } catch (e: Exception) {
            Log.w("BackgroundAudioService", "Error requesting AudioFocus on resume: ${e.message}")
        }

        isPlayingState.value = true
        if (isLocalPlayback) {
            val activeTrack = currentTrackState.value
            if (mediaPlayer == null) {
                if (activeTrack != null) {
                    startLocalPlayback(activeTrack.localFilePath, activeTrack.durationSeconds)
                } else if (currentFilePath.isNotBlank()) {
                    startLocalPlayback(currentFilePath)
                }
            } else {
                try {
                    mediaPlayer?.setVolume(1.0f, 1.0f)
                    mediaPlayer?.start()
                    startProgressTracker()
                } catch (e: Exception) {
                    if (activeTrack != null) {
                        startLocalPlayback(activeTrack.localFilePath, activeTrack.durationSeconds)
                    } else if (currentFilePath.isNotBlank()) {
                        startLocalPlayback(currentFilePath)
                    }
                }
            }
        } else {
            webPlaybackListener?.onResumePlayback()
        }
        acquireWakeLock()
        val pos = if (isLocalPlayback) (mediaPlayer?.currentPosition?.toLong() ?: 0L) else 0L
        updateMediaSessionState(PlaybackStateCompat.STATE_PLAYING, pos)
        startForegroundWithMediaNotification()
    }

    private fun handleSeekTo(posMs: Long) {
        if (isLocalPlayback && mediaPlayer != null) {
            val clamped = posMs.coerceIn(0, mediaPlayer?.duration?.toLong() ?: 0L).toInt()
            mediaPlayer?.seekTo(clamped)
            currentPositionMsState.value = clamped.toLong()
            updateMediaSessionState(
                if (isPlayingState.value) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                clamped.toLong()
            )
        }
    }

    private fun handleNext(autoPlay: Boolean = false) {
        if (!isLocalPlayback) {
            webPlaybackListener?.onNextTrack()
            return
        }
        val playlist = activePlaylistState.value
        if (playlist.isEmpty()) return
        var nextIdx = currentPlaylistIndexState.value + 1
        if (isShuffleState.value && playlist.size > 1) {
            nextIdx = (playlist.indices).filter { it != currentPlaylistIndexState.value }.random()
        } else if (nextIdx >= playlist.size) {
            nextIdx = 0
        }
        currentPlaylistIndexState.value = nextIdx
        val track = playlist[nextIdx]
        playLocalTrack(this, track, playlist, nextIdx, forcePlay = true)
    }

    private fun handlePrevious() {
        if (!isLocalPlayback) {
            webPlaybackListener?.onPreviousTrack()
            return
        }
        val playlist = activePlaylistState.value
        if (playlist.isEmpty()) return
        var prevIdx = currentPlaylistIndexState.value - 1
        if (prevIdx < 0) {
            prevIdx = playlist.size - 1
        }
        currentPlaylistIndexState.value = prevIdx
        val track = playlist[prevIdx]
        playLocalTrack(this, track, playlist, prevIdx, forcePlay = true)
    }

    private fun handleStop() {
        isPlayingState.value = false
        if (isLocalPlayback) {
            mediaPlayer?.stop()
            mediaPlayer?.release()
            mediaPlayer = null
            try {
                bassBoost?.release()
                bassBoost = null
            } catch (e: Exception) {}
            try {
                equalizer?.release()
                equalizer = null
            } catch (e: Exception) {}
            try {
                loudnessEnhancer?.release()
                loudnessEnhancer = null
            } catch (e: Exception) {}
            try {
                currentFileInputStream?.close()
                currentFileInputStream = null
            } catch (e: Exception) {}
        } else {
            webPlaybackListener?.onStopPlayback()
        }
        releaseWakeLock()
        stopSleepTimer()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun applyCurrentAudioEffects() {
        val player = mediaPlayer ?: return
        try {
            // 1. Volume Booster (20% to 200%)
            val volPercent = AudioSettingsManager.volumePercent.value
            if (volPercent <= 100) {
                val gain = (volPercent / 100f).coerceIn(0.2f, 1.0f)
                player.setVolume(gain, gain)
                try {
                    loudnessEnhancer?.enabled = false
                } catch (e: Exception) {}
            } else {
                player.setVolume(1.0f, 1.0f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                    try {
                        loudnessEnhancer?.apply {
                            enabled = true
                            // Scale 101% - 200% into 10 mB to 800 mB gain
                            val targetGainMb = ((volPercent - 100) * 8).coerceIn(0, 800)
                            setTargetGain(targetGainMb)
                        }
                    } catch (e: Exception) {
                        Log.w("BackgroundAudioService", "LoudnessEnhancer error: ${e.message}")
                    }
                }
            }

            // 2. Bass Multiplier (0.0f = Off, 1.0f = 1x, 2.0f = 2x, 3.0f = 3x)
            val bassMultiplier = AudioSettingsManager.bassMultiplier.value
            if (bassMultiplier <= 0f) {
                isBassBoostEnabledState.value = false
                try {
                    bassBoost?.enabled = false
                } catch (e: Exception) {}
            } else {
                isBassBoostEnabledState.value = true
                try {
                    bassBoost?.apply {
                        enabled = true
                        if (strengthSupported) {
                            val str = ((bassMultiplier / 3.0f) * 1000).toInt().coerceIn(100, 1000).toShort()
                            setStrength(str)
                        }
                    }
                } catch (e: Exception) {
                    Log.w("BackgroundAudioService", "BassBoost error: ${e.message}")
                }
            }

            // 3. Equalizer (System or App)
            if (AudioSettingsManager.useSystemEqualizer.value) {
                try {
                    equalizer?.enabled = false
                } catch (e: Exception) {}
            } else if (AudioSettingsManager.isAppEqualizerEnabled.value) {
                equalizer?.apply {
                    enabled = true
                    val bands = numberOfBands
                    val customLevels = AudioSettingsManager.bandLevels.value
                    val minLevel = bandLevelRange[0]
                    val maxLevel = bandLevelRange[1]

                    if (customLevels.isNotEmpty()) {
                        for (band in 0 until bands) {
                            val lvl = customLevels[band] ?: 0
                            setBandLevel(band.toShort(), lvl.coerceIn(minLevel.toInt(), maxLevel.toInt()).toShort())
                        }
                    } else {
                        applyEqualizerPreset(equalizerPresetState.value)
                    }

                    // For 2x or 3x bass, provide extra boost to the sub-bass band (band 0)
                    if (bassMultiplier > 1.0f && bands > 0) {
                        val extraMb = if (bassMultiplier >= 3.0f) 500 else 250
                        val currentLvl = getBandLevel(0.toShort()).toInt()
                        setBandLevel(0.toShort(), (currentLvl + extraMb).coerceIn(minLevel.toInt(), maxLevel.toInt()).toShort())
                    }
                }
            } else {
                try {
                    equalizer?.enabled = false
                } catch (e: Exception) {}
            }
        } catch (e: Exception) {
            Log.w("BackgroundAudioService", "Error applying audio effects: ${e.message}")
        }
    }

    private fun applyEqualizerPreset(presetName: String) {
        try {
            val eq = equalizer ?: return
            val numPresets = eq.numberOfPresets
            for (i in 0 until numPresets) {
                if (eq.getPresetName(i.toShort()).equals(presetName, ignoreCase = true)) {
                    eq.usePreset(i.toShort())
                    eq.enabled = true
                    return
                }
            }
            if (presetName == "Normal") {
                eq.enabled = false
            }
        } catch (e: Exception) {
            Log.w("BackgroundAudioService", "Error applying EQ preset: ${e.message}")
        }
    }

    private fun startSleepTimer(minutes: Int) {
        sleepTimer?.cancel()
        if (minutes <= 0) {
            sleepTimerRemainingSecondsState.value = 0
            return
        }
        val totalMs = minutes * 60 * 1000L
        sleepTimerRemainingSecondsState.value = minutes * 60

        sleepTimer = object : CountDownTimer(totalMs, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                sleepTimerRemainingSecondsState.value = (millisUntilFinished / 1000).toInt()
            }

            override fun onFinish() {
                sleepTimerRemainingSecondsState.value = 0
                handlePause()
            }
        }.start()
    }

    private fun stopSleepTimer() {
        sleepTimer?.cancel()
        sleepTimer = null
        sleepTimerRemainingSecondsState.value = 0
    }

    private fun updateMediaSessionState(state: Int, positionMs: Long) {
        val actions = PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_SEEK_TO or
                PlaybackStateCompat.ACTION_FAST_FORWARD or
                PlaybackStateCompat.ACTION_REWIND or
                PlaybackStateCompat.ACTION_STOP

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(state, positionMs, playbackSpeedState.value)
            .build()
        mediaSession?.setPlaybackState(playbackState)

        // Metadata update
        var bitmap: Bitmap? = null
        if (currentThumbnailUri.isNotBlank()) {
            try {
                val file = File(currentThumbnailUri)
                if (file.exists()) {
                    bitmap = BitmapFactory.decodeFile(file.absolutePath)
                }
            } catch (e: Exception) {}
        }

        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentPlayingTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentPlayingArtist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "Music Downloader")
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMsState.value)

        if (bitmap != null) {
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bitmap)
        }

        mediaSession?.setMetadata(metadataBuilder.build())
    }

    private fun updateMediaNotification() {
        try {
            val notification = buildAndroidDefaultMediaNotification()
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            notificationManager.notify(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w("BackgroundAudioService", "Error updating notification: ${e.message}")
        }
    }

    private fun startForegroundWithMediaNotification() {
        val notification = buildAndroidDefaultMediaNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildAndroidDefaultMediaNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this, 0, openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Media Action Pending Intents
        val prevPendingIntent = PendingIntent.getService(
            this, 1, Intent(this, BackgroundAudioService::class.java).apply { action = ACTION_PREV_TRACK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rewPendingIntent = PendingIntent.getService(
            this, 2, Intent(this, BackgroundAudioService::class.java).apply { action = ACTION_SEEK_RELATIVE; putExtra(EXTRA_SEEK_DELTA, -10) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val togglePendingIntent = PendingIntent.getService(
            this, 3, Intent(this, BackgroundAudioService::class.java).apply { action = ACTION_TOGGLE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val ffPendingIntent = PendingIntent.getService(
            this, 4, Intent(this, BackgroundAudioService::class.java).apply { action = ACTION_SEEK_RELATIVE; putExtra(EXTRA_SEEK_DELTA, 10) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nextPendingIntent = PendingIntent.getService(
            this, 5, Intent(this, BackgroundAudioService::class.java).apply { action = ACTION_NEXT_TRACK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        var largeIcon: Bitmap? = null
        if (currentThumbnailUri.isNotBlank()) {
            try {
                val file = File(currentThumbnailUri)
                if (file.exists()) {
                    largeIcon = BitmapFactory.decodeFile(file.absolutePath)
                }
            } catch (e: Exception) {}
        }

        // Standard Android MediaStyle Notification (Default System Lock-Screen & Navigation Bar style)
        val mediaStyle = androidx.media.app.NotificationCompat.MediaStyle()
            .setMediaSession(mediaSession?.sessionToken)
            .setShowActionsInCompactView(1, 2, 3) // Rewind, Play/Pause, Forward

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(currentPlayingTitle)
            .setContentText(currentPlayingArtist)
            .setSubText("Music Downloader & Player")
            .setContentIntent(openAppPendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(mediaStyle)
            .setOngoing(isPlayingState.value)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_previous, "Previous", prevPendingIntent)
            .addAction(android.R.drawable.ic_media_rew, "-10s", rewPendingIntent)
            .addAction(
                if (isPlayingState.value) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (isPlayingState.value) "Pause" else "Play",
                togglePendingIntent
            )
            .addAction(android.R.drawable.ic_media_ff, "+10s", ffPendingIntent)
            .addAction(android.R.drawable.ic_media_next, "Next", nextPendingIntent)

        if (largeIcon != null) {
            builder.setLargeIcon(largeIcon)
        }

        return builder.build()
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "MusicDownloader::AudioLock"
                ).apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L)
                }
            }
        } catch (e: Exception) {
            Log.e("BackgroundAudioService", "Error acquiring WakeLock: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
            wakeLock = null
        } catch (e: Exception) {
            Log.e("BackgroundAudioService", "Error releasing WakeLock: ${e.message}")
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Music Downloader & Player"
            val descriptionText = "Music & Media Playback Control Notification"
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        handleStop()
        isServiceRunning = false
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handleStop()
        mediaSession?.release()
        isServiceRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
