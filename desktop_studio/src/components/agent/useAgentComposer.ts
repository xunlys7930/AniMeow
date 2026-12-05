import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type React from 'react'
import { studioApi } from '../../api'
import type { useStudioDialog } from '../StudioDialog'
import type {
  AgentActiveContextChip,
  AgentAttachedImportFile,
  AgentConversationProvider,
  AgentMessage,
  AgentPolicyConfig,
  AgentProfile,
  AgentProposal,
  AgentSession,
  AgentSlashCommand,
  AgentVerifyJobSummary,
  CuratorItem,
  DesktopSettings,
  ImportFileHealthCard
} from '../../types'

export interface UseAgentComposerOptions {
  activeSessionId: string | null
  setActiveSessionId: React.Dispatch<React.SetStateAction<string | null>>
  activeSession: AgentSession | null
  activeSessionRef: React.RefObject<string | null>
  setSessions: React.Dispatch<React.SetStateAction<AgentSession[]>>
  messages: AgentMessage[]
  setMessages: React.Dispatch<React.SetStateAction<AgentMessage[]>>
  setProposalsMap: React.Dispatch<React.SetStateAction<Record<string, AgentProposal>>>
  setVerifyJobs: React.Dispatch<React.SetStateAction<AgentVerifyJobSummary[]>>
  setSummaryDraft: React.Dispatch<React.SetStateAction<string>>
  sessionProvider: {
    sessionId: string
    provider: AgentConversationProvider | null
  } | null
  profiles: AgentProfile[]
  activeProfile: AgentProfile | null
  policy: AgentPolicyConfig | null
  commands: AgentSlashCommand[]
  activeRunId: string | null
  setActiveRunId: React.Dispatch<React.SetStateAction<string | null>>
  activeRunRef: React.MutableRefObject<string | null>
  resetStreamingBuffers: () => void
  activateRunAndFlush: (runId: string) => void
  scrollToBottom: (smooth?: boolean) => void
  sessionAutopilot: boolean
  contextChip?: AgentActiveContextChip | null
  filteredItems?: CuratorItem[]
  filterLabel?: string | null
  settings: DesktopSettings
  dialog: ReturnType<typeof useStudioDialog>
  onToast: (msg: string) => void
}

export function useAgentComposer({
  activeSessionId,
  setActiveSessionId,
  activeSession,
  activeSessionRef,
  setSessions,
  messages,
  setMessages,
  setProposalsMap,
  setVerifyJobs,
  setSummaryDraft,
  sessionProvider,
  profiles,
  activeProfile,
  policy,
  commands,
  activeRunId,
  setActiveRunId,
  activeRunRef,
  resetStreamingBuffers,
  activateRunAndFlush,
  scrollToBottom,
  sessionAutopilot,
  contextChip,
  filteredItems,
  filterLabel,
  settings,
  dialog,
  onToast
}: UseAgentComposerOptions) {
  const [draft, setDraft] = useState('')
  const [attachContext, setAttachContext] = useState(true)
  const [attachFilterSnapshot, setAttachFilterSnapshot] = useState(false)
  const [antiSpoiler, setAntiSpoiler] = useState(true)
  const [slashIndex, setSlashIndex] = useState(0)
  const [pendingImportFile, setPendingImportFile] = useState<{
    filePath: string
    card: ImportFileHealthCard
  } | null>(null)
  const [previewImportJobId, setPreviewImportJobId] = useState<string | null>(null)
  const [pickingImportFile, setPickingImportFile] = useState(false)

  const sendingRef = useRef(false)
  const imeComposingRef = useRef(false)

  useEffect(() => {
    if (policy) {
      setAntiSpoiler(policy.defaultAntiSpoiler)
    }
  }, [policy?.defaultAntiSpoiler])

  const slashMatches = useMemo(() => {
    if (!draft.startsWith('/')) return []
    const token = draft.split(/\s+/)[0].toLowerCase()
    if (draft.includes(' ')) return []
    return commands.filter(
      (c) =>
        c.command.toLowerCase().startsWith(token) ||
        c.label.toLowerCase().includes(token.slice(1))
    )
  }, [draft, commands])

  const pushNoModelDiagnostic = useCallback(
    (sessionId: string | null) => {
      const errMsg: AgentMessage = {
        id: `err-no-model-${Date.now()}`,
        sessionId: sessionId ?? 'local',
        role: 'assistant',
        content: '',
        toolTraces: [],
        uiActions: [],
        memoryEvents: [],
        diagnosticError: {
          code: 'NO_MODEL_CONFIGURED',
          title: '尚未接入大模型',
          explanation: '当前还没有已保存的大模型档案，因此无法发起对话或调用智能体工具。',
          suggestion:
            '请点击下方「打开模型接入配置」，选择 DeepSeek、硅基流动、阿里百炼、OpenAI 或本地 Ollama（免 Key）完成 30 秒接入后再发送。',
          quickFix: 'open_config',
          technicalDetail: 'activeProfile is null (0 profiles configured)'
        },
        createdAt: new Date().toISOString()
      }
      setMessages((prev) => [...prev, errMsg])
      onToast('尚未接入大模型，请先配置一个模型档案')
    },
    [setMessages, onToast]
  )

  const providerHistoryLoaded = sessionProvider?.sessionId === activeSessionId
  const hasModelHistory =
    Boolean(activeSession?.rollingSummary) ||
    messages.some((m) => m?.sessionId === activeSessionId && m.role === 'user')
  const previousProvider =
    hasModelHistory && providerHistoryLoaded
      ? sessionProvider?.provider ?? profiles.find((p) => p.id === activeSession?.profileId)
      : null
  const isCrossProviderSwitch = Boolean(
    activeProfile &&
      previousProvider &&
      ((previousProvider.providerId && previousProvider.providerId !== activeProfile.providerId) ||
        previousProvider.baseUrl.trim().replace(/\/+$/, '') !==
          activeProfile.baseUrl.trim().replace(/\/+$/, ''))
  )

  const handlePickImportFile = useCallback(async () => {
    if (pickingImportFile || activeRunId) return
    setPickingImportFile(true)
    try {
      const filePath = await studioApi.pickImportFile()
      if (!filePath) return
      let sid = activeSessionId
      if (!sid) {
        const created = await studioApi.agentCreateSession(
          '文件整理导入',
          activeProfile?.id ?? null,
          policy?.personaId ?? 'curator'
        )
        sid = created.id
        setActiveSessionId(sid)
        setSessions((prev) => [created, ...prev])
      }
      const card = await studioApi.agentInspectImportFile(sid, filePath)
      setPendingImportFile({ filePath, card })
      onToast(
        `已解析文件「${card.fileName}」（共 ${card.totalRows} 行），发送消息即可让 AI 生成映射规则与分组预览`
      )
    } catch (e) {
      onToast(e instanceof Error ? e.message : String(e))
    } finally {
      setPickingImportFile(false)
    }
  }, [
    pickingImportFile,
    activeRunId,
    activeSessionId,
    activeProfile?.id,
    policy?.personaId,
    setActiveSessionId,
    setSessions,
    onToast
  ])

  const handleSwitchImportSheet = useCallback(
    async (sheetName: string) => {
      if (!pendingImportFile || !activeSessionId || pickingImportFile) return
      setPickingImportFile(true)
      try {
        const card = await studioApi.agentInspectImportFile(
          activeSessionId,
          pendingImportFile.filePath,
          sheetName
        )
        setPendingImportFile({ filePath: pendingImportFile.filePath, card })
      } catch (e) {
        onToast(e instanceof Error ? e.message : String(e))
      } finally {
        setPickingImportFile(false)
      }
    },
    [pendingImportFile, activeSessionId, pickingImportFile, onToast]
  )

  const handleSend = useCallback(
    async (overrideText?: string, overrideSlash?: string | null) => {
      const typedText = (overrideText ?? draft).trim()
      const attached = overrideText ? null : pendingImportFile
      if ((!typedText && !attached) || activeRunId || activeRunRef.current || sendingRef.current)
        return

      const attachedMeta: AgentAttachedImportFile | null = attached
        ? {
            fileId: attached.card.fileId,
            fileName: attached.card.fileName,
            fileExt: attached.card.fileExt,
            sheetName: attached.card.sheetName,
            totalRows: attached.card.totalRows,
            headers: attached.card.headers
          }
        : null
      const rawText = typedText || '请帮我整理这份文件并生成分组导入预览。'

      if (!activeProfile) {
        pushNoModelDiagnostic(activeSessionId)
        return
      }

      let sid = activeSessionId
      if (
        sid &&
        !providerHistoryLoaded &&
        (!activeSession || activeSession.messageCount > 0 || activeSession.rollingSummary)
      ) {
        onToast('聊天记录还在读取，请稍后再发')
        return
      }
      sendingRef.current = true
      try {
        if (sid && isCrossProviderSwitch) {
          const carryHistory = await dialog.confirm({
            title: '切换了不同的模型服务商',
            message: `当前对话之前使用的是「${previousProvider?.name ?? '原模型'}」，现在将切换为「${activeProfile.name}」。继续发送会把当前对话历史发给新服务商。`,
            detail:
              '选「带上历史继续」将把这段聊天记录交给新模型；选「新开空白对话」将保留原对话，用新模型另开一条干净对话。',
            confirmText: '带上历史继续',
            cancelText: '新开空白对话',
            tone: 'warning'
          })
          if (activeSessionRef.current !== sid) return
          if (!carryHistory) {
            const created = await studioApi.agentCreateSession(
              '新对话',
              activeProfile.id,
              policy?.personaId ?? 'curator'
            )
            sid = created.id
            setActiveSessionId(sid)
            setSessions((prev) => [created, ...prev])
            setMessages([])
            setProposalsMap({})
            setVerifyJobs([])
            setSummaryDraft('')
          }
        }
        if (!sid) {
          const created = await studioApi.agentCreateSession(
            '新对话',
            activeProfile.id,
            policy?.personaId ?? 'curator'
          )
          sid = created.id
          setActiveSessionId(sid)
          setSessions((prev) => [created, ...prev])
        }

        let slashCmd = overrideSlash ?? null
        if (!slashCmd && rawText.startsWith('/')) {
          const firstToken = rawText.split(/\s+/)[0]
          if (commands.some((c) => c.command.toLowerCase() === firstToken.toLowerCase())) {
            slashCmd = firstToken
          }
        }

        setDraft('')
        if (attached) setPendingImportFile(null)
        resetStreamingBuffers()
        scrollToBottom(false)

        let filterResultId: string | null = null
        let filterCount: number | null = null
        let effectiveFilterLabel: string | null = null
        if (attachFilterSnapshot && filteredItems && filteredItems.length > 0) {
          try {
            effectiveFilterLabel = filterLabel || `当前筛选结果 (${filteredItems.length} 部)`
            filterResultId = await studioApi.agentSaveFilterSnapshot(
              sid,
              filteredItems,
              effectiveFilterLabel
            )
            filterCount = filteredItems.length
          } catch (err) {
            console.warn('[AgentDrawer] 保存筛选结果快照失败，已降级为不附带筛选快照:', err)
            onToast('附加当前筛选列表快照失败，本次将直接发送消息')
          }
        }

        const baseChip: AgentActiveContextChip | null =
          attachContext && contextChip
            ? { ...contextChip, antiSpoilerEnabled: antiSpoiler }
            : filterResultId
              ? {
                  activeTab: contextChip?.activeTab ?? 'curator',
                  activeSubView: contextChip?.activeSubView ?? null,
                  antiSpoilerEnabled: antiSpoiler
                }
              : null

        const chipPayload: AgentActiveContextChip | null = baseChip
          ? {
              ...baseChip,
              filterResultId,
              filterCount,
              filterLabel: effectiveFilterLabel
            }
          : null

        const runId = await studioApi.agentSendMessage({
          sessionId: sid,
          profileId: activeProfile.id,
          userMessage: rawText,
          slashCommand: slashCmd,
          contextChip: chipPayload,
          currentSettings: settings as unknown as Record<string, unknown>,
          sessionAutopilot,
          attachedFile: attachedMeta
        })
        activateRunAndFlush(runId)
      } catch (e) {
        activeRunRef.current = null
        setActiveRunId(null)
        onToast(e instanceof Error ? e.message : String(e))
      } finally {
        sendingRef.current = false
      }
    },
    [
      draft,
      pendingImportFile,
      activeRunId,
      activeRunRef,
      activeProfile,
      pushNoModelDiagnostic,
      activeSessionId,
      providerHistoryLoaded,
      activeSession,
      onToast,
      isCrossProviderSwitch,
      dialog,
      previousProvider?.name,
      activeSessionRef,
      policy?.personaId,
      setActiveSessionId,
      setSessions,
      setMessages,
      setProposalsMap,
      setVerifyJobs,
      setSummaryDraft,
      commands,
      resetStreamingBuffers,
      scrollToBottom,
      attachFilterSnapshot,
      filteredItems,
      filterLabel,
      attachContext,
      contextChip,
      antiSpoiler,
      settings,
      sessionAutopilot,
      activateRunAndFlush,
      setActiveRunId
    ]
  )

  const handleRegenerateMessage = useCallback(
    async (targetMsg?: AgentMessage) => {
      if (!activeSessionId || activeRunId || activeRunRef.current || sendingRef.current) return
      if (!activeProfile) {
        pushNoModelDiagnostic(activeSessionId)
        return
      }
      const visible = messages.filter((m) => m.role === 'user' || m.role === 'assistant')
      const assistantMsg =
        targetMsg ?? [...visible].reverse().find((m) => m.role === 'assistant')
      if (!assistantMsg) return
      const lastUser = [...visible].reverse().find((m) => m.role === 'user')
      sendingRef.current = true
      const chipPayload: AgentActiveContextChip | null =
        attachContext && contextChip
          ? { ...contextChip, antiSpoilerEnabled: antiSpoiler }
          : null
      try {
        if (!providerHistoryLoaded) return
        if (isCrossProviderSwitch) {
          const carryHistory = await dialog.confirm({
            title: '切换了不同的模型服务商',
            message: `重新生成会把这段聊天记录发给「${activeProfile.name}」。`,
            confirmText: '带上历史继续',
            cancelText: '取消',
            tone: 'warning'
          })
          if (!carryHistory || activeSessionRef.current !== activeSessionId) return
        }
        resetStreamingBuffers()
        scrollToBottom(false)
        const runId = await studioApi.agentSendMessage({
          sessionId: activeSessionId,
          profileId: activeProfile.id,
          userMessage: lastUser?.content ?? '',
          slashCommand: null,
          contextChip: chipPayload,
          currentSettings: settings as unknown as Record<string, unknown>,
          regenerateMessageId: assistantMsg.id
        })
        activateRunAndFlush(runId)
      } catch (e) {
        activeRunRef.current = null
        setActiveRunId(null)
        onToast(e instanceof Error ? e.message : String(e))
      } finally {
        sendingRef.current = false
      }
    },
    [
      activeSessionId,
      activeRunId,
      activeRunRef,
      activeProfile,
      pushNoModelDiagnostic,
      messages,
      attachContext,
      contextChip,
      antiSpoiler,
      providerHistoryLoaded,
      isCrossProviderSwitch,
      dialog,
      activeSessionRef,
      resetStreamingBuffers,
      scrollToBottom,
      settings,
      activateRunAndFlush,
      setActiveRunId,
      onToast
    ]
  )

  return {
    draft,
    setDraft,
    attachContext,
    setAttachContext,
    attachFilterSnapshot,
    setAttachFilterSnapshot,
    antiSpoiler,
    setAntiSpoiler,
    slashIndex,
    setSlashIndex,
    pendingImportFile,
    setPendingImportFile,
    previewImportJobId,
    setPreviewImportJobId,
    pickingImportFile,
    imeComposingRef,
    slashMatches,
    isCrossProviderSwitch,
    handlePickImportFile,
    handleSwitchImportSheet,
    handleSend,
    handleRegenerateMessage
  }
}
