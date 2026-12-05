import { useCallback, useEffect, useRef, useState } from 'react'
import type React from 'react'
import { studioApi } from '../../api'
import type {
  AgentConversationPersona,
  AgentConversationProvider,
  AgentMemoryChangeEvent,
  AgentMessage,
  AgentProposal,
  AgentSettingsUndoRecord,
  AgentStreamEnvelope,
  AgentToolTraceItem,
  AgentUiActionCommand,
  DesktopSettings
} from '../../types'
import type { AgentFloatingStatus } from './AgentFloatingPill'
import {
  appendUniqueMessage,
  appendUniqueTrace,
  bufferEarlyStreamEnvelope,
  takeBufferedStreamEnvelopes,
  upsertMessageById
} from './agentDrawerLogic'

export interface UseAgentStreamOptions {
  activeRunRef: React.MutableRefObject<string | null>
  isDrawerVisible: boolean
  onRunningChange?: (running: boolean) => void
  onExecuteUiAction: (cmd: AgentUiActionCommand) => void
  onApplySettingsPatch: (patch: Partial<DesktopSettings>) => void
  onDomainsChanged: (domains: string[]) => void
  onToast: (msg: string) => void
  refreshMetadata: () => Promise<void>
  refreshSessions: (ensureOne?: boolean) => Promise<void>
  refreshVerifyJobs: (sid: string | null) => Promise<void>
  onSessionTitleUpdated?: (sessionId: string, title: string) => void
  setMessages: React.Dispatch<React.SetStateAction<AgentMessage[]>>
  setProposalsMap: React.Dispatch<React.SetStateAction<Record<string, AgentProposal>>>
  setSessionProvider: React.Dispatch<
    React.SetStateAction<{
      sessionId: string
      provider: AgentConversationProvider | null
    } | null>
  >
  setSessionPersona: React.Dispatch<
    React.SetStateAction<{
      sessionId: string
      persona: AgentConversationPersona | null
    } | null>
  >
  setSummaryDraft: React.Dispatch<React.SetStateAction<string>>
}

export function useAgentStream({
  activeRunRef,
  isDrawerVisible,
  onRunningChange,
  onExecuteUiAction,
  onApplySettingsPatch,
  onDomainsChanged,
  onToast,
  refreshMetadata,
  refreshSessions,
  refreshVerifyJobs,
  onSessionTitleUpdated,
  setMessages,
  setProposalsMap,
  setSessionProvider,
  setSessionPersona,
  setSummaryDraft
}: UseAgentStreamOptions) {
  const [activeRunId, setActiveRunId] = useState<string | null>(null)
  const [streamingContent, setStreamingContent] = useState('')
  const [streamingReasoning, setStreamingReasoning] = useState('')
  const [streamingTraces, setStreamingTraces] = useState<AgentToolTraceItem[]>([])
  const [streamingPendingTool, setStreamingPendingTool] = useState<string | null>(null)
  const [streamingStepText, setStreamingStepText] = useState<string | null>(null)
  const [streamingUiActions, setStreamingUiActions] = useState<AgentUiActionCommand[]>([])
  const [streamingMemEvents, setStreamingMemEvents] = useState<AgentMemoryChangeEvent[]>([])
  const [streamingSettingsUndo, setStreamingSettingsUndo] =
    useState<AgentSettingsUndoRecord | null>(null)
  const [bgFinishState, setBgFinishState] = useState<'none' | 'completed' | 'error'>('none')

  const earlyEventsRef = useRef<Map<string, AgentStreamEnvelope[]>>(new Map())
  const drawerVisibleRef = useRef(isDrawerVisible)

  useEffect(() => {
    onRunningChange?.(activeRunId !== null)
  }, [activeRunId, onRunningChange])

  useEffect(() => {
    drawerVisibleRef.current = isDrawerVisible
    if (isDrawerVisible) {
      setBgFinishState('none')
    }
  }, [isDrawerVisible])

  useEffect(() => {
    activeRunRef.current = activeRunId
  }, [activeRunId, activeRunRef])

  const resetStreamingBuffers = useCallback(() => {
    setStreamingContent('')
    setStreamingReasoning('')
    setStreamingTraces([])
    setStreamingPendingTool(null)
    setStreamingStepText(null)
    setStreamingUiActions([])
    setStreamingMemEvents([])
    setStreamingSettingsUndo(null)
  }, [])

  const processStreamEnvelope = useCallback(
    (env: AgentStreamEnvelope) => {
      const ev = env.event
      switch (ev.type) {
        case 'started':
          setSessionProvider({ sessionId: env.sessionId, provider: ev.modelProvider })
          if (ev.persona) {
            setSessionPersona({ sessionId: env.sessionId, persona: ev.persona })
          }
          if (ev.userMessage) {
            setMessages((prev) => appendUniqueMessage(prev, ev.userMessage))
          }
          break
        case 'stepStart':
          setStreamingStepText(ev.step > 1 ? `第 ${ev.step}/${ev.maxSteps} 步推理中…` : '思考中…')
          break
        case 'delta':
          setStreamingPendingTool(null)
          setStreamingContent((prev) => prev + ev.text)
          break
        case 'reasoningDelta':
          setStreamingReasoning((prev) => prev + ev.text)
          break
        case 'toolStart':
          setStreamingPendingTool(`${ev.label}…`)
          break
        case 'toolResult':
          setStreamingPendingTool(null)
          setStreamingTraces((prev) => appendUniqueTrace(prev, ev.trace))
          if (ev.trace.name === 'prepare_import_dry_run') {
            void refreshVerifyJobs(env.sessionId)
          }
          break
        case 'uiAction':
          setStreamingUiActions((prev) => [...prev, ev.action])
          onExecuteUiAction(ev.action)
          break
        case 'settingsApplied':
          setStreamingSettingsUndo(ev.undo)
          onApplySettingsPatch(ev.undo.patch as Partial<DesktopSettings>)
          onToast(ev.undo.summary)
          break
        case 'memoryChanged':
          setStreamingMemEvents((prev) => [...prev, ev.event])
          void refreshMetadata()
          break
        case 'contextCompacted':
          setSummaryDraft(ev.summary)
          onToast(`长对话已自动整理压缩（归档 ${ev.compactedMessages} 条前文，关键记忆完整保留）`)
          void refreshSessions(false)
          void refreshVerifyJobs(env.sessionId)
          break
        case 'proposalCreated':
          setProposalsMap((prev) => ({ ...prev, [ev.proposal.id]: ev.proposal }))
          break
        case 'quickApplied':
        case 'autoApplied':
          setProposalsMap((prev) => ({ ...prev, [ev.proposal.id]: ev.proposal }))
          onDomainsChanged(ev.changedDomains)
          onToast(ev.summary)
          break
        case 'done':
          activeRunRef.current = null
          setActiveRunId(null)
          resetStreamingBuffers()
          if (!drawerVisibleRef.current) {
            setBgFinishState('completed')
          }
          if (ev.assistantMessage) {
            setMessages((prev) => upsertMessageById(prev, ev.assistantMessage))
          }
          void refreshSessions(false)
          void refreshVerifyJobs(env.sessionId)
          break
        case 'diagnosticError':
          activeRunRef.current = null
          setActiveRunId(null)
          resetStreamingBuffers()
          if (!drawerVisibleRef.current) {
            setBgFinishState('error')
          }
          if (ev.partialMessage) {
            setMessages((prev) => upsertMessageById(prev, ev.partialMessage!))
          } else {
            const errMsg: AgentMessage = {
              id: `err-${Date.now()}`,
              sessionId: env.sessionId,
              role: 'assistant',
              content: '',
              toolTraces: [],
              uiActions: [],
              memoryEvents: [],
              diagnosticError: ev.error,
              createdAt: new Date().toISOString()
            }
            setMessages((prev) => [...prev, errMsg])
          }
          void refreshSessions(false)
          void refreshVerifyJobs(env.sessionId)
          break
      }
    },
    [
      activeRunRef,
      onApplySettingsPatch,
      onDomainsChanged,
      onExecuteUiAction,
      onToast,
      refreshMetadata,
      refreshSessions,
      refreshVerifyJobs,
      resetStreamingBuffers,
      setMessages,
      setProposalsMap,
      setSessionPersona,
      setSessionProvider,
      setSummaryDraft
    ]
  )

  const activateRunAndFlush = useCallback(
    (runId: string) => {
      activeRunRef.current = runId
      setActiveRunId(runId)
      for (const env of takeBufferedStreamEnvelopes(earlyEventsRef.current, runId)) {
        processStreamEnvelope(env)
      }
    },
    [activeRunRef, processStreamEnvelope]
  )

  const processStreamRef = useRef(processStreamEnvelope)
  useEffect(() => {
    processStreamRef.current = processStreamEnvelope
  }, [processStreamEnvelope])

  const titleUpdatedRef = useRef(onSessionTitleUpdated)
  useEffect(() => {
    titleUpdatedRef.current = onSessionTitleUpdated
  }, [onSessionTitleUpdated])

  // 单例订阅 Rust 实时流事件（仅挂载注册一次，异步销毁加 disposed 守卫杜绝重复监听导致提问/输出翻倍）
  useEffect(() => {
    let disposed = false
    let unlisten: (() => void) | null = null
    studioApi
      .onAgentStream((env: AgentStreamEnvelope) => {
        if (disposed) return
        if (env.event.type === 'sessionTitleUpdated') {
          titleUpdatedRef.current?.(env.event.sessionId, env.event.title)
          return
        }
        if (env.runId !== activeRunRef.current) {
          bufferEarlyStreamEnvelope(earlyEventsRef.current, env)
          return
        }
        processStreamRef.current(env)
      })
      .then((fn) => {
        if (disposed) {
          fn()
        } else {
          unlisten = fn
        }
      })
      .catch((err) => {
        console.warn('[AgentDrawer] 订阅助手流式事件失败:', err)
      })
    return () => {
      disposed = true
      if (unlisten) {
        unlisten()
        unlisten = null
      }
    }
  }, [activeRunRef])

  const handleStop = useCallback(async () => {
    if (!activeRunId) return
    try {
      const cancelled = await studioApi.agentCancelRun(activeRunId)
      if (!cancelled) {
        activeRunRef.current = null
        setActiveRunId(null)
        resetStreamingBuffers()
      }
      onToast('已停止生成')
    } catch (err) {
      console.warn('[AgentDrawer] 停止生成请求返回异常:', err)
      activeRunRef.current = null
      setActiveRunId(null)
      resetStreamingBuffers()
      onToast(`停止请求出现异常，已重置本地运行状态：${err instanceof Error ? err.message : String(err)}`)
    }
  }, [activeRunId, activeRunRef, onToast, resetStreamingBuffers])

  const floatingStatus: AgentFloatingStatus = activeRunId
    ? 'running'
    : bgFinishState === 'error'
      ? 'error'
      : bgFinishState === 'completed'
        ? 'completed'
        : 'idle'

  const floatingTitle =
    floatingStatus === 'running'
      ? '助手运行中'
      : floatingStatus === 'error'
        ? '执行异常'
        : floatingStatus === 'completed'
          ? '任务完成'
          : 'AI 助手'

  const floatingDetail =
    floatingStatus === 'running'
      ? streamingPendingTool ?? streamingStepText ?? '思考中…'
      : floatingStatus === 'error'
        ? '查看异常'
        : ''

  return {
    activeRunId,
    setActiveRunId,
    streamingContent,
    streamingReasoning,
    streamingTraces,
    streamingPendingTool,
    streamingStepText,
    streamingUiActions,
    streamingMemEvents,
    streamingSettingsUndo,
    resetStreamingBuffers,
    activateRunAndFlush,
    handleStop,
    floatingStatus,
    floatingTitle,
    floatingDetail
  }
}
