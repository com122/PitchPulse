package com.pitchpulse.app.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [PitchEntity::class, MatchEntity::class, LiveSessionEntity::class, WearDeletionEntity::class],
    version = 6,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun pitchDao(): PitchDao
    abstract fun matchDao(): MatchDao
    abstract fun liveSessionDao(): LiveSessionDao
    abstract fun wearDeletionDao(): WearDeletionDao

    companion object {
        const val DEMO_PITCH_ID = "demo-pitch-7"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE matches ADD COLUMN swapSecondHalf INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE matches ADD COLUMN invertAttackDirection INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE matches ADD COLUMN caloriesKcal INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE matches ADD COLUMN avgSpo2 INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE matches ADD COLUMN minSpo2 INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE matches ADD COLUMN externalSessionId TEXT")
                db.execSQL("ALTER TABLE matches ADD COLUMN dataOrigin TEXT")
                db.execSQL("ALTER TABLE matches ADD COLUMN liveSessionId TEXT")
                db.execSQL("ALTER TABLE matches ADD COLUMN trackVersion INTEGER NOT NULL DEFAULT 1")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_matches_externalSessionId` ON `matches` (`externalSessionId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `live_sessions` (
                        `id` TEXT NOT NULL,
                        `pitchId` TEXT NOT NULL,
                        `pitchName` TEXT NOT NULL,
                        `position` TEXT NOT NULL,
                        `startedAt` INTEGER NOT NULL,
                        `endedAt` INTEGER,
                        `accumulatedMs` INTEGER NOT NULL,
                        `lastResumedAt` INTEGER NOT NULL,
                        `paused` INTEGER NOT NULL,
                        `halfPhase` INTEGER NOT NULL,
                        `swappedSides` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `matchedMatchId` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_live_sessions_status` ON `live_sessions` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_live_sessions_startedAt` ON `live_sessions` (`startedAt`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Keep every imported match, with one canonical binding per external ID.
                db.execSQL(
                    """
                    UPDATE matches SET externalSessionId = NULL
                    WHERE externalSessionId IS NOT NULL AND rowid NOT IN (
                        SELECT MIN(rowid) FROM matches
                        WHERE externalSessionId IS NOT NULL GROUP BY externalSessionId
                    )
                    """.trimIndent(),
                )
                db.execSQL("DROP INDEX index_matches_externalSessionId")
                db.execSQL("CREATE UNIQUE INDEX index_matches_externalSessionId ON matches(externalSessionId)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE matches ADD COLUMN attackSectionsJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE matches ADD COLUMN statsAlgorithmVersion INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `wear_deletions` (`kind` TEXT NOT NULL, `id` TEXT NOT NULL, `pending` INTEGER NOT NULL, PRIMARY KEY(`kind`, `id`))")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE live_sessions ADD COLUMN attackSectionsJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "pitchpulse.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        val now = System.currentTimeMillis()
                        val values = ContentValues().apply {
                            put("id", DEMO_PITCH_ID)
                            put("name", "标准 7 人制演示球场")
                            put("pitchType", 7)
                            put("centerLat", 22.543100)
                            put("centerLng", 113.942000)
                            put("lengthMeters", 60f)
                            put("widthMeters", 40f)
                            put("bearingDegrees", 28f)
                            put("createdAt", now)
                            put("updatedAt", now)
                        }
                        db.insert("pitches", SQLiteDatabase.CONFLICT_IGNORE, values)
                    }
                })
                .build()
    }
}
