package com.example.supervisor_client.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [MessageNotificationLogEntity::class],
    version = 3,
    exportSchema = false
)
abstract class MessageLogDatabase : RoomDatabase() {
    abstract fun messageNotificationLogDao(): MessageNotificationLogDao

    companion object {
        const val DATABASE_NAME = "message_notification_logs.db"

        @Volatile
        private var instance: MessageLogDatabase? = null

        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE message_notification_logs " +
                        "ADD COLUMN isSynced INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE message_notification_logs " +
                        "ADD COLUMN enrollmentId TEXT"
                )
            }
        }

        fun getInstance(context: Context): MessageLogDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MessageLogDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
    }
}
