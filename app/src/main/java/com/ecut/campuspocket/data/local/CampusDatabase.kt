package com.ecut.campuspocket.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        AuthCredentialEntity::class,
        CookieEntity::class,
        ElectricityRecordEntity::class,
        CourseEntity::class,
        GradeEntity::class,
        ExamEntity::class,
        ParcelEntity::class
    ],
    version = 6,
    exportSchema = true
)
abstract class CampusDatabase : RoomDatabase() {
    abstract fun authDao(): AuthDao
    abstract fun cookieDao(): CookieDao
    abstract fun electricityDao(): ElectricityDao
    abstract fun courseDao(): CourseDao
    abstract fun gradeDao(): GradeDao
    abstract fun examDao(): ExamDao
    abstract fun parcelDao(): ParcelDao

    companion object {
        private const val DB_NAME = "campus_pocket.db"

        /**
         * v2 → v3：新增考试安排表。显式迁移，避免升级时清空已保存的登录态。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `exams` (" +
                        "`key` TEXT NOT NULL, `courseName` TEXT NOT NULL, " +
                        "`courseCode` TEXT NOT NULL, `examTime` TEXT NOT NULL, " +
                        "`examDate` TEXT NOT NULL, `startClock` TEXT NOT NULL, " +
                        "`endClock` TEXT NOT NULL, `examName` TEXT NOT NULL, " +
                        "`examType` TEXT NOT NULL, `location` TEXT NOT NULL, " +
                        "`campus` TEXT NOT NULL, `seatNo` TEXT NOT NULL, " +
                        "`ticketNo` TEXT NOT NULL, `note` TEXT NOT NULL, " +
                        "`term` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`key`))"
                )
            }
        }

        /**
         * v3 → v4：课表增加精确节次与校区。旧数据按 2 节一个时间块回填。
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE course_blocks ADD COLUMN startPeriod INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE course_blocks ADD COLUMN endPeriod INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE course_blocks ADD COLUMN campus TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "UPDATE course_blocks SET " +
                        "startPeriod = startSlot * 2 + 1, " +
                        "endPeriod = startSlot * 2 + slotSpan * 2 " +
                        "WHERE startPeriod = 0"
                )
            }
        }

        /**
         * v4 → v5：课表与考试表增加 isCustom 字段，区分教务同步与用户自定义项，
         * 确保教务同步不会覆盖删除用户的自定义课表与自定义考试。
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE course_blocks ADD COLUMN isCustom INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE exams ADD COLUMN isCustom INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /**
         * v5 → v6：新增快递取件聚合表 `parcels` 与业务索引。
         *
         * **显式迁移**，只 CREATE 新表 / 新索引，绝不清空现有表：
         * 用户已保存的课表、成绩、考试、登录态与电费历史在升级后原样保留。
         * SQL 与 `ParcelEntity` 的 Room 生成 schema（`app/schemas/.../6.json`）逐列一致。
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `parcels` (" +
                        "`id` TEXT NOT NULL, " +
                        "`trackingNo` TEXT, " +
                        "`trackingTail4` TEXT, " +
                        "`carrierCode` TEXT, " +
                        "`platform` TEXT NOT NULL, " +
                        "`pickupCode` TEXT, " +
                        "`stationName` TEXT, " +
                        "`stationRawName` TEXT, " +
                        "`status` TEXT NOT NULL, " +
                        "`lastTrackSummary` TEXT, " +
                        "`lastTracksJson` TEXT, " +
                        "`lastSyncedAt` INTEGER NOT NULL, " +
                        "`arrivedAt` INTEGER, " +
                        "`pickedUpAt` INTEGER, " +
                        "`rawSource` TEXT NOT NULL, " +
                        "`phoneTail4` TEXT, " +
                        "`note` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_parcels_trackingNo` ON `parcels` (`trackingNo`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_parcels_trackingTail4` ON `parcels` (`trackingTail4`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_parcels_pickupCode` ON `parcels` (`pickupCode`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_parcels_stationName` ON `parcels` (`stationName`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_parcels_status` ON `parcels` (`status`)"
                )
            }
        }

        fun create(context: Context): CampusDatabase {
            System.loadLibrary("sqlcipher")
            val appContext = context.applicationContext
            val passphrase = DatabaseKeyManager(appContext).getOrCreatePassphrase(
                onKeyInvalidated = {
                    // Keystore 密钥失效时旧加密库已无法解密，同步清理旧库避免口令不匹配崩溃
                    appContext.deleteDatabase(DB_NAME)
                }
            )
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(
                appContext,
                CampusDatabase::class.java,
                DB_NAME
            )
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .fallbackToDestructiveMigration()
                .build()
        }
    }
}
