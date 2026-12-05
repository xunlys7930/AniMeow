package com.animeow.app.data.agent.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Isolated local database for the Android AI assistant.
 * Deliberately separated from AniMeowDatabase (animeow.db) so assistant chats,
 * proposals, snapshots, run traces and spilled tool artifacts never affect
 * 22-table backup compatibility.
 */
@Database(
    entities = [
        AgentSessionEntity::class,
        AgentMessageEntity::class,
        AgentArtifactEntity::class,
        AgentRunLogEntity::class,
        AgentProposalEntity::class,
        AgentQuerySnapshotEntity::class,
        AgentUiActionEntity::class,
        AgentMemoryEntity::class,
        AgentSkillEntity::class,
        AgentPersonaEntity::class,
        AgentModelProfileEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class AgentDatabase : RoomDatabase() {
    abstract fun agentDao(): AgentDao

    companion object {
        @Volatile
        private var instance: AgentDatabase? = null

        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `agent_messages` ADD COLUMN `proposalIdsJson` TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_proposals` (" +
                        "`id` TEXT NOT NULL, " +
                        "`sessionId` INTEGER NOT NULL, " +
                        "`runId` TEXT NOT NULL, " +
                        "`category` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`summary` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, " +
                        "`itemsJson` TEXT NOT NULL, " +
                        "`appliedIndicesJson` TEXT, " +
                        "`undoSnapshotJson` TEXT, " +
                        "`conflictDetail` TEXT, " +
                        "`createdAt` TEXT NOT NULL, " +
                        "`appliedAt` TEXT, " +
                        "`revertedAt` TEXT, " +
                        "`updatedAt` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_proposals_sessionId_createdAt` ON `agent_proposals` (`sessionId`, `createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_proposals_status` ON `agent_proposals` (`status`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_query_snapshots` (" +
                        "`id` TEXT NOT NULL, " +
                        "`sessionId` INTEGER NOT NULL, " +
                        "`filterSummary` TEXT NOT NULL, " +
                        "`totalMatched` INTEGER NOT NULL, " +
                        "`itemsJson` TEXT NOT NULL, " +
                        "`createdAt` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_query_snapshots_sessionId` ON `agent_query_snapshots` (`sessionId`)")
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `agent_messages` ADD COLUMN `uiActionIdsJson` TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_ui_actions` (" +
                        "`id` TEXT NOT NULL, " +
                        "`sessionId` INTEGER NOT NULL, " +
                        "`runId` TEXT NOT NULL, " +
                        "`actionType` TEXT NOT NULL, " +
                        "`label` TEXT NOT NULL, " +
                        "`detailSummary` TEXT NOT NULL, " +
                        "`payloadJson` TEXT NOT NULL, " +
                        "`revertPayloadJson` TEXT, " +
                        "`reverted` INTEGER NOT NULL, " +
                        "`createdAt` TEXT NOT NULL, " +
                        "`revertedAt` TEXT, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_ui_actions_sessionId_createdAt` ON `agent_ui_actions` (`sessionId`, `createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_ui_actions_runId` ON `agent_ui_actions` (`runId`)")
            }
        }

        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `agent_sessions` ADD COLUMN `personaId` TEXT")
                db.execSQL("ALTER TABLE `agent_sessions` ADD COLUMN `modelProfileId` TEXT")
                db.execSQL("ALTER TABLE `agent_sessions` ADD COLUMN `rollingSummary` TEXT")
                db.execSQL("ALTER TABLE `agent_sessions` ADD COLUMN `summaryThroughMessageId` INTEGER")
                db.execSQL("ALTER TABLE `agent_sessions` ADD COLUMN `titleCustomized` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `agent_sessions` ADD COLUMN `webSearchEnabled` INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE `agent_messages` ADD COLUMN `webCitationsJson` TEXT")
                db.execSQL("ALTER TABLE `agent_messages` ADD COLUMN `activeBranchIndex` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `agent_messages` ADD COLUMN `variantsJson` TEXT")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_memories` (" +
                        "`id` TEXT NOT NULL, " +
                        "`tier` TEXT NOT NULL, " +
                        "`category` TEXT NOT NULL, " +
                        "`content` TEXT NOT NULL, " +
                        "`source` TEXT NOT NULL, " +
                        "`personaId` TEXT, " +
                        "`createdAt` TEXT NOT NULL, " +
                        "`updatedAt` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_memories_tier_updatedAt` ON `agent_memories` (`tier`, `updatedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_memories_personaId` ON `agent_memories` (`personaId`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_skills` (" +
                        "`id` TEXT NOT NULL, " +
                        "`slug` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`description` TEXT NOT NULL, " +
                        "`promptBody` TEXT NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, " +
                        "`createdAt` TEXT NOT NULL, " +
                        "`updatedAt` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agent_skills_slug` ON `agent_skills` (`slug`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_personas` (" +
                        "`id` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`summary` TEXT NOT NULL, " +
                        "`mode` TEXT NOT NULL, " +
                        "`systemPrompt` TEXT NOT NULL, " +
                        "`openingLine` TEXT NOT NULL, " +
                        "`avatarUri` TEXT, " +
                        "`linkedCharacterId` INTEGER, " +
                        "`linkedWorkKind` TEXT, " +
                        "`linkedWorkId` INTEGER, " +
                        "`antiSpoilerWorkLock` INTEGER NOT NULL, " +
                        "`allowLibraryRead` INTEGER NOT NULL, " +
                        "`createdAt` TEXT NOT NULL, " +
                        "`updatedAt` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_model_profiles` (" +
                        "`id` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`providerId` TEXT NOT NULL, " +
                        "`providerName` TEXT NOT NULL, " +
                        "`endpoint` TEXT NOT NULL, " +
                        "`model` TEXT NOT NULL, " +
                        "`temperature` REAL NOT NULL, " +
                        "`webSearchDefault` INTEGER NOT NULL, " +
                        "`isDefault` INTEGER NOT NULL, " +
                        "`createdAt` TEXT NOT NULL, " +
                        "`updatedAt` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
            }
        }

        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `agent_proposals` ADD COLUMN `lifecycleEventsJson` TEXT")
            }
        }

        fun getInstance(context: Context): AgentDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AgentDatabase::class.java,
                    "animeow_agent.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build().also { instance = it }
            }

        fun createInMemory(context: Context): AgentDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, AgentDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
