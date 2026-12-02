package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CachedMatchEntity::class,
        TimeSnapshotEntity::class,
        GuestPredictionLogEntity::class,
        GuestTrackedMatchEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class RadarDatabase : RoomDatabase() {
    abstract fun radarDao(): RadarDao

    companion object {
        @Volatile
        private var INSTANCE: RadarDatabase? = null

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE match_time_snapshots ADD COLUMN homeFouls INTEGER")
                db.execSQL("ALTER TABLE match_time_snapshots ADD COLUMN awayFouls INTEGER")
                db.execSQL("ALTER TABLE match_time_snapshots ADD COLUMN homeYellowCards INTEGER")
                db.execSQL("ALTER TABLE match_time_snapshots ADD COLUMN awayYellowCards INTEGER")
                db.execSQL("ALTER TABLE match_time_snapshots ADD COLUMN homeRedCards INTEGER")
                db.execSQL("ALTER TABLE match_time_snapshots ADD COLUMN awayRedCards INTEGER")
            }
        }

        fun getInstance(context: Context): RadarDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RadarDatabase::class.java,
                    "football_radar_cache.db"
                )
                    .addMigrations(MIGRATION_2_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
