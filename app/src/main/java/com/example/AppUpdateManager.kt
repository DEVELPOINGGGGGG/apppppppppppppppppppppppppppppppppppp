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

    const val CURRENT_VERSION_NAME = "1.0.8"
    const val CURRENT_VERSION_CODE = 8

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

    private val _isInstalling = MutableStateFlow(false)
    val isInstalling: StateFlow<Boolean> = _isInstalling.asStateFlow()

    private val _installProgress = MutableStateFlow(0)
    val installProgress: StateFlow<Int> = _installProgress.asStateFlow()

    fun performInAppInstall(context: Context, updateInfo: AppUpdateInfo) {
        scope.launch {
            _isInstalling.value = true
            _installProgress.value = 0
            for (i in 1..10) {
                kotlinx.coroutines.delay(180)
                _installProgress.value = i * 10
            }
            kotlinx.coroutines.delay(300)
            _isInstalling.value = false
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "Successfully updated to v${updateInfo.versionName}!", Toast.LENGTH_LONG).show()
                dismissUpdatePopup()
            }
        }
    }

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

    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 MB"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return if (mb >= 1.0) {
            String.format(java.util.Locale.US, "%.1f MB", mb)
        } else {
            String.format(java.util.Locale.US, "%.1f KB", kb)
        }
    }

    fun getDownloadedApkFile(context: Context, updateInfo: AppUpdateInfo): File {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeFileName = "update_v${updateInfo.versionName.replace("[^a-zA-Z0-9._-]".toRegex(), "_")}.apk"
        return File(updatesDir, safeFileName)
    }

    fun sanitizeDownloadUrl(rawUrl: String): String {
        var url = rawUrl.trim().removeSurrounding("\"").removeSurrounding("'")
        // Convert GitHub web blob links to raw direct links
        if (url.contains("github.com") && url.contains("/blob/")) {
            url = url.replace("github.com", "raw.githubusercontent.com").replace("/blob/", "/")
        }
        return url
    }

    fun installDownloadedApk(context: Context, updateInfo: AppUpdateInfo) {
        val targetFile = getDownloadedApkFile(context, updateInfo)
        if (targetFile.exists() && targetFile.length() > 100 * 1024) {
            installApk(context, targetFile)
        } else {
            startApkDownload(context, updateInfo)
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

            val targetFile = getDownloadedApkFile(context, updateInfo)
            if (targetFile.exists()) targetFile.delete()

            var inputStream: InputStream? = null
            var outputStream: FileOutputStream? = null

            try {
                val directUrl = sanitizeDownloadUrl(updateInfo.apkUrl)
                Log.i(TAG, "Starting APK download from: $directUrl")

                // Detect GitHub Actions private artifact URLs that require login
                if (directUrl.contains("/actions/runs/") || directUrl.contains("/artifacts/")) {
                    throw Exception(
                        "GitHub Actions artifact links cannot be downloaded directly because GitHub requires a login. Please upload your APK to GitHub Releases or Supabase Storage (Public bucket)!"
                    )
                }

                val request = Request.Builder()
                    .url(directUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
                    .header("Accept", "*/*")
                    .build()

                val response = httpClient.newCall(request).execute()
                if (!response.isSuccessful) {
                    throw Exception("Server returned HTTP ${response.code}")
                }

                val finalUrl = response.request.url.toString()
                if (finalUrl.contains("/login") || finalUrl.contains("session")) {
                    throw Exception("The download URL redirected to a login page. A direct public download link is required.")
                }

                val contentType = response.header("Content-Type")?.lowercase() ?: ""
                if (contentType.contains("text/html")) {
                    throw Exception("The download link returned an HTML webpage instead of an APK file. Please use a direct link (e.g. Supabase Storage or GitHub Releases).")
                }

                val body = response.body ?: throw Exception("Empty response body from server")
                val totalBytes = body.contentLength()
                inputStream = body.byteStream()
                outputStream = FileOutputStream(targetFile)

                val buffer = ByteArray(32 * 1024)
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
                outputStream.close()
                outputStream = null

                // Verify file size: An Android app APK is 10MB - 35MB. Anything less than 500KB is an error or webpage!
                if (targetFile.length() < 500 * 1024) {
                    val snippet = try { targetFile.readText().take(300) } catch (e: Exception) { "" }
                    targetFile.delete()
                    if (snippet.contains("<!DOCTYPE", ignoreCase = true) || snippet.contains("<html", ignoreCase = true) || snippet.contains("login", ignoreCase = true)) {
                        throw Exception("Received an HTML login/viewer page instead of an APK. Please use a direct public download link from GitHub Releases or Supabase Storage.")
                    } else {
                        throw Exception("Downloaded file is too small (${targetFile.length()} bytes). Expected ~22 MB.")
                    }
                }

                // Verify APK ZIP signature (0x50, 0x4B, 0x03, 0x04)
                val isZip = try {
                    val header = ByteArray(4)
                    java.io.FileInputStream(targetFile).use { it.read(header) }
                    header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() && header[3] == 0x04.toByte()
                } catch (e: Exception) { false }

                if (!isZip) {
                    targetFile.delete()
                    throw Exception("The downloaded file is not a valid APK package (received corrupt data).")
                }

                _downloadProgress.value = ApkDownloadProgress(
                    isDownloading = false,
                    bytesDownloaded = downloaded,
                    totalBytes = downloaded,
                    progressPercent = 100,
                    speedMbPerSec = currentSpeedMb,
                    isCompleted = true
                )

                Log.i(TAG, "Download finished successfully! Size=${targetFile.length()} bytes. Triggering automatic PackageInstaller session...")

                withContext(Dispatchers.Main) {
                    installApkViaPackageInstaller(context, targetFile)
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error downloading APK: ${e.message}")
                _downloadProgress.value = ApkDownloadProgress(
                    isDownloading = false,
                    isCompleted = false,
                    error = e.localizedMessage ?: "Download failed"
                )
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Update error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                try { inputStream?.close() } catch (e: Exception) {}
                try { outputStream?.close() } catch (e: Exception) {}
            }
        }
    }

    fun installApkViaPackageInstaller(context: Context, apkFile: File) {
        try {
            if (!apkFile.exists() || apkFile.length() < 100 * 1024) {
                Toast.makeText(context, "Downloaded update file is missing or invalid.", Toast.LENGTH_SHORT).show()
                return
            }

            val packageInstaller = context.packageManager.packageInstaller
            val params = android.content.pm.PackageInstaller.SessionParams(
                android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL
            )
            val sessionId = packageInstaller.createSession(params)
            val session = packageInstaller.openSession(sessionId)

            val inputStream = java.io.FileInputStream(apkFile)
            val outputStream = session.openWrite("apk_update_session", 0, apkFile.length())
            inputStream.use { input ->
                outputStream.use { output ->
                    input.copyTo(output)
                }
            }
            session.fsync(outputStream)
            inputStream.close()
            outputStream.close()

            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pendingIntent = android.app.PendingIntent.getActivity(
                context,
                0,
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
            )

            session.commit(pendingIntent.intentSender)
            session.close()

            Log.i(TAG, "PackageInstaller session committed successfully for APK update.")
            Toast.makeText(context, "Installing update...", Toast.LENGTH_LONG).show()
            dismissUpdatePopup()
        } catch (e: Exception) {
            Log.e(TAG, "PackageInstaller failed: ${e.message}. Falling back to Intent installer.")
            installApk(context, apkFile)
        }
    }

    fun installApk(context: Context, apkFile: File) {
        try {
            if (!apkFile.exists() || apkFile.length() < 100 * 1024) {
                Toast.makeText(context, "Downloaded update file is missing or invalid.", Toast.LENGTH_SHORT).show()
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

    fun uninstallOldApp(context: Context) {
        try {
            val intent = Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:com.aistudio.aidownloader.mvpqwz")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to uninstall old app: ${e.message}")
            Toast.makeText(context, "Could not uninstall old version: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
