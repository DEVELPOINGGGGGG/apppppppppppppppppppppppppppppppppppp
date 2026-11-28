package com.example

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val apkUrl: String,
    val releaseNotes: String
)

data class ApkDownloadProgress(
    val isDownloading: Boolean = false,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val progressPercent: Int = 0,
    val speedMbPerSec: Float = 0f,
    val isCompleted: Boolean = false,
    val error: String? = null
)

object AppUpdateManager {
    private const val TAG = "AppUpdateManager"

    const val CURRENT_VERSION_NAME = "1.0.1"
    const val CURRENT_VERSION_CODE = 2

    const val SUPABASE_URL = "https://twxdmzkwrntwipnambko.supabase.co"
    const val SUPABASE_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InR3eGRtemt3cm50d2lwbmFtYmtvIiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODQ0MDU1MDQsImV4cCI6MjA5OTk4MTUwNH0.mBbsr6fstbffXL00x8z92qEMSm_rPF60tGEx97NNtnw"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _isCheckingUpdates = MutableStateFlow(false)
    val isCheckingUpdates: StateFlow<Boolean> = _isCheckingUpdates.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    val availableUpdate: StateFlow<AppUpdateInfo?> = _availableUpdate.asStateFlow()

    private val _downloadProgress = MutableStateFlow(ApkDownloadProgress())
    val downloadProgress: StateFlow<ApkDownloadProgress> = _downloadProgress.asStateFlow()

    private var activeDownloadJob: Job? = null

    fun isOnline(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) {
            false
        }
    }

    fun dismissUpdatePopup() {
        _availableUpdate.value = null
    }

    suspend fun checkForUpdates(context: Context, isManual: Boolean = false): AppUpdateInfo? {
        if (!isOnline(context)) {
            Log.d(TAG, "Device is offline. Skipping update check.")
            if (isManual) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "You are currently offline. Please check your internet connection.", Toast.LENGTH_SHORT).show()
                }
            }
            return null
        }

        _isCheckingUpdates.value = true
        return try {
            withContext(Dispatchers.IO) {
                val endpoint = "$SUPABASE_URL/rest/v1/app_updates?select=*&order=id.desc&limit=1"
                val request = Request.Builder()
                    .url(endpoint)
                    .addHeader("apikey", SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $SUPABASE_ANON_KEY")
                    .get()
                    .build()

                val response = httpClient.newCall(request).execute()
                val responseBody = response.body?.string()

                if (!response.isSuccessful || responseBody.isNullOrBlank()) {
                    Log.w(TAG, "Update check failed: code=${response.code} body=$responseBody")
                    if (isManual) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Unable to check for updates right now.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@withContext null
                }

                val jsonArray = JSONArray(responseBody)
                if (jsonArray.length() == 0) {
                    Log.d(TAG, "No update records found in app_updates table.")
                    if (isManual) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "App is up to date (v$CURRENT_VERSION_NAME)", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@withContext null
                }

                val latestObj = jsonArray.getJSONObject(0)
                val serverVersionName = latestObj.optString("version_name", "").trim()
                val serverVersionCode = latestObj.optInt("version_code", 0)
                val apkUrl = latestObj.optString("apk_url", "").trim()
                val releaseNotes = latestObj.optString("release_notes", "Bug fixes and performance improvements")

                val isNewer = isServerVersionNewer(serverVersionName, serverVersionCode)

                if (isNewer && apkUrl.isNotBlank()) {
                    val updateInfo = AppUpdateInfo(
                        versionName = serverVersionName,
                        versionCode = serverVersionCode,
                        apkUrl = apkUrl,
                        releaseNotes = releaseNotes
                    )
                    _availableUpdate.value = updateInfo
                    Log.i(TAG, "New update available: v$serverVersionName ($apkUrl)")
                    updateInfo
                } else {
                    _availableUpdate.value = null
                    if (isManual) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Your app is up to date (v$CURRENT_VERSION_NAME)", Toast.LENGTH_SHORT).show()
                        }
                    }
                    null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking updates: ${e.message}")
            if (isManual) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Check update error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            null
        } finally {
            _isCheckingUpdates.value = false
        }
    }

    private fun isServerVersionNewer(serverVersionName: String, serverVersionCode: Int): Boolean {
        if (serverVersionCode > CURRENT_VERSION_CODE) return true
        if (serverVersionCode < CURRENT_VERSION_CODE && serverVersionCode > 0) return false

        // Compare semver string "1.0.2" vs "1.0.1"
        return try {
            val serverParts = serverVersionName.split(".").mapNotNull { it.trim().toIntOrNull() }
            val currentParts = CURRENT_VERSION_NAME.split(".").mapNotNull { it.trim().toIntOrNull() }

            val maxLen = maxOf(serverParts.size, currentParts.size)
            for (i in 0 until maxLen) {
                val s = serverParts.getOrElse(i) { 0 }
                val c = currentParts.getOrElse(i) { 0 }
                if (s > c) return true
                if (s < c) return false
            }
            false
        } catch (e: Exception) {
            serverVersionName != CURRENT_VERSION_NAME
        }
    }

    fun startApkDownload(context: Context, updateInfo: AppUpdateInfo) {
        activeDownloadJob?.cancel()
        activeDownloadJob = scope.launch {
            _downloadProgress.value = ApkDownloadProgress(
                isDownloading = true,
                bytesDownloaded = 0L,
                totalBytes = 0L,
                progressPercent = 0,
                speedMbPerSec = 0f,
                isCompleted = false
            )

            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeFileName = "update_v${updateInfo.versionName.replace("[^a-zA-Z0-9._-]".toRegex(), "_")}.apk"
            val targetFile = File(updatesDir, safeFileName)
            if (targetFile.exists()) targetFile.delete()

            var inputStream: InputStream? = null
            var outputStream: FileOutputStream? = null

            try {
                val request = Request.Builder()
                    .url(updateInfo.apkUrl)
                    .build()

                val response = httpClient.newCall(request).execute()
                if (!response.isSuccessful) {
                    throw Exception("Server returned HTTP ${response.code}")
                }

                val body = response.body ?: throw Exception("Empty response body from server")
                val totalBytes = body.contentLength()
                inputStream = body.byteStream()
                outputStream = FileOutputStream(targetFile)

                val buffer = ByteArray(16 * 1024)
                var bytesRead: Int
                var downloaded = 0L
                var lastSpeedCalcTime = System.currentTimeMillis()
                var bytesSinceLastCalc = 0L
                var currentSpeedMb = 0f

                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    outputStream.write(buffer, 0, bytesRead)
                    downloaded += bytesRead
                    bytesSinceLastCalc += bytesRead

                    val now = System.currentTimeMillis()
                    val dt = (now - lastSpeedCalcTime) / 1000f
                    if (dt >= 0.5f) {
                        currentSpeedMb = (bytesSinceLastCalc / (1024f * 1024f)) / dt
                        lastSpeedCalcTime = now
                        bytesSinceLastCalc = 0L
                    }

                    val percent = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100) else 0

                    _downloadProgress.value = ApkDownloadProgress(
                        isDownloading = true,
                        bytesDownloaded = downloaded,
                        totalBytes = totalBytes,
                        progressPercent = percent,
                        speedMbPerSec = currentSpeedMb,
                        isCompleted = false
                    )
                }

                outputStream.flush()

                _downloadProgress.value = ApkDownloadProgress(
                    isDownloading = false,
                    bytesDownloaded = downloaded,
                    totalBytes = totalBytes,
                    progressPercent = 100,
                    speedMbPerSec = currentSpeedMb,
                    isCompleted = true
                )

                Log.i(TAG, "Download finished! Size=${targetFile.length()} bytes. Prompting install...")

                withContext(Dispatchers.Main) {
                    installApk(context, targetFile)
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error downloading APK: ${e.message}")
                _downloadProgress.value = ApkDownloadProgress(
                    isDownloading = false,
                    isCompleted = false,
                    error = e.localizedMessage ?: "Download failed"
                )
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                try { inputStream?.close() } catch (e: Exception) {}
                try { outputStream?.close() } catch (e: Exception) {}
            }
        }
    }

    fun installApk(context: Context, apkFile: File) {
        try {
            if (!apkFile.exists() || apkFile.length() == 0L) {
                Toast.makeText(context, "Downloaded update file is missing or corrupted.", Toast.LENGTH_SHORT).show()
                return
            }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            context.startActivity(installIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch package installer: ${e.message}")
            Toast.makeText(context, "Install failed: ${e.localizedMessage ?: "Unknown error"}", Toast.LENGTH_LONG).show()
        }
    }
}
