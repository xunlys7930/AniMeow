package com.animeow.app.data.agent.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AgentDao {
    @Query("SELECT * FROM agent_sessions WHERE archived = 0 ORDER BY pinned DESC, updatedAt DESC, id DESC")
    fun observeActiveSessions(): Flow<List<AgentSessionEntity>>

    @Query("SELECT * FROM agent_sessions WHERE id = :sessionId")
    suspend fun getSession(sessionId: Long): AgentSessionEntity?

    @Query("SELECT * FROM agent_sessions WHERE archived = 0 ORDER BY pinned DESC, updatedAt DESC, id DESC LIMIT 1")
    suspend fun getLatestActiveSession(): AgentSessionEntity?

    @Insert
    suspend fun insertSession(session: AgentSessionEntity): Long

    @Update
    suspend fun updateSession(session: AgentSessionEntity)

    @Query("DELETE FROM agent_sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: Long)

    @Query("SELECT * FROM agent_messages WHERE sessionId = :sessionId ORDER BY id ASC")
    fun observeMessages(sessionId: Long): Flow<List<AgentMessageEntity>>

    @Query("SELECT * FROM agent_messages WHERE sessionId = :sessionId ORDER BY id ASC")
    suspend fun getMessages(sessionId: Long): List<AgentMessageEntity>

    @Query("SELECT * FROM agent_messages WHERE sessionId = :sessionId AND id <= :maxMessageId ORDER BY id ASC")
    suspend fun getMessagesUpTo(sessionId: Long, maxMessageId: Long): List<AgentMessageEntity>

    @Query("SELECT * FROM agent_messages WHERE id = :messageId")
    suspend fun getMessage(messageId: Long): AgentMessageEntity?

    @Update
    suspend fun updateMessage(message: AgentMessageEntity)

    @Query("UPDATE agent_sessions SET title = :newTitle, updatedAt = :updatedAt WHERE id = :sessionId AND title = :expectedOldTitle AND titleCustomized = 0")
    suspend fun updateSessionTitleIfMatches(
        sessionId: Long,
        expectedOldTitle: String,
        newTitle: String,
        updatedAt: String,
    ): Int

    @Insert
    suspend fun insertMessage(message: AgentMessageEntity): Long

    @Query("DELETE FROM agent_messages WHERE sessionId = :sessionId")
    suspend fun clearSessionMessages(sessionId: Long)

    @Query("DELETE FROM agent_messages WHERE sessionId = :sessionId AND id >= :fromMessageId")
    suspend fun deleteMessagesFrom(sessionId: Long, fromMessageId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArtifact(artifact: AgentArtifactEntity)

    @Query("SELECT * FROM agent_artifacts WHERE id = :artifactId")
    suspend fun getArtifact(artifactId: String): AgentArtifactEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM agent_artifacts WHERE id = :artifactId AND sessionId = :sessionId)")
    suspend fun hasSessionArtifact(sessionId: Long, artifactId: String): Boolean

    @Query("DELETE FROM agent_artifacts WHERE sessionId = :sessionId AND toolName = 'conversation_compaction'")
    suspend fun clearConversationArchives(sessionId: Long)

    @Query("""
        UPDATE agent_sessions SET rollingSummary = :summary, summaryThroughMessageId = :cutoffId,
            updatedAt = MAX(updatedAt, :updatedAt)
        WHERE id = :sessionId AND summaryThroughMessageId IS :expectedCutoffId
            AND EXISTS (SELECT 1 FROM agent_messages WHERE id = :cutoffId AND sessionId = :sessionId)
    """)
    suspend fun updateCompaction(
        sessionId: Long,
        expectedCutoffId: Long?,
        cutoffId: Long,
        summary: String,
        updatedAt: String,
    ): Int

    @Transaction
    suspend fun storeCompaction(
        sessionId: Long,
        expectedCutoffId: Long?,
        cutoffId: Long,
        summary: String,
        archives: List<AgentArtifactEntity>,
    ): Boolean {
        if (updateCompaction(sessionId, expectedCutoffId, cutoffId, summary, archives.last().createdAt) == 0) return false
        archives.forEach { insertArtifact(it) }
        return true
    }

    @Query("DELETE FROM agent_artifacts WHERE sessionId = :sessionId")
    suspend fun clearSessionArtifacts(sessionId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRunLog(log: AgentRunLogEntity)

    @Query("SELECT * FROM agent_run_logs WHERE sessionId = :sessionId ORDER BY startedAt DESC")
    fun observeRunLogs(sessionId: Long): Flow<List<AgentRunLogEntity>>

    @Query("SELECT * FROM agent_run_logs WHERE sessionId = :sessionId ORDER BY startedAt ASC")
    suspend fun getRunLogs(sessionId: Long): List<AgentRunLogEntity>

    @Query("DELETE FROM agent_run_logs WHERE sessionId = :sessionId")
    suspend fun clearSessionRunLogs(sessionId: Long)

    @Query("SELECT * FROM agent_proposals WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    fun observeProposals(sessionId: Long): Flow<List<AgentProposalEntity>>

    @Query("SELECT * FROM agent_proposals WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun getProposals(sessionId: Long): List<AgentProposalEntity>

    @Query("SELECT * FROM agent_proposals WHERE id = :proposalId")
    suspend fun getProposal(proposalId: String): AgentProposalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProposal(proposal: AgentProposalEntity)

    @Update
    suspend fun updateProposal(proposal: AgentProposalEntity)

    @Query("DELETE FROM agent_proposals WHERE sessionId = :sessionId")
    suspend fun clearSessionProposals(sessionId: Long)

    @Query("SELECT COUNT(*) FROM agent_proposals WHERE sessionId = :sessionId AND status IN ('applied', 'partially_applied')")
    suspend fun countRevertibleProposals(sessionId: Long): Int

    @Query("SELECT COUNT(*) FROM agent_proposals WHERE sessionId = :sessionId AND status IN ('applied', 'partially_applied')")
    fun observeRevertibleProposalCount(sessionId: Long): Flow<Int>

    @Query("UPDATE agent_proposals SET status = 'expired', updatedAt = :updatedAt WHERE status = 'pending'")
    suspend fun expireAllPendingProposals(updatedAt: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQuerySnapshot(snapshot: AgentQuerySnapshotEntity)

    @Query("SELECT * FROM agent_query_snapshots WHERE id = :snapshotId")
    suspend fun getQuerySnapshot(snapshotId: String): AgentQuerySnapshotEntity?

    @Query("DELETE FROM agent_query_snapshots WHERE sessionId = :sessionId")
    suspend fun clearSessionQuerySnapshots(sessionId: Long)

    @Query("SELECT * FROM agent_ui_actions WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    fun observeUiActions(sessionId: Long): Flow<List<AgentUiActionEntity>>

    @Query("SELECT * FROM agent_ui_actions WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun getUiActions(sessionId: Long): List<AgentUiActionEntity>

    @Query("SELECT * FROM agent_ui_actions WHERE id = :actionId")
    suspend fun getUiAction(actionId: String): AgentUiActionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUiAction(action: AgentUiActionEntity)

    @Query("DELETE FROM agent_ui_actions WHERE sessionId = :sessionId")
    suspend fun clearSessionUiActions(sessionId: Long)

    // Memories
    @Query("SELECT * FROM agent_memories ORDER BY CASE WHEN tier = 'pinned' THEN 0 ELSE 1 END, updatedAt DESC")
    fun observeMemories(): Flow<List<AgentMemoryEntity>>

    @Query("SELECT * FROM agent_memories ORDER BY CASE WHEN tier = 'pinned' THEN 0 ELSE 1 END, updatedAt DESC")
    suspend fun listMemories(): List<AgentMemoryEntity>

    @Query("SELECT * FROM agent_memories WHERE id = :id")
    suspend fun getMemory(id: String): AgentMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(memory: AgentMemoryEntity)

    @Query("DELETE FROM agent_memories WHERE id = :id")
    suspend fun deleteMemory(id: String)

    // Skills
    @Query("SELECT * FROM agent_skills ORDER BY updatedAt DESC, name ASC")
    fun observeSkills(): Flow<List<AgentSkillEntity>>

    @Query("SELECT * FROM agent_skills ORDER BY updatedAt DESC, name ASC")
    suspend fun listSkills(): List<AgentSkillEntity>

    @Query("SELECT * FROM agent_skills WHERE slug = :slug LIMIT 1")
    suspend fun getSkillBySlug(slug: String): AgentSkillEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSkill(skill: AgentSkillEntity)

    @Query("DELETE FROM agent_skills WHERE id = :id")
    suspend fun deleteSkill(id: String)

    // Custom Personas
    @Query("SELECT * FROM agent_personas ORDER BY updatedAt DESC, name ASC")
    fun observePersonas(): Flow<List<AgentPersonaEntity>>

    @Query("SELECT * FROM agent_personas ORDER BY updatedAt DESC, name ASC")
    suspend fun listPersonas(): List<AgentPersonaEntity>

    @Query("SELECT * FROM agent_personas WHERE id = :id")
    suspend fun getPersona(id: String): AgentPersonaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPersona(persona: AgentPersonaEntity)

    @Query("DELETE FROM agent_personas WHERE id = :id")
    suspend fun deletePersona(id: String)

    // Model Profiles
    @Query("SELECT * FROM agent_model_profiles ORDER BY isDefault DESC, updatedAt DESC, name ASC")
    fun observeModelProfiles(): Flow<List<AgentModelProfileEntity>>

    @Query("SELECT * FROM agent_model_profiles ORDER BY isDefault DESC, updatedAt DESC, name ASC")
    suspend fun listModelProfiles(): List<AgentModelProfileEntity>

    @Query("SELECT * FROM agent_model_profiles WHERE id = :id")
    suspend fun getModelProfile(id: String): AgentModelProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModelProfile(profile: AgentModelProfileEntity)

    @Query("UPDATE agent_model_profiles SET isDefault = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun markDefaultModelProfile(id: String?)

    @Query("DELETE FROM agent_model_profiles WHERE id = :id")
    suspend fun deleteModelProfile(id: String)
}
