package com.example

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class DownloadsViewModel(private val trackDao: TrackDao, private val context: Context) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _filterFavoritesOnly = MutableStateFlow(false)
    val filterFavoritesOnly: StateFlow<Boolean> = _filterFavoritesOnly.asStateFlow()

    private val _sortBy = MutableStateFlow(SortOption.DATE_DESC)
    val sortBy: StateFlow<SortOption> = _sortBy.asStateFlow()

    enum class SortOption {
        DATE_DESC, DATE_ASC, TITLE_ASC, DURATION_DESC, SIZE_DESC
    }

    val tracks: StateFlow<List<DownloadedTrack>> = combine(
        trackDao.getAllTracksFlow(),
        _searchQuery,
        _filterFavoritesOnly,
        _sortBy
    ) { allTracks, query, favOnly, sort ->
        var list = allTracks

        if (favOnly) {
            list = list.filter { it.isFavorite }
        }

        if (query.isNotBlank()) {
            list = list.filter {
                it.title.contains(query, ignoreCase = true) || it.artist.contains(query, ignoreCase = true)
            }
        }

        when (sort) {
            SortOption.DATE_DESC -> list.sortedByDescending { it.downloadDate }
            SortOption.DATE_ASC -> list.sortedBy { it.downloadDate }
            SortOption.TITLE_ASC -> list.sortedBy { it.title.lowercase() }
            SortOption.DURATION_DESC -> list.sortedByDescending { it.durationSeconds }
            SortOption.SIZE_DESC -> list.sortedByDescending { it.fileSizeBytes }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        DownloadStorageManager.syncDownloadsFromDirectory(context)
        repairZeroDurationTracks()
    }

    private fun repairZeroDurationTracks() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val list = trackDao.getAllTracks()
                for (track in list) {
                    if (track.durationSeconds <= 0L || track.formattedDuration == "0:00") {
                        val file = DownloadStorageManager.resolveAudioFile(context, track.localFilePath)
                        if (file != null && file.exists() && file.length() > 0L) {
                            var durMs = 0L
                            try {
                                val retriever = android.media.MediaMetadataRetriever()
                                java.io.FileInputStream(file).use { fis ->
                                    retriever.setDataSource(fis.fd)
                                    durMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                                }
                                retriever.release()
                            } catch (e: Exception) {}

                            if (durMs <= 0L && file.length() > 32 * 1024) {
                                durMs = ((file.length() / 16_000L).coerceIn(30L, 1800L)) * 1000L
                            }

                            if (durMs > 0L) {
                                val durSec = durMs / 1000
                                val mins = durSec / 60
                                val secs = durSec % 60
                                val formatted = String.format("%d:%02d", mins, secs)
                                trackDao.updateTrack(
                                    track.copy(
                                        durationSeconds = durSec,
                                        formattedDuration = formatted,
                                        localFilePath = file.absolutePath
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun onSearchQueryChanged(q: String) {
        _searchQuery.value = q
    }

    fun toggleFavoritesFilter() {
        _filterFavoritesOnly.value = !_filterFavoritesOnly.value
    }

    fun setSortOption(sort: SortOption) {
        _sortBy.value = sort
    }

    fun deleteTrack(track: DownloadedTrack) {
        viewModelScope.launch {
            try {
                val fileName = File(track.localFilePath).name
                DeletedTracksStore.markAsDeleted(context, fileName, track.title)

                val currentPlayingTrack = BackgroundAudioService.currentTrackState.value
                if (currentPlayingTrack?.id == track.id) {
                    BackgroundAudioService.stopAudioService(context)
                }

                val primaryFile = File(track.localFilePath)
                if (primaryFile.exists()) {
                    primaryFile.delete()
                }

                val publicDownloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                if (publicDownloadsDir != null && publicDownloadsDir.exists()) {
                    val publicFile = File(publicDownloadsDir, fileName)
                    if (publicFile.exists()) publicFile.delete()
                }

                val appMusicDir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC)
                if (appMusicDir != null && appMusicDir.exists()) {
                    val appFile = File(appMusicDir, fileName)
                    if (appFile.exists()) appFile.delete()
                }

                val internalFile = File(context.filesDir, fileName)
                if (internalFile.exists()) internalFile.delete()

                if (track.thumbnailUri.isNotBlank()) {
                    val thumbFile = File(track.thumbnailUri)
                    if (thumbFile.exists()) thumbFile.delete()
                }

                android.media.MediaScannerConnection.scanFile(
                    context,
                    arrayOf(track.localFilePath, File(publicDownloadsDir, fileName).absolutePath),
                    null,
                    null
                )

                trackDao.deleteTrackById(track.id)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun renameTrack(track: DownloadedTrack, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            trackDao.updateTrack(track.copy(title = newTitle.trim()))
        }
    }

    fun syncFromDisk() {
        DownloadStorageManager.syncDownloadsFromDirectory(context)
        repairZeroDurationTracks()
    }
}

class DownloadsViewModelFactory(
    private val trackDao: TrackDao,
    private val context: Context
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(DownloadsViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return DownloadsViewModel(trackDao, context) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
