package com.animeow.app.data.agent.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "agent_sessions",
    indices = [Index(value = ["pinned", "updatedAt"])],
)
data class AgentSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val spoilerShieldEnabled: Boolean = true,
    val attachedWorkKind: String? = null,
    val attachedWorkId: Long? = null,
    val attachedWorkTitle: String? = null,
    val lastProviderId: String? = null,
    val lastModel: String? = null,
    val personaId: String? = null,
    val modelProfileId: String? = null,
    val rollingSummary: String? = null,
    val summaryThroughMessageId: Long? = null,
    val titleCustomized: Boolean = false,
    val webSearchEnabled: Boolean = false,
    val createdAt: String,
    val updatedAt: String,
)

@Entity(
    tableName = "agent_messages",
    indices = [Index(value = ["sessionId", "id"]), Index(value = ["runId"])],
)
data class AgentMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val sessionId: Long,
    val role: String,
    val content: String,
    val reasoningContent: String? = null,
    val runtimeContext: String? = null,
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val toolName: String? = null,
    val stopped: Boolean = false,
    val runId: String? = null,
    val proposalIdsJson: String? = null,
    val uiActionIdsJson: String? = null,
    val webCitationsJson: String? = null,
    val activeBranchIndex: Int = 0,
    val variantsJson: String? = null,
    val createdAt: String,
)

@Entity(
    tableName = "agent_artifacts",
    indices = [Index(value = ["sessionId"])],
)
data class AgentArtifactEntity(
    @PrimaryKey
    val id: String,
    val sessionId: Long,
    val toolName: String,
    val content: String,
    val totalChars: Int,
    val createdAt: String,
)

@Entity(
    tableName = "agent_run_logs",
    indices = [Index(value = ["sessionId", "startedAt"])],
)
data class AgentRunLogEntity(
    @PrimaryKey
    val runId: String,
    val sessionId: Long,
    val providerId: String,
    val providerName: String,
    val endpointHost: String,
    val model: String,
    val status: String,
    val errorCategory: String? = null,
    val errorSummary: String? = null,
    val stepsCount: Int = 0,
    val toolCallCount: Int = 0,
    val toolFailureCount: Int = 0,
    val promptTokens: Int = 0,
    val cachedPromptTokens: Int = 0,
    val completionTokens: Int = 0,
    val usageEstimated: Boolean = false,
    val guardReason: String? = null,
    val durationMs: Long = 0,
    val stepsJson: String = "[]",
    val startedAt: String,
    val finishedAt: String? = null,
)

@Entity(
    tableName = "agent_proposals",
    indices = [Index(value = ["sessionId", "createdAt"]), Index(value = ["status"])],
)
data class AgentProposalEntity(
    @PrimaryKey
    val id: String,
    val sessionId: Long,
    val runId: String,
    val category: String,
    val title: String,
    val summary: String,
    val status: String,
    val itemsJson: String,
    val appliedIndicesJson: String? = null,
    val undoSnapshotJson: String? = null,
    val conflictDetail: String? = null,
    val createdAt: String,
    val appliedAt: String? = null,
    val revertedAt: String? = null,
    val updatedAt: String,
    val lifecycleEventsJson: String? = null,
)

@Entity(
    tableName = "agent_query_snapshots",
    indices = [Index(value = ["sessionId"])],
)
data class AgentQuerySnapshotEntity(
    @PrimaryKey
    val id: String,
    val sessionId: Long,
    val filterSummary: String,
    val totalMatched: Int,
    val itemsJson: String,
    val createdAt: String,
)

@Entity(
    tableName = "agent_ui_actions",
    indices = [Index(value = ["sessionId", "createdAt"]), Index(value = ["runId"])],
)
data class AgentUiActionEntity(
    @PrimaryKey
    val id: String,
    val sessionId: Long,
    val runId: String,
    val actionType: String,
    val label: String,
    val detailSummary: String,
    val payloadJson: String,
    val revertPayloadJson: String? = null,
    val reverted: Boolean = false,
    val createdAt: String,
    val revertedAt: String? = null,
)

@Entity(
    tableName = "agent_memories",
    indices = [Index(value = ["tier", "updatedAt"]), Index(value = ["personaId"])],
)
data class AgentMemoryEntity(
    @PrimaryKey
    val id: String,
    val tier: String,
    val category: String,
    val content: String,
    val source: String,
    val personaId: String? = null,
    val createdAt: String,
    val updatedAt: String,
)

@Entity(
    tableName = "agent_skills",
    indices = [Index(value = ["slug"], unique = true)],
)
data class AgentSkillEntity(
    @PrimaryKey
    val id: String,
    val slug: String,
    val name: String,
    val description: String,
    val promptBody: String,
    val enabled: Boolean = true,
    val createdAt: String,
    val updatedAt: String,
)

@Entity(tableName = "agent_personas")
data class AgentPersonaEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val summary: String,
    val mode: String,
    val systemPrompt: String,
    val openingLine: String = "",
    val avatarUri: String? = null,
    val linkedCharacterId: Long? = null,
    val linkedWorkKind: String? = null,
    val linkedWorkId: Long? = null,
    val antiSpoilerWorkLock: Boolean = true,
    val allowLibraryRead: Boolean = false,
    val createdAt: String,
    val updatedAt: String,
)

@Entity(tableName = "agent_model_profiles")
data class AgentModelProfileEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val providerId: String,
    val providerName: String,
    val endpoint: String,
    val model: String,
    val temperature: Float = 0.7f,
    val webSearchDefault: Boolean = false,
    val isDefault: Boolean = false,
    val createdAt: String,
    val updatedAt: String,
)
