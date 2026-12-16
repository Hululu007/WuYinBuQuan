package com.musicfusion.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * 本地库（静态代码，未编译验证）。
 * 与服务端 schema 同构；version 保持 1（play_history 亦在一期
 * 首次发布前并入，不升版），迁移策略一期用
 * fallbackToDestructiveMigration 占位，正式发布前写 Migration。
 */
@Database(
    entities = [
        RecordingRow::class, SourceRow::class, PlaylistRow::class,
        PlaylistItemRow::class, FavoriteRow::class, DownloadTaskRow::class,
        InstalledPluginRow::class, PluginKvRow::class, RadioStationRow::class,
        LyricRow::class, AppSettingRow::class, PlayHistoryRow::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun recordings(): RecordingDao
    abstract fun sources(): SourceDao
    abstract fun playlists(): PlaylistDao
    abstract fun favorites(): FavoriteDao
    abstract fun downloadTasks(): DownloadTaskDao
    abstract fun installedPlugins(): InstalledPluginDao
    abstract fun pluginKv(): PluginKvDao
    abstract fun radioStations(): RadioStationDao
    abstract fun lyrics(): LyricDao
    abstract fun settings(): AppSettingDao
    abstract fun playHistory(): PlayHistoryDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, AppDatabase::class.java, "music-fusion.db",
                ).fallbackToDestructiveMigration().build().also { instance = it }
            }
    }
}
