import { useCallback, useEffect, useMemo, useState } from 'react'
import type React from 'react'
import { studioApi } from '../../api'
import type { AgentPolicyConfig, AgentProposal } from '../../types'

export interface UseAgentProposalsOptions {
  activeSessionId: string | null
  proposalsMap: Record<string, AgentProposal>
  setProposalsMap: React.Dispatch<React.SetStateAction<Record<string, AgentProposal>>>
  policy: AgentPolicyConfig | null
  setPolicy: React.Dispatch<React.SetStateAction<AgentPolicyConfig | null>>
  onDomainsChanged: (domains: string[]) => void
  onToast: (msg: string) => void
}

export function useAgentProposals({
  activeSessionId,
  proposalsMap,
  setProposalsMap,
  policy,
  setPolicy,
  onDomainsChanged,
  onToast
}: UseAgentProposalsOptions) {
  const [sessionAutopilot, setSessionAutopilot] = useState(false)
  const [batchBusy, setBatchBusy] = useState(false)
  const [lastBatchUndo, setLastBatchUndo] = useState<{
    batchGroupId: string
    summary: string
  } | null>(null)

  useEffect(() => {
    setSessionAutopilot(false)
    setLastBatchUndo(null)
  }, [activeSessionId])

  const pendingProposals = useMemo(
    () =>
      Object.values(proposalsMap)
        .filter((p) => p.status === 'pending')
        .sort((a, b) => a.createdAt.localeCompare(b.createdAt)),
    [proposalsMap]
  )

  const pendingTotalDiffs = useMemo(
    () => pendingProposals.reduce((acc, p) => acc + p.diffs.length, 0),
    [pendingProposals]
  )

  const handleBatchCommitProposals = useCallback(
    async (safeOnly: boolean) => {
      if (batchBusy || pendingProposals.length === 0) return
      setBatchBusy(true)
      try {
        const res = await studioApi.agentCommitProposalsBatch(
          pendingProposals.map((p) => p.id),
          safeOnly
        )
        setProposalsMap((prev) => {
          const next = { ...prev }
          for (const item of res.outcomes) {
            if (item.proposal) next[item.proposal.id] = item.proposal
          }
          return next
        })
        if (res.changedDomains.length > 0) {
          onDomainsChanged(res.changedDomains)
        }
        if (res.appliedProposals > 0) {
          setLastBatchUndo({
            batchGroupId: res.batchGroupId,
            summary: `已批量执行 ${res.appliedProposals} 份方案（共 ${res.totalAppliedItems} 项）`
          })
        }
        onToast(res.message)
      } catch (e) {
        onToast(`批量审批失败：${e instanceof Error ? e.message : String(e)}`)
      } finally {
        setBatchBusy(false)
      }
    },
    [batchBusy, pendingProposals, setProposalsMap, onDomainsChanged, onToast]
  )

  const handleBatchRejectProposals = useCallback(async () => {
    if (batchBusy || pendingProposals.length === 0) return
    setBatchBusy(true)
    try {
      let rejectedCount = 0
      for (const p of pendingProposals) {
        try {
          const nextProp = await studioApi.agentRejectProposal(p.id)
          setProposalsMap((prev) => ({ ...prev, [nextProp.id]: nextProp }))
          rejectedCount += 1
        } catch {
          // 忽略单条状态已变化的提案
        }
      }
      onToast(`已放弃 ${rejectedCount} 份待确认方案`)
    } finally {
      setBatchBusy(false)
    }
  }, [batchBusy, pendingProposals, setProposalsMap, onToast])

  const handleRevertLastBatch = useCallback(async () => {
    if (batchBusy || !lastBatchUndo) return
    setBatchBusy(true)
    try {
      const res = await studioApi.agentRevertProposalsBatch(lastBatchUndo.batchGroupId)
      setProposalsMap((prev) => {
        const next = { ...prev }
        for (const item of res.outcomes) {
          if (item.proposal) next[item.proposal.id] = item.proposal
        }
        return next
      })
      if (res.changedDomains.length > 0) {
        onDomainsChanged(res.changedDomains)
      }
      setLastBatchUndo(null)
      onToast(res.message)
    } catch (e) {
      onToast(`整批撤销失败：${e instanceof Error ? e.message : String(e)}`)
    } finally {
      setBatchBusy(false)
    }
  }, [batchBusy, lastBatchUndo, setProposalsMap, onDomainsChanged, onToast])

  const handleSelectApprovalMode = useCallback(
    async (mode: 'balanced' | 'auto_safe' | 'autopilot') => {
      if (mode === 'autopilot') {
        setSessionAutopilot(true)
        onToast('已开启本会话临时托管（切会话或关闭后自动恢复；删除/合并/覆盖手写值仍强制确认）')
        return
      }
      setSessionAutopilot(false)
      if (!policy) return
      try {
        const saved = await studioApi.agentSavePolicy({
          ...policy,
          trustMode: mode
        })
        setPolicy(saved)
        onToast(
          mode === 'auto_safe'
            ? '已切为「安全自动审批」（记账、空值补全与高置信绑定自动生效并可一键撤销）'
            : '已切为「手动确认」模式'
        )
      } catch (e) {
        onToast(`切换审批模式失败：${e instanceof Error ? e.message : String(e)}`)
      }
    },
    [policy, setPolicy, onToast]
  )

  const activeApprovalMode: 'balanced' | 'auto_safe' | 'autopilot' = sessionAutopilot
    ? 'autopilot'
    : policy?.trustMode === 'auto_safe' || policy?.trustMode === 'quick_log'
      ? 'auto_safe'
      : 'balanced'

  return {
    sessionAutopilot,
    batchBusy,
    lastBatchUndo,
    setLastBatchUndo,
    pendingProposals,
    pendingTotalDiffs,
    activeApprovalMode,
    handleBatchCommitProposals,
    handleBatchRejectProposals,
    handleRevertLastBatch,
    handleSelectApprovalMode
  }
}
