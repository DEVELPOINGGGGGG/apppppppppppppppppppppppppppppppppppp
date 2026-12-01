package com.example

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.audiofx.AudioEffect
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

object AudioSettingsManager {
    private const val PREFS_NAME = "audio_and_app_settings"

    private const val KEY_VOLUME_PERCENT = "volume_percent"
    private const val KEY_BASS_MULTIPLIER = "bass_multiplier"
    private const val KEY_USE_SYSTEM_EQ = "use_system_eq"
    private const val KEY_APP_EQ_ENABLED = "app_eq_enabled"
    private const val KEY_EQ_PRESET_INDEX = "eq_preset_index"
    private const val KEY_EQ_BAND_LEVELS = "eq_band_levels"

    private const val KEY_NOTIFY_DOWNLOAD_STARTED = "notify_download_started"
    private const val KEY_NOTIFY_DOWNLOAD_DONE = "notify_download_done"
    private const val KEY_NOTIFY_NEXT_TRACK = "notify_next_track"

    private const val KEY_ANIMATION_LEVEL = "downloads_bg_animation_level"
    private const val KEY_MULTI_THREAD_BOOST = "multi_thread_speed_booster"
    private const val KEY_OVERLAY_DOWNLOAD_METHOD = "overlay_download_method"

    enum class AnimationLevel {
        LOW, MED, HIGH
    }

    enum class OverlayDownloadMethod {
        YT_DLP, WEBSITE
    }

    // StateFlows for UI and BackgroundAudioService
    private val _volumePercent = MutableStateFlow(100)
    val volumePercent: StateFlow<Int> = _volumePercent.asStateFlow()

    private val _bassMultiplier = MutableStateFlow(1.0f) // 0f (Off), 1.0f (1x), 2.0f (2x), 3.0f (3x)
    val bassMultiplier: StateFlow<Float> = _bassMultiplier.asStateFlow()

    private val _useSystemEqualizer = MutableStateFlow(false)
    val useSystemEqualizer: StateFlow<Boolean> = _useSystemEqualizer.asStateFlow()

    private val _isAppEqualizerEnabled = MutableStateFlow(true)
    val isAppEqualizerEnabled: StateFlow<Boolean> = _isAppEqualizerEnabled.asStateFlow()

    private val _equalizerPresetIndex = MutableStateFlow(0)
    val equalizerPresetIndex: StateFlow<Int> = _equalizerPresetIndex.asStateFlow()

    private val _bandLevels = MutableStateFlow<Map<Int, Int>>(emptyMap())
    val bandLevels: StateFlow<Map<Int, Int>> = _bandLevels.asStateFlow()

    private val _notifyDownloadStarted = MutableStateFlow(true)
    val notifyDownloadStarted: StateFlow<Boolean> = _notifyDownloadStarted.asStateFlow()

    private val _notifyDownloadDone = MutableStateFlow(true)
    val notifyDownloadDone: StateFlow<Boolean> = _notifyDownloadDone.asStateFlow()

    private val _notifyNextTrack = MutableStateFlow(true)
    val notifyNextTrack: StateFlow<Boolean> = _notifyNextTrack.asStateFlow()

    private val _animationLevel = MutableStateFlow(AnimationLevel.MED)
    val animationLevel: StateFlow<AnimationLevel> = _animationLevel.asStateFlow()

    private val _multiThreadBoostEnabled = MutableStateFlow(true)
    val multiThreadBoostEnabled: StateFlow<Boolean> = _multiThreadBoostEnabled.asStateFlow()

    private val _overlayDownloadMethod = MutableStateFlow(OverlayDownloadMethod.YT_DLP)
    val overlayDownloadMethod: StateFlow<OverlayDownloadMethod> = _overlayDownloadMethod.asStateFlow()

    private var isInitialized = false

    fun init(context: Context) {
        if (isInitialized) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        _volumePercent.value = prefs.getInt(KEY_VOLUME_PERCENT, 100).coerceIn(20, 200)
        _bassMultiplier.value = prefs.getFloat(KEY_BASS_MULTIPLIER, 1.0f).coerceIn(0.0f, 3.0f)
        _useSystemEqualizer.value = prefs.getBoolean(KEY_USE_SYSTEM_EQ, false)
        _isAppEqualizerEnabled.value = prefs.getBoolean(KEY_APP_EQ_ENABLED, true)
        _equalizerPresetIndex.value = prefs.getInt(KEY_EQ_PRESET_INDEX, 0)

        val bandLevelsJson = prefs.getString(KEY_EQ_BAND_LEVELS, "{}") ?: "{}"
        try {
            val json = JSONObject(bandLevelsJson)
            val map = mutableMapOf<Int, Int>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key.toInt()] = json.getInt(key)
            }
            _bandLevels.value = map
        } catch (e: Exception) {
            _bandLevels.value = emptyMap()
        }

        _notifyDownloadStarted.value = prefs.getBoolean(KEY_NOTIFY_DOWNLOAD_STARTED, true)
        _notifyDownloadDone.value = prefs.getBoolean(KEY_NOTIFY_DOWNLOAD_DONE, true)
        _notifyNextTrack.value = prefs.getBoolean(KEY_NOTIFY_NEXT_TRACK, true)

        val savedAnim = prefs.getString(KEY_ANIMATION_LEVEL, AnimationLevel.MED.name) ?: AnimationLevel.MED.name
        _animationLevel.value = try {
            AnimationLevel.valueOf(savedAnim)
        } catch (_: Exception) {
            AnimationLevel.MED
        }
        _multiThreadBoostEnabled.value = prefs.getBoolean(KEY_MULTI_THREAD_BOOST, true)

        val savedMethod = prefs.getString(KEY_OVERLAY_DOWNLOAD_METHOD, OverlayDownloadMethod.YT_DLP.name)
            ?: OverlayDownloadMethod.YT_DLP.name
        _overlayDownloadMethod.value = try {
            OverlayDownloadMethod.valueOf(savedMethod)
        } catch (_: Exception) {
            OverlayDownloadMethod.YT_DLP
        }

        isInitialized = true
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun setVolumePercent(context: Context, percent: Int) {
        val clamped = percent.coerceIn(20, 200)
        _volumePercent.value = clamped
        getPrefs(context).edit().putInt(KEY_VOLUME_PERCENT, clamped).apply()
        BackgroundAudioService.applyAudioSettings(context)
    }

    fun setBassMultiplier(context: Context, multiplier: Float) {
        val clamped = multiplier.coerceIn(0.0f, 3.0f)
        _bassMultiplier.value = clamped
        getPrefs(context).edit().putFloat(KEY_BASS_MULTIPLIER, clamped).apply()
        BackgroundAudioService.applyAudioSettings(context)
    }

    fun setUseSystemEqualizer(context: Context, enabled: Boolean) {
        _useSystemEqualizer.value = enabled
        getPrefs(context).edit().putBoolean(KEY_USE_SYSTEM_EQ, enabled).apply()
        BackgroundAudioService.applyAudioSettings(context)
    }

    fun setAppEqualizerEnabled(context: Context, enabled: Boolean) {
        _isAppEqualizerEnabled.value = enabled
        getPrefs(context).edit().putBoolean(KEY_APP_EQ_ENABLED, enabled).apply()
        BackgroundAudioService.applyAudioSettings(context)
    }

    fun setEqualizerPresetIndex(context: Context, index: Int) {
        _equalizerPresetIndex.value = index
        getPrefs(context).edit().putInt(KEY_EQ_PRESET_INDEX, index).apply()

        val presetBands = when (index) {
            1 -> mapOf(0 to 800, 1 to 500, 2 to 0, 3 to 200, 4 to 300)     // Bass Boost (+8dB sub-bass)
            2 -> mapOf(0 to 600, 1 to 300, 2 to -100, 3 to 400, 4 to 500)  // Rock
            3 -> mapOf(0 to 200, 1 to 400, 2 to 100, 3 to -100, 4 to 200)  // Pop
            4 -> mapOf(0 to 400, 1 to 200, 2 to 0, 3 to 300, 4 to 400)     // Jazz
            5 -> mapOf(0 to 700, 1 to 400, 2 to 0, 3 to 300, 4 to 600)     // Electronic
            6 -> mapOf(0 to -200, 1 to 100, 2 to 500, 3 to 600, 4 to 200)  // Vocal
            else -> mapOf(0 to 0, 1 to 0, 2 to 0, 3 to 0, 4 to 0)          // Flat
        }

        _bandLevels.value = presetBands
        try {
            val json = JSONObject()
            presetBands.forEach { (k, v) -> json.put(k.toString(), v) }
            getPrefs(context).edit().putString(KEY_EQ_BAND_LEVELS, json.toString()).apply()
        } catch (e: Exception) {}

        BackgroundAudioService.applyAudioSettings(context)
    }

    fun setBandLevel(context: Context, band: Int, level: Int) {
        val updated = _bandLevels.value.toMutableMap()
        updated[band] = level
        _bandLevels.value = updated
        try {
            val json = JSONObject()
            updated.forEach { (k, v) -> json.put(k.toString(), v) }
            getPrefs(context).edit().putString(KEY_EQ_BAND_LEVELS, json.toString()).apply()
        } catch (e: Exception) {}
        BackgroundAudioService.applyAudioSettings(context)
    }

    fun setNotifyDownloadStarted(context: Context, enabled: Boolean) {
        _notifyDownloadStarted.value = enabled
        getPrefs(context).edit().putBoolean(KEY_NOTIFY_DOWNLOAD_STARTED, enabled).apply()
    }

    fun setNotifyDownloadDone(context: Context, enabled: Boolean) {
        _notifyDownloadDone.value = enabled
        getPrefs(context).edit().putBoolean(KEY_NOTIFY_DOWNLOAD_DONE, enabled).apply()
    }

    fun setNotifyNextTrack(context: Context, enabled: Boolean) {
        _notifyNextTrack.value = enabled
        getPrefs(context).edit().putBoolean(KEY_NOTIFY_NEXT_TRACK, enabled).apply()
    }

    fun setAnimationLevel(context: Context, level: AnimationLevel) {
        _animationLevel.value = level
        getPrefs(context).edit().putString(KEY_ANIMATION_LEVEL, level.name).apply()
    }

    fun setMultiThreadBoostEnabled(context: Context, enabled: Boolean) {
        _multiThreadBoostEnabled.value = enabled
        getPrefs(context).edit().putBoolean(KEY_MULTI_THREAD_BOOST, enabled).apply()
    }

    fun setOverlayDownloadMethod(context: Context, method: OverlayDownloadMethod) {
        _overlayDownloadMethod.value = method
        getPrefs(context).edit().putString(KEY_OVERLAY_DOWNLOAD_METHOD, method.name).apply()
    }

    fun launchSystemEqualizer(context: Context, audioSessionId: Int) {
        try {
            val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
            } else {
                Toast.makeText(context, "No system equalizer app found on this device. Using App Equalizer.", Toast.LENGTH_LONG).show()
                setUseSystemEqualizer(context, false)
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Unable to launch system equalizer: ${e.localizedMessage ?: "Unknown error"}", Toast.LENGTH_SHORT).show()
            setUseSystemEqualizer(context, false)
        }
    }
}
