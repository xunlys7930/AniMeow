import React, { useState } from 'react'
import { studioApi } from '../../api'
import {
  isImportJobCommittedStatus,
  isImportJobReadyStatus,
  type AgentProposal,
  type AgentVerifyJobSummary,
  type ImportJobSummary
} from '../../types'

interface AgentImportJobCardProps {
  sessionId: string
  job: ImportJobSummary
  onOpenPreview: (job: ImportJobSummary) => void
  onChanged: () => Promise<void> | void
  onDomainsChanged: (domains: string[]) => void
  onVerifyStarted: (vjob: AgentVerifyJobSummary) => Promise<void> | void
  onProposalCreated?: (proposal: AgentProposal) => void
  onToast?: (msg: string) => void
}

function formatStatusLabel(status: string): string {
  switch (status) {
    case 'dry_run_ready':
      return '预演就绪 · 待确认'
    case 'committed':
      return '已本地落库'
    case 'reverted':
      return '已整批撤销'
    case 'failed':
      return '处理异常'
    default:
      return '草稿'
  }
}

export const AgentImportJobCard: React.FC<AgentImportJobCardProps> = ({
  sessionId,
  job,
  onOpenPreview,
  onChanged,
  onDomainsChanged,
  onVerifyStarted,
  onProposalCreated,
  onToast
}) => {
  const [busyAction, setBusyAction] = useState<'revert' | 'verify' | 'rehydrate' | null>(null)
  const committed = isImportJobCommittedStatus(job.status)
  const ready = isImportJobReadyStatus(job.status)
  const boundCount = job.boundRehydrateCount ?? 0
  const unboundCount = job.unboundVerifyCount ?? 0
  const canRehydrateBound = Boolean(job.canRehydrateBound)

  const handleRevert = async () => {
    if (busyAction) return
    setBusyAction('revert')
    try {
      const res = await studioApi.agentRevertImportJob(sessionId, job.id)
      onDomainsChanged(res.changedDomains)
      await onChanged()
      onToast?.(`已整批撤销 ${res.revertedCount} 条导入记录`)
    } catch (e) {
      onToast?.(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(null)
    }
  }

  const handleRehydrateBound = async () => {
    if (busyAction) return
    setBusyAction('rehydrate')
    try {
      const res = await studioApi.agentRehydrateFromImportJob(sessionId, job.id)
      if (res.proposal) {
        onProposalCreated?.(res.proposal)
        onToast?.(
          `已拉取 ${res.filledCount} 部作品的缺失资料与封面，请在下方变更方案卡片确认落库（支持整批撤销）`
        )
      } else {
        onToast?.('已绑定条目的资料与封面均已完整，无需补全')
      }
      await onChanged()
    } catch (e) {
      onToast?.(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(null)
    }
  }

  const handleStartVerify = async () => {
    if (busyAction) return
    setBusyAction('verify')
    try {
      const vjob = await studioApi.agentStartVerifyFromImportJob(sessionId, job.id, 'all')
      await onVerifyStarted(vjob)
      await onChanged()
      onToast?.(`已创建 Bangumi 核实任务（共 ${vjob.totalCount} 部），正在启动首批后台核实`)
      // 启动首批限流核实（20 条/批，可续跑）
      try {
        await studioApi.agentRunVerifyJobStep(vjob.id, 20, false)
        await onVerifyStarted(vjob)
      } catch (stepErr) {
        onToast?.(
          `核实任务已创建，可在下方核实卡片继续执行：${
            stepErr instanceof Error ? stepErr.message : String(stepErr)
          }`
        )
      }
    } catch (e) {
      onToast?.(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(null)
    }
  }

  return (
    <div className="agent-proposal-card" style={{ margin: '6px 12px' }}>
      <div className="agent-proposal-head">
        <div>
          <strong>清单导入：{job.fileName}</strong>
          <div className="agent-muted" style={{ fontSize: 11.5, marginTop: 2 }}>
            {formatStatusLabel(job.status)}
            {committed ? ` · 已生效 ${job.committedCount} 条` : ''}
            {job.verifyJobId ? ` · 已关联核实 ${job.verifyJobId}` : ''}
          </div>
        </div>
        <span
          className={`agent-proposal-status ${
            committed ? 'is-applied' : ready ? 'is-pending' : 'is-reverted'
          }`}
        >
          {committed ? '已落库' : ready ? '待确认' : job.status === 'reverted' ? '已撤销' : '异常'}
        </span>
      </div>

      <div
        style={{
          display: 'flex',
          flexWrap: 'wrap',
          gap: 8,
          fontSize: 12,
          margin: '8px 0 10px'
        }}
      >
        <span>总计 {job.summary.totalRows} 行</span>
        <span>新增 {job.summary.newCount}</span>
        <span>冲突 {job.summary.conflictCount}</span>
        <span>疑似重名 {job.summary.ambiguousCount}</span>
        <span>异常 {job.summary.errorCount}</span>
      </div>

      <div className="agent-proposal-actions" style={{ flexWrap: 'wrap', gap: 8 }}>
        <button
          type="button"
          className={ready ? 'btn-primary agent-btn-sm' : 'agent-mini-btn'}
          onClick={() => onOpenPreview(job)}
        >
          {ready ? '打开分组预览确认' : '查看导入明细'}
        </button>

        {canRehydrateBound && (
          <button
            type="button"
            className="btn-primary agent-btn-sm"
            disabled={busyAction !== null}
            onClick={handleRehydrateBound}
          >
            {busyAction === 'rehydrate'
              ? '正在拉取缺失资料与封面…'
              : boundCount > 0
                ? `补全已绑定资料与封面（${boundCount} 部）`
                : '补全已绑定资料与封面'}
          </button>
        )}

        {job.canStartVerify && (
          <button
            type="button"
            className={canRehydrateBound ? 'agent-mini-btn' : 'btn-primary agent-btn-sm'}
            disabled={busyAction !== null}
            onClick={handleStartVerify}
          >
            {busyAction === 'verify'
              ? '正在启动核实…'
              : unboundCount > 0
                ? `核实未绑定条目（${unboundCount} 部）`
                : '一键核实 Bangumi'}
          </button>
        )}

        {job.canRevert && (
          <button
            type="button"
            className="agent-mini-btn is-danger"
            disabled={busyAction !== null}
            onClick={handleRevert}
          >
            {busyAction === 'revert' ? '正在撤销…' : '整批撤销'}
          </button>
        )}
      </div>
    </div>
  )
}
