package com.example.core.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CustomTaskListEntity::class,
        TaskCategoryEntity::class,
        TaskEntity::class,
        SubStepEntity::class,
        NoteEntity::class,
        ReminderEntity::class,
        DailyPlanSlotEntity::class,
        MemoryFactEntity::class,
        ChatMessageEntity::class,
        ActivityLogEntity::class,
        AiUsageLogEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun customListDao(): CustomListDao
    abstract fun taskCategoryDao(): TaskCategoryDao
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun reminderDao(): ReminderDao
    abstract fun dailyPlanDao(): DailyPlanDao
    abstract fun memoryDao(): MemoryDao
    abstract fun chatDao(): ChatDao
    abstract fun trackingDao(): TrackingDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `custom_task_lists` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `listKey` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `subtitle` TEXT NOT NULL,
                        `colorHex` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_task_lists_listKey` ON `custom_task_lists` (`listKey`)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `task_categories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `colorHex` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_task_categories_name` ON `task_categories` (`name`)"
                )

                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `recurrenceInterval` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `scheduledTimeZoneId` TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `priority` TEXT NOT NULL DEFAULT 'HIGH'")
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `alertMode` TEXT NOT NULL DEFAULT 'SOUND_AND_VIBRATE'")
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `repeatInterval` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `offsetMinutesBeforeTask` INTEGER")
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `scheduledTimeZoneId` TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Non-destructive rebuild of custom_task_lists & task_categories to change unique indices to composite (ownerId, ...)
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `custom_task_lists_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ownerId` TEXT NOT NULL DEFAULT '',
                        `listKey` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `subtitle` TEXT NOT NULL,
                        `colorHex` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `custom_task_lists_new` (`id`, `ownerId`, `listKey`, `title`, `subtitle`, `colorHex`, `sortOrder`, `isDefault`)
                    SELECT `id`, '', `listKey`, `title`, `subtitle`, `colorHex`, `sortOrder`, `isDefault` FROM `custom_task_lists`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `custom_task_lists`")
                db.execSQL("ALTER TABLE `custom_task_lists_new` RENAME TO `custom_task_lists`")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_task_lists_ownerId_listKey` ON `custom_task_lists` (`ownerId`, `listKey`)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `task_categories_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ownerId` TEXT NOT NULL DEFAULT '',
                        `name` TEXT NOT NULL,
                        `colorHex` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `task_categories_new` (`id`, `ownerId`, `name`, `colorHex`, `sortOrder`)
                    SELECT `id`, '', `name`, `colorHex`, `sortOrder` FROM `task_categories`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `task_categories`")
                db.execSQL("ALTER TABLE `task_categories_new` RENAME TO `task_categories`")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_task_categories_ownerId_name` ON `task_categories` (`ownerId`, `name`)"
                )

                // tasks: owner isolation + syncId + syncState + tombstones + idempotency link
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'PENDING_UPSERT'")
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `isDeleted` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `deletedAtUtc` INTEGER")
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `generatedNextTaskId` INTEGER")
                db.execSQL("UPDATE `tasks` SET `syncId` = 'legacy-task-' || `id` || '-' || `createdAtUtc` WHERE `syncId` = ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_ownerId_isDeleted` ON `tasks` (`ownerId`, `isDeleted`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_ownerId_syncId` ON `tasks` (`ownerId`, `syncId`)")

                // sub_steps
                db.execSQL("ALTER TABLE `sub_steps` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sub_steps_ownerId` ON `sub_steps` (`ownerId`)")

                // notes
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'PENDING_UPSERT'")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `isDeleted` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `deletedAtUtc` INTEGER")
                db.execSQL("UPDATE `notes` SET `syncId` = 'legacy-note-' || `id` || '-' || `createdAtUtc` WHERE `syncId` = ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_ownerId_isDeleted` ON `notes` (`ownerId`, `isDeleted`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_ownerId_syncId` ON `notes` (`ownerId`, `syncId`)")

                // reminders
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `baseTriggerAtUtc` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `scheduleLinkType` TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE `reminders` SET `baseTriggerAtUtc` = `triggerAtUtc` WHERE `baseTriggerAtUtc` = 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_ownerId_isActive_isFired` ON `reminders` (`ownerId`, `isActive`, `isFired`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_taskId` ON `reminders` (`taskId`)")

                // secondary tables
                db.execSQL("ALTER TABLE `daily_plan_slots` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_plan_slots_ownerId_jalaliDateKey` ON `daily_plan_slots` (`ownerId`, `jalaliDateKey`)")

                db.execSQL("ALTER TABLE `memory_facts` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_facts_ownerId_sourceType_linkedEntityId` ON `memory_facts` (`ownerId`, `sourceType`, `linkedEntityId`)")

                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_ownerId_timestampUtc` ON `chat_messages` (`ownerId`, `timestampUtc`)")

                db.execSQL("ALTER TABLE `activity_logs` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_logs_ownerId_jalaliDateKey` ON `activity_logs` (`ownerId`, `jalaliDateKey`)")

                db.execSQL("ALTER TABLE `ai_usage_logs` ADD COLUMN `ownerId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_usage_logs_ownerId_timestampUtc` ON `ai_usage_logs` (`ownerId`, `timestampUtc`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `syncRevision` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `tasks` ADD COLUMN `hasSyncedRemotely` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `tasks` SET `hasSyncedRemotely` = 1 WHERE `syncState` = 'SYNCED'")

                db.execSQL("ALTER TABLE `notes` ADD COLUMN `syncRevision` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `hasSyncedRemotely` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `notes` SET `hasSyncedRemotely` = 1 WHERE `syncState` = 'SYNCED'")

                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `disabledByTaskCompletion` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `isSnoozed` INTEGER NOT NULL DEFAULT 0")

                // Safe legacy scheduleLinkType backfill without destructive offset guessing:
                // - explicit valid offset >= 0 -> RELATIVE_TO_TASK
                // - exact trigger timestamp match with scheduledAtUtc -> RELATIVE_TO_TASK (offset = 0)
                // - all other ambiguous/standalone reminders -> INDEPENDENT
                db.execSQL(
                    """
                    UPDATE `reminders`
                    SET `scheduleLinkType` = 'RELATIVE_TO_TASK'
                    WHERE `scheduleLinkType` = '' AND `taskId` IS NOT NULL
                      AND `offsetMinutesBeforeTask` IS NOT NULL AND `offsetMinutesBeforeTask` >= 0
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE `reminders`
                    SET `scheduleLinkType` = 'RELATIVE_TO_TASK', `offsetMinutesBeforeTask` = 0
                    WHERE `scheduleLinkType` = '' AND `taskId` IS NOT NULL AND `offsetMinutesBeforeTask` IS NULL
                      AND EXISTS (
                          SELECT 1 FROM `tasks`
                          WHERE `tasks`.`id` = `reminders`.`taskId`
                            AND `tasks`.`scheduledAtUtc` IS NOT NULL
                            AND `tasks`.`scheduledAtUtc` = `reminders`.`triggerAtUtc`
                      )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE `reminders`
                    SET `scheduleLinkType` = 'INDEPENDENT'
                    WHERE `scheduleLinkType` = ''
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "zehnyar_local.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
