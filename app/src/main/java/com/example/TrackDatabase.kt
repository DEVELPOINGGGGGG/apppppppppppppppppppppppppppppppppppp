package com.example

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import android.content.Context
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "downloaded_tracks")
data class DownloadedTrack(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val durationSeconds: Long = 0,
    val formattedDuration: String = "0:00",
    val localFilePath: String,
    val thumbnailUri: String = "",
    val downloadDate: Long = System.currentTimeMillis(),
    val fileSizeBytes: Long = 0,
    val formattedSize: String = "0 MB",
    val isFavorite: Boolean = false,
    val playCount: Int = 0,
    val sourceUrl: String = ""
)

@Dao
interface TrackDao {
    @Query("SELECT * FROM downloaded_tracks ORDER BY downloadDate DESC")
    fun getAllTracksFlow(): Flow<List<DownloadedTrack>>

    @Query("SELECT * FROM downloaded_tracks ORDER BY downloadDate DESC")
    suspend fun getAllTracks(): List<DownloadedTrack>

    @Query("SELECT * FROM downloaded_tracks WHERE isFavorite = 1 ORDER BY downloadDate DESC")
    fun getFavoriteTracksFlow(): Flow<List<DownloadedTrack>>

    @Query("SELECT * FROM downloaded_tracks WHERE id = :id")
    suspend fun getTrackById(id: String): DownloadedTrack?

    @Query("SELECT * FROM downloaded_tracks WHERE title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%'")
    fun searchTracksFlow(query: String): Flow<List<DownloadedTrack>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrack(track: DownloadedTrack)

    @Update
    suspend fun updateTrack(track: DownloadedTrack)

    @Delete
    suspend fun deleteTrack(track: DownloadedTrack)

    @Query("DELETE FROM downloaded_tracks WHERE id = :id")
    suspend fun deleteTrackById(id: String)

    @Query("UPDATE downloaded_tracks SET playCount = playCount + 1 WHERE id = :id")
    suspend fun incrementPlayCount(id: String)
}

@Database(entities = [DownloadedTrack::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ai_downloader_db"
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
        }
    }
}
