import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type React from 'react'
import { studioApi } from '../../api'
import type { useStudioDialog } from '../StudioDialog'
import type {
  AgentConversationPersona,
  AgentConversationProvider,
  AgentMessage,
  AgentPolicyConfig,
  AgentProfile,
  AgentProposal,
  AgentSession,
  AgentVerifyJobSummary,
  ImportJobSummary
} from '../../types'
import {
  computeTimelineAnchors,
  countRevertibleProposals,
  filterVisibleAgentMessages,
  getDefaultProfileId
} from './agentDrawerLogic'

export interface UseAgentSessionsOptions {
  open: boolean
  floating: boolean
  isDrawerVisible: boolean
  policy: AgentPolicyConfig | null
  profiles: AgentProfile[]
  selectedProfileId: string
  activeRunRef: React.RefObject<string | null>
  dialog: ReturnType<typeof useStudioDialog>
  onToast: (msg: string) => void
}

export function useAgentSessions({
  open,
  floating,
  isDrawerVisible,
  policy,
  profiles,
  selectedProfileId,
  activeRunRef,
  dialog,
  onToast
}: UseAgentSessionsOptions) {
  const [showSessions, setShowSessions] = useState(false)
  const [showSummaryBox, setShowSummaryBox] = useState(false)
  const [summaryDraft, setSummaryDraft] = useState('')
  const [compacting, setCompacting] = useState(false)

  const [sessions, setSessions] = useState<AgentSession[]>([])
  const [sessionSearch, setSessionSearch] = useState('')
  const [showArchivedSessions, setShowArchivedSessions] = useState(false)
  const [activeSessionId, setActiveSessionId] = useState<string | null>(null)
  const [renamingSessionId, setRenamingSessionId] = useState<string | null>(null)
  const [renameText, setRenameText] = useState('')

  const [messages, setMessages] = useState<AgentMessage[]>([])
  const [proposalsMap, setProposalsMap] = useState<Record<string, AgentProposal>>({})
  const [verifyJobs, setVerifyJobs] = useState<AgentVerifyJobSummary[]>([])
  const [importJobs, setImportJobs] = useState<ImportJobSummary[]>([])
  const [proposalJobAnchors, setProposalJobAnchors] = useState<Record<string, string>>({})
  const [sessionProvider, setSessionProvider] = useState<{
    sessionId: string
    provider: AgentConversationProvider | null
  } | null>(null)
  const [sessionPersona, setSessionPersona] = useState<{
    sessionId: string
    persona: AgentConversationPersona | null
  } | null>(null)
  const [sessionLoadSeq, setSessionLoadSeq] = useState(0)

  const activeSessionRef = useRef<string | null>(null)
  const loadSeqRef = useRef(0)

  useEffect(() => {
    activeSessionRef.current = activeSessionId
  }, [activeSessionId])

  const activeSession = useMemo(
    () => sessions.find((s) => s.id === activeSessionId) ?? null,
    [sessions, activeSessionId]
  )

  const refreshSessions = useCallback(
    async (ensureOne = false) => {
      try {
        let list = await studioApi.agentListSessions(showArchivedSessions, sessionSearch)
        if (ensureOne && list.length === 0 && !sessionSearch.trim() && !showArchivedSessions) {
          const defaultPid = getDefaultProfileId(profiles) || null
          const created = await studioApi.agentCreateSession(
            '新对话',
            defaultPid,
            policy?.personaId ?? 'curator'
          )
          list = [created]
        }
        setSessions(list)
        if (!activeSessionRef.current && list.length > 0) {
          setActiveSessionId(list[0].id)
        }
      } catch (err) {
        console.warn('[AgentDrawer] 加载会话列表失败:', err)
        onToast(`加载对话列表失败：${err instanceof Error ? err.message : String(err)}`)
      }
    },
    [showArchivedSessions, sessionSearch, profiles, policy?.personaId, onToast]
  )

  const refreshVerifyJobs = useCallback(async (sid: string | null) => {
    if (!sid) {
      setVerifyJobs([])
      setImportJobs([])
      return
    }
    try {
      const [jobs, impJobs] = await Promise.all([
        studioApi.agentListVerifyJobs(sid),
        studioApi.agentListImportJobs(sid).catch((err) => {
          console.warn('[AgentDrawer] 加载清单导入任务失败:', err)
          return [] as ImportJobSummary[]
        })
      ])
      setVerifyJobs(jobs)
      setImportJobs(impJobs)
    } catch (err) {
      console.warn('[AgentDrawer] 加载后台核查任务失败:', err)
      setVerifyJobs([])
    }
  }, [])

  const loadSessionContent = useCallback(
    async (sid: string) => {
      const seq = ++loadSeqRef.current
      try {
        const [data, jobs, impJobs] = await Promise.all([
          studioApi.agentLoadSessionData(sid),
          studioApi.agentListVerifyJobs(sid).catch((err) => {
            console.warn('[AgentDrawer] 读取核查任务失败，已降级为空列表:', err)
            return [] as AgentVerifyJobSummary[]
          }),
          studioApi.agentListImportJobs(sid).catch((err) => {
            console.warn('[AgentDrawer] 读取清单导入任务失败，已降级为空列表:', err)
            return [] as ImportJobSummary[]
          })
        ])
        if (seq !== loadSeqRef.current) return
        setMessages(data.messages)
        setSessionProvider({ sessionId: sid, provider: data.lastModelProvider })
        setSessionPersona({ sessionId: sid, persona: data.lastUsedPersona })
        const map: Record<string, AgentProposal> = {}
        for (const p of data.proposals) {
          map[p.id] = p
        }
        setProposalsMap(map)
        setVerifyJobs(jobs)
        setImportJobs(impJobs)
        setProposalJobAnchors({})
        setSessionLoadSeq((n) => n + 1)
      } catch (err) {
        console.warn('[AgentDrawer] 加载对话历史失败:', err)
        onToast(`读取历史对话失败：${err instanceof Error ? err.message : String(err)}`)
      }
    },
    [onToast]
  )

  useEffect(() => {
    if (!open && !floating) return
    refreshSessions(true)
  }, [open, floating, refreshSessions])

  useEffect(() => {
    if (!open) return
    const timer = window.setTimeout(() => {
      refreshSessions(false)
    }, 180)
    return () => window.clearTimeout(timer)
  }, [sessionSearch, showArchivedSessions, open, refreshSessions])

  useEffect(() => {
    if (isDrawerVisible && activeSessionId) {
      loadSessionContent(activeSessionId)
      const found = sessions.find((s) => s.id === activeSessionId)
      setSummaryDraft(found?.rollingSummary ?? '')
    }
  }, [isDrawerVisible, activeSessionId, loadSessionContent])

  const visibleMessages = useMemo(() => filterVisibleAgentMessages(messages), [messages])

  const lastAssistantId = useMemo(() => {
    for (let i = visibleMessages.length - 1; i >= 0; i--) {
      if (visibleMessages[i].role === 'assistant') return visibleMessages[i].id
    }
    return null
  }, [visibleMessages])

  const timelineAnchors = useMemo(
    () =>
      computeTimelineAnchors({
        visibleMessages,
        importJobs,
        verifyJobs,
        proposalsMap,
        proposalJobAnchors
      }),
    [importJobs, verifyJobs, visibleMessages, proposalsMap, proposalJobAnchors]
  )

  const handleCreateSession = useCallback(
    async (explicitProfileId?: string | null, explicitPersonaId?: string | null) => {
      if (activeRunRef.current) return
      const targetPersonaId =
        explicitPersonaId?.trim() || policy?.personaId?.trim() || 'curator'

      if (
        !explicitProfileId &&
        activeSessionId &&
        visibleMessages.length === 0 &&
        !activeSession?.rollingSummary
      ) {
        if (explicitPersonaId?.trim() && activeSession && activeSession.personaId !== targetPersonaId) {
          try {
            const updated = await studioApi.agentUpdateSession({
              sessionId: activeSessionId,
              personaId: targetPersonaId
            })
            setSessions((prev) => prev.map((s) => (s.id === updated.id ? updated : s)))
            setSessionPersona({ sessionId: updated.id, persona: null })
            setShowSessions(false)
            onToast('已将当前空对话切换为所选人设')
            return
          } catch (err) {
            onToast(`切换对话人设失败：${err instanceof Error ? err.message : String(err)}`)
            return
          }
        }
        setShowSessions(false)
        onToast('当前已经是空的新对话')
        return
      }
      const existingEmpty = !explicitProfileId
        ? sessions.find((s) => !s.archived && s.messageCount === 0 && !s.rollingSummary)
        : undefined
      if (existingEmpty) {
        let targetSession = existingEmpty
        if (existingEmpty.personaId !== targetPersonaId) {
          try {
            targetSession = await studioApi.agentUpdateSession({
              sessionId: existingEmpty.id,
              personaId: targetPersonaId
            })
            setSessions((prev) =>
              prev.map((s) => (s.id === targetSession.id ? targetSession : s))
            )
          } catch (err) {
            onToast(`切换空对话人设失败：${err instanceof Error ? err.message : String(err)}`)
            return
          }
        }
        setSessionPersona({ sessionId: targetSession.id, persona: null })
        setActiveSessionId(targetSession.id)
        setMessages([])
        setProposalsMap({})
        setSummaryDraft('')
        setShowSessions(false)
        onToast(
          explicitPersonaId?.trim()
            ? '已切换到空对话并应用新人设'
            : '已切换到已有的空对话'
        )
        return
      }
      try {
        const targetProfileId = explicitProfileId ?? (getDefaultProfileId(profiles) || null)
        const created = await studioApi.agentCreateSession(
          '新对话',
          targetProfileId,
          targetPersonaId
        )
        setSessions((prev) => [created, ...prev])
        setSessionPersona({ sessionId: created.id, persona: null })
        setActiveSessionId(created.id)
        setMessages([])
        setProposalsMap({})
        setSummaryDraft('')
        setShowSessions(false)
      } catch (err) {
        onToast(`新建对话失败：${err instanceof Error ? err.message : String(err)}`)
      }
    },
    [
      activeRunRef,
      activeSessionId,
      activeSession,
      visibleMessages.length,
      sessions,
      profiles,
      policy?.personaId,
      onToast
    ]
  )

  const handleCompactNow = useCallback(async () => {
    if (!activeSessionId || compacting || activeRunRef.current) return
    setCompacting(true)
    try {
      const res = await studioApi.agentCompactSession(
        activeSessionId,
        selectedProfileId || null,
        policy?.maxHistoryTurns ?? 6
      )
      if (res.compacted && res.summary) {
        setSummaryDraft(res.summary)
        setShowSummaryBox(true)
        onToast(`已将较早的 ${res.compactedMessages} 条对话压缩为滚动摘要，后续长对话更省 Token`)
        refreshSessions(false)
      } else {
        onToast('当前对话还比较精简，暂无需压缩')
      }
    } catch (e) {
      onToast(e instanceof Error ? e.message : String(e))
    } finally {
      setCompacting(false)
    }
  }, [
    activeSessionId,
    compacting,
    activeRunRef,
    selectedProfileId,
    policy?.maxHistoryTurns,
    onToast,
    refreshSessions
  ])

  const handleSaveSummaryManual = useCallback(async () => {
    if (!activeSessionId) return
    await studioApi.agentUpdateSession({
      sessionId: activeSessionId,
      rollingSummary: summaryDraft
    })
    refreshSessions(false)
    onToast(summaryDraft.trim() ? '已更新本对话滚动摘要' : '已清空滚动摘要')
  }, [activeSessionId, summaryDraft, refreshSessions, onToast])

  const handleExportSession = useCallback(async () => {
    if (!activeSessionId || !activeSession) return
    try {
      const savedPath = await studioApi.agentExportSessionMarkdown(
        activeSessionId,
        activeSession.title || '追番喵AI对话'
      )
      if (savedPath) onToast('对话已导出为 Markdown 文件')
    } catch (e) {
      onToast(e instanceof Error ? e.message : String(e))
    }
  }, [activeSessionId, activeSession, onToast])

  const handleClearSession = useCallback(async () => {
    if (!activeSessionId || activeRunRef.current) return
    const revertibleCount = countRevertibleProposals(Object.values(proposalsMap))
    const ok = await dialog.confirm({
      title: '清空当前对话消息？',
      message:
        revertibleCount > 0
          ? `清空后，本对话里最近 ${revertibleCount} 次藏品修改将无法再从这里一键撤销。`
          : '会清除当前对话的消息和滚动摘要，但保留你的长期记忆和藏品库数据。',
      detail:
        revertibleCount > 0
          ? '如果之后可能还要撤销修改，建议改为在左侧「对话」列表里点「归档」保留撤销记录。'
          : undefined,
      confirmText: '确认清空',
      tone: 'danger'
    })
    if (!ok) return
    await studioApi.agentClearSession(activeSessionId)
    setSessionProvider({ sessionId: activeSessionId, provider: null })
    setSessionPersona({ sessionId: activeSessionId, persona: null })
    setMessages([])
    setProposalsMap({})
    setVerifyJobs([])
    setSummaryDraft('')
    refreshSessions(false)
    onToast('已清空当前对话')
  }, [activeSessionId, activeRunRef, proposalsMap, dialog, refreshSessions, onToast])

  const handleDeleteSession = useCallback(
    async (sess: AgentSession) => {
      let revertibleCount = 0
      try {
        if (sess.id === activeSessionId) {
          revertibleCount = countRevertibleProposals(Object.values(proposalsMap))
        } else {
          const data = await studioApi.agentLoadSessionData(sess.id)
          revertibleCount = countRevertibleProposals(data.proposals)
        }
      } catch {
        revertibleCount = 0
      }
      const ok = await dialog.confirm({
        title: `删除对话「${sess.title}」？`,
        message:
          revertibleCount > 0
            ? `删除后，该对话里最近 ${revertibleCount} 次已执行的藏品修改将无法再从这里一键撤销。`
            : '该对话记录将被永久移除，不影响长期记忆与藏品库。',
        detail:
          revertibleCount > 0
            ? '如需保留撤销入口，建议取消删除并点击「归档」按钮。'
            : undefined,
        confirmText: '确认删除',
        tone: 'danger'
      })
      if (!ok) return
      await studioApi.agentDeleteSession(sess.id)
      if (activeSessionId === sess.id) {
        setActiveSessionId(null)
        setMessages([])
        setProposalsMap({})
        setVerifyJobs([])
      }
      await refreshSessions(true)
      onToast('已删除对话')
    },
    [activeSessionId, proposalsMap, dialog, refreshSessions, onToast]
  )

  const handleForkFromMessage = useCallback(
    async (msg: AgentMessage) => {
      if (!activeSessionId || activeRunRef.current) return
      try {
        const forked = await studioApi.agentForkSession(activeSessionId, msg.id)
        setSessions((prev) => [forked, ...prev])
        setActiveSessionId(forked.id)
        onToast(`已从该节点分叉出平行对话「${forked.title}」`)
      } catch (e) {
        onToast(e instanceof Error ? e.message : String(e))
      }
    },
    [activeSessionId, activeRunRef, onToast]
  )

  const handleSwitchVersion = useCallback(
    async (msg: AgentMessage, versionIdx: number) => {
      if (!activeSessionId || activeRunRef.current) return
      try {
        const updated = await studioApi.agentSwitchMessageVersion(
          activeSessionId,
          msg.id,
          versionIdx
        )
        setMessages((prev) => prev.map((m) => (m.id === updated.id ? updated : m)))
      } catch (e) {
        onToast(e instanceof Error ? e.message : String(e))
      }
    },
    [activeSessionId, activeRunRef, onToast]
  )

  const handleEditResend = useCallback(
    async (msg: AgentMessage): Promise<string | null> => {
      if (!activeSessionId || activeRunRef.current) return null
      await studioApi.agentTruncateSessionFrom(activeSessionId, msg.id)
      await loadSessionContent(activeSessionId)
      return msg.content
    },
    [activeSessionId, activeRunRef, loadSessionContent]
  )

  return {
    showSessions,
    setShowSessions,
    showSummaryBox,
    setShowSummaryBox,
    summaryDraft,
    setSummaryDraft,
    compacting,
    sessions,
    setSessions,
    sessionSearch,
    setSessionSearch,
    showArchivedSessions,
    setShowArchivedSessions,
    activeSessionId,
    setActiveSessionId,
    renamingSessionId,
    setRenamingSessionId,
    renameText,
    setRenameText,
    messages,
    setMessages,
    proposalsMap,
    setProposalsMap,
    verifyJobs,
    setVerifyJobs,
    importJobs,
    proposalJobAnchors,
    setProposalJobAnchors,
    sessionProvider,
    setSessionProvider,
    sessionPersona,
    setSessionPersona,
    sessionLoadSeq,
    activeSessionRef,
    activeSession,
    visibleMessages,
    lastAssistantId,
    timelineAnchors,
    refreshSessions,
    refreshVerifyJobs,
    loadSessionContent,
    handleCreateSession,
    handleCompactNow,
    handleSaveSummaryManual,
    handleExportSession,
    handleClearSession,
    handleDeleteSession,
    handleForkFromMessage,
    handleSwitchVersion,
    handleEditResend
  }
}
