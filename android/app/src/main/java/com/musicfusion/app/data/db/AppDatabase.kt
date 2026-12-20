package com.musicfusion.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 本地库（静态代码，未编译验证）。
 * 与服务端 schema 同构；version 2（fix63 installed_plugins
 * 加订阅列，Migration 1->2 只加列不丢数据）；其余未知跳变
 * 仍 fallbackToDestructiveMigration 兜底。
 */
@Database(
    entities = [
        RecordingRow::class, SourceRow::class, PlaylistRow::class,
        PlaylistItemRow::class, FavoriteRow::class, DownloadTaskRow::class,
        InstalledPluginRow::class, PluginKvRow::class, RadioStationRow::class,
        LyricRow::class, AppSettingRow::class, PlayHistoryRow::class,
    ],
    version = 2,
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

        /** fix63：插件订阅来源/远程版本两列（可空，旧数据无订阅）。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE installed_plugins " +
                        "ADD COLUMN subscription_url TEXT")
                db.execSQL(
                    "ALTER TABLE installed_plugins " +
                        "ADD COLUMN remote_version TEXT")
            }
        }

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, AppDatabase::class.java, "music-fusion.db",
                ).addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration().build()
                    .also { instance = it }
            }
    }
}
