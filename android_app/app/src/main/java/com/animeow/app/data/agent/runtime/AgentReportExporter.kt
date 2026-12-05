package com.animeow.app.data.agent.runtime

import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentProposalEntity
import com.animeow.app.data.agent.db.AgentRunLogEntity
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.db.AgentUiActionEntity
import com.animeow.app.data.agent.llm.redactSensitiveText
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.agent.model.AgentRunStatus
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.parseAppliedIndices
import java.time.Instant
import org.json.JSONArray

internal class AgentReportExporter(
    private val agentDao: AgentDao,
) {
    suspend fun buildFullDebugReportMarkdown(
        sessionId: Long,
        appVersion: String,
        deviceInfo: String,
        secretsToRedact: List<String> = emptyList(),
    ): String {
        val session = agentDao.getSession(sessionId)
        val messages = agentDao.getMessages(sessionId)
        val runs = agentDao.getRunLogs(sessionId)
        val proposals = agentDao.getProposals(sessionId)
        val uiActions = agentDao.getUiActions(sessionId)
        val raw = formatFullReport(session, messages, runs, proposals, uiActions, appVersion, deviceInfo)
        return redactSensitiveText(raw, secretsToRedact)
    }

    suspend fun buildSanitizedDiagnosticReport(
        sessionId: Long,
        appVersion: String,
        deviceInfo: String,
        secretsToRedact: List<String> = emptyList(),
    ): String {
        val session = agentDao.getSession(sessionId)
        val runs = agentDao.getRunLogs(sessionId)
        val proposals = agentDao.getProposals(sessionId)
        val uiActions = agentDao.getUiActions(sessionId)
        val raw = formatSanitizedReport(session, runs, proposals, uiActions, appVersion, deviceInfo)
        return redactSensitiveText(raw, secretsToRedact)
    }

    private fun formatFullReport(
        session: AgentSessionEntity?,
        messages: List<AgentMessageEntity>,
        runs: List<AgentRunLogEntity>,
        proposals: List<AgentProposalEntity>,
        uiActions: List<AgentUiActionEntity>,
        appVersion: String,
        deviceInfo: String,
    ): String = buildString {
        appendLine("# 追番喵 Android AI 助手完整调试报告")
        appendLine()
        appendLine("- 导出时间：${Instant.now()}")
        appendLine("- 应用版本：$appVersion")
        appendLine("- 设备信息：$deviceInfo")
        appendLine("- 会话编号：${session?.id ?: "未知"}")
        appendLine("- 会话标题：${session?.title ?: "未命名"}")
        appendLine("- 防剧透保护：${if (session?.spoilerShieldEnabled != false) "开启" else "关闭"}")
        if (!session?.attachedWorkTitle.isNullOrBlank()) {
            appendLine("- 关联作品：${session?.attachedWorkKind} / ${session?.attachedWorkId} / ${session?.attachedWorkTitle}")
        }
        appendLine("- 安全说明：本报告已自动擦除模型 API Key 与授权令牌。")
        appendLine()

        appendLine("## 一、运行汇总（共 ${runs.size} 轮）")
        appendLine()
        if (runs.isEmpty()) {
            appendLine("暂无运行记录。")
        } else {
            appendLine("| 轮次 ID | 模型 | 状态 | 耗时(ms) | 步数 | 工具调用/失败 | 输入/缓存/输出 Token | 命中率 |")
            appendLine("| :--- | :--- | :--- | ---: | ---: | ---: | :--- | ---: |")
            for (r in runs) {
                val statusLabel = AgentRunStatus.fromWire(r.status).displayLabel
                val hitRate = if (r.promptTokens > 0) String.format("%.1f%%", r.cachedPromptTokens * 100.0 / r.promptTokens) else "-"
                val estSuffix = if (r.usageEstimated) " (估)" else ""
                appendLine(
                    "| ${r.runId} | ${r.providerName} / ${r.model} | $statusLabel | ${r.durationMs} | ${r.stepsCount} | ${r.toolCallCount}/${r.toolFailureCount} | ${r.promptTokens}/${r.cachedPromptTokens}/${r.completionTokens}$estSuffix | $hitRate |",
                )
            }
        }
        appendLine()

        appendLine("## 二、逐轮工具与推理轨迹")
        appendLine()
        for (r in runs) {
            appendLine("### ${r.runId}（${AgentRunStatus.fromWire(r.status).displayLabel}）")
            appendLine("- 服务商：${r.providerName}（`${r.endpointHost}`），模型：`${r.model}`")
            appendLine("- 起止时间：${r.startedAt} -> ${r.finishedAt ?: "未结束"}")
            if (!r.guardReason.isNullOrBlank()) appendLine("- 保护触发：${r.guardReason}")
            if (!r.errorCategory.isNullOrBlank() || !r.errorSummary.isNullOrBlank()) {
                appendLine("- 错误详情：${r.errorCategory.orEmpty()} · ${r.errorSummary.orEmpty()}")
            }
            val steps = runCatching { JSONArray(r.stepsJson) }.getOrNull()
            if (steps != null && steps.length() > 0) {
                for (i in 0 until steps.length()) {
                    val step = steps.optJSONObject(i) ?: continue
                    val type = step.optString("type")
                    val idx = step.optInt("step")
                    val ms = step.optLong("durationMs")
                    when (type) {
                        "tool_call" -> {
                            appendLine("  - 第 $idx 步 [工具] `${step.optString("tool")}` · ${ms}ms · 成功=${step.optBoolean("success")} · 输出=${step.optInt("outputChars")}字")
                            appendLine("    - 入参：`${step.optString("args")}`")
                            val art = step.optString("artifactId")
                            if (art.isNotBlank() && art != "null") appendLine("    - 溢写 ID：`$art`")
                            val preview = step.optString("outputPreview")
                            if (preview.isNotBlank()) appendLine("    - 预览：`${preview.replace('\n', ' ')}`")
                        }
                        else -> {
                            appendLine("  - 第 $idx 步 [$type] · ${ms}ms")
                        }
                    }
                }
            }
            appendLine()
        }

        appendLine("## 三、提案与界面操作汇总（提案 ${proposals.size} 份，界面/设置操作 ${uiActions.size} 次）")
        appendLine()
        if (proposals.isEmpty()) {
            appendLine("暂无提案记录。")
        } else {
            for (p in proposals) {
                val st = ProposalStatus.fromWire(p.status).displayLabel
                val applied = parseAppliedIndices(p.appliedIndicesJson).size
                appendLine("- `${p.id}` · ${p.title} · 状态：$st · 已执行 $applied 项${p.conflictDetail?.let { " · 冲突：$it" } ?: ""}")
            }
        }
        if (uiActions.isNotEmpty()) {
            appendLine()
            for (a in uiActions) {
                val revertedNote = if (a.reverted) " [已撤销]" else ""
                appendLine("- `${a.id}` · [${a.actionType}] ${a.label}：${a.detailSummary}$revertedNote")
            }
        }
        appendLine()

        appendProposalTimeline(proposals)

        appendLine("## 四、完整对话时间线（共 ${messages.size} 条）")
        appendLine()
        for (m in messages) {
            val role = AgentMessageRole.fromWire(m.role)
            val stoppedTag = if (m.stopped) " [已停止]" else ""
            appendLine("### #${m.id} ${role.wireValue}$stoppedTag (${m.createdAt})")
            if (!m.runtimeContext.isNullOrBlank()) {
                appendLine("```xml")
                appendLine(m.runtimeContext.trim())
                appendLine("```")
            }
            if (!m.toolName.isNullOrBlank()) {
                appendLine("- 工具：`${m.toolName}` (`${m.toolCallId.orEmpty()}`)")
            }
            if (!m.toolCallsJson.isNullOrBlank()) {
                appendLine("- 发起工具调用：`${m.toolCallsJson}`")
            }
            if (m.content.isNotBlank()) {
                appendLine(m.content)
            }
            appendLine()
        }
    }

    private fun formatSanitizedReport(
        session: AgentSessionEntity?,
        runs: List<AgentRunLogEntity>,
        proposals: List<AgentProposalEntity>,
        uiActions: List<AgentUiActionEntity>,
        appVersion: String,
        deviceInfo: String,
    ): String = buildString {
        appendLine("# 追番喵 Android AI 助手脱敏诊断报告")
        appendLine()
        appendLine("- 导出时间：${Instant.now()}")
        appendLine("- 应用版本：$appVersion")
        appendLine("- 设备信息：$deviceInfo")
        appendLine("- 隐私保证：本脱敏报告不包含任何会话标题、作品名称、提问正文、回复内容、工具参数值及 API Key。")
        appendLine("- 防剧透保护：${if (session?.spoilerShieldEnabled != false) "开启" else "关闭"}")
        if (proposals.isNotEmpty()) {
            val counts = proposals.groupingBy { ProposalStatus.fromWire(it.status).displayLabel }.eachCount()
            appendLine("- 提案状态统计：${counts.entries.joinToString("，") { "${it.key} ${it.value} 份" }}")
        }
        if (uiActions.isNotEmpty()) {
            val actionCounts = uiActions.groupingBy { it.actionType }.eachCount()
            appendLine("- 界面操控统计：${actionCounts.entries.joinToString("，") { "${it.key} ${it.value} 次" }}")
        }
        appendLine()

        appendLine("## 运行统计（共 ${runs.size} 轮）")
        appendLine()
        if (runs.isEmpty()) {
            appendLine("暂无运行记录。")
        } else {
            for (r in runs) {
                val statusLabel = AgentRunStatus.fromWire(r.status).displayLabel
                val hitRate = if (r.promptTokens > 0) String.format("%.1f%%", r.cachedPromptTokens * 100.0 / r.promptTokens) else "-"
                appendLine("### ${r.runId} · $statusLabel")
                appendLine("- 服务商与模型：${r.providerName}（`${r.endpointHost}`） / `${r.model}`")
                appendLine("- 耗时：${r.durationMs}ms · 步数：${r.stepsCount} · 工具调用/失败：${r.toolCallCount}/${r.toolFailureCount}")
                appendLine("- Token：输入 ${r.promptTokens}（缓存 ${r.cachedPromptTokens}，命中率 $hitRate）/ 输出 ${r.completionTokens}${if (r.usageEstimated) " [估算]" else ""}")
                if (!r.errorCategory.isNullOrBlank()) appendLine("- 错误分类：${r.errorCategory}")
                if (!r.guardReason.isNullOrBlank()) appendLine("- 保护原因：${r.guardReason}")

                val steps = runCatching { JSONArray(r.stepsJson) }.getOrNull()
                if (steps != null && steps.length() > 0) {
                    appendLine("- 步骤摘要：")
                    for (i in 0 until steps.length()) {
                        val step = steps.optJSONObject(i) ?: continue
                        val idx = step.optInt("step")
                        val type = step.optString("type")
                        val ms = step.optLong("durationMs")
                        if (type == "tool_call") {
                            appendLine("  - 第 $idx 步：`${step.optString("tool")}` · ${ms}ms · 成功=${step.optBoolean("success")} · 输出=${step.optInt("outputChars")}字 · 错误码=${step.optString("errorCode", "无")}")
                        } else {
                            appendLine("  - 第 $idx 步：$type · ${ms}ms")
                        }
                    }
                }
                appendLine()
            }
        }
        appendProposalTimeline(proposals)
    }

    private fun StringBuilder.appendProposalTimeline(proposals: List<AgentProposalEntity>) {
        val events = proposals.flatMap { proposal ->
            val history = runCatching { JSONArray(proposal.lifecycleEventsJson ?: "[]") }.getOrNull()
                ?: return@flatMap emptyList()
            (0 until history.length()).mapNotNull { i -> history.optJSONObject(i)?.let { proposal to it } }
        }.sortedBy { (_, event) -> event.optString("at") }
        if (events.isEmpty()) return

        appendLine("## 提案操作轨迹")
        appendLine()
        for ((proposal, event) in events) {
            val action = when (event.optString("action")) {
                "apply" -> "确认"
                "revert" -> "撤销"
                "reject" -> "拒绝"
                "cancel" -> "助手撤回"
                "quick_progress" -> "快捷记录进度"
                else -> continue
            }
            val result = when (event.optString("result")) {
                "success" -> "成功"
                "invalid_status" -> "当前状态不允许操作"
                "invalid_data" -> "提案数据不完整"
                "empty_selection" -> "未勾选变更"
                "missing_snapshot" -> "缺少可用的撤销记录"
                "rolled_back" -> "执行失败，已回滚"
                else -> "状态未知"
            }
            val status = ProposalStatus.fromWire(event.optString("status")).displayLabel
            appendLine("- ${event.optString("at")} · 轮次 `${proposal.runId}` · 提案 `${proposal.id}` · $action · $result · $status")
            val total = event.optInt("totalCount")
            val selected = event.optInt("selectedCount")
            val changed = event.optInt("changedCount")
            if (total > 0) appendLine("  - 勾选 $selected / $total 项，实际变更 $changed 项")
            else if (selected > 0 || changed > 0) appendLine("  - 实际变更 $changed 项")
        }
        appendLine()
    }
}
