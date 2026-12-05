import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { studioApi } from '../../api'
import { StudioSelect, type StudioSelectOption } from '../StudioSelect'
import { useStudioDialog } from '../StudioDialog'
import { useDraggablePanel, useFloatingLayer } from '../../utils/floatingLayer'
import { useModalFocusRestore } from '../../hooks/useModalFocusRestore'
import {
  animateFlipMorph,
  measureRect,
  MOTION_DURATION,
  MOTION_EASING
} from '../../utils/continuityMotion'
import { startNativeWindowDragFromEvent, type AgentPillSnapshot } from '../../utils/popout'
import {
  formatAgentDateDivider,
  formatAgentFullTimestamp,
  formatAgentSessionTime,
  getLocalDayKey
} from '../../utils/agentTime'
import type {
  AgentActiveContextChip,
  AgentDiagnosticError,
  AgentMessage,
  AgentPersona,
  AgentPersonaMode,
  AgentPolicyConfig,
  AgentProfile,
  AgentProposal,
  AgentSlashCommand,
  AgentUiActionCommand,
  AgentVerifyJobSummary,
  CuratorItem,
  DesktopSettings
} from '../../types'
import { AgentConfigModal, type AgentConfigTab } from './AgentConfigModal'
import {
  IconActivity,
  IconBolt,
  IconBrain,
  IconPin,
  IconShield,
  IconSliders,
  IconSpark,
  IconSummary,
  IconUpload
} from './AgentIcons'
import { AgentFloatingPill, type MorphRect } from './AgentFloatingPill'
import { AgentImportJobCard } from './AgentImportJobCard'
import { AgentImportPreviewModal } from './AgentImportPreviewModal'
import { AgentMessageItem, RoleplayAvatarHeader, SimpleMarkdown } from './AgentMessageItem'
import { CoverImage } from '../CoverImage'
import { AgentProposalCard } from './AgentProposalCard'
import { AgentTrajectoryModal } from './AgentTrajectoryModal'
import { AgentVerifyJobCard } from './AgentVerifyJobCard'
import { resolveStarterPrompts } from './starterPrompts'
import { useAgentAutoScroll } from './useAgentAutoScroll'
import { useAgentComposer } from './useAgentComposer'
import { useAgentProposals } from './useAgentProposals'
import { useAgentSessions } from './useAgentSessions'
import { useAgentStream } from './useAgentStream'
import {
  getDefaultProfileId,
  getPersonaCacheNoticeReason,
  resolveSessionProfileId,
  type PersonaCacheNoticeReason
} from './agentDrawerLogic'

function PersonaCacheSwitchNotice({
  reason,
  personaName,
  onCreateSession,
  onSuppressForever
}: {
  reason: PersonaCacheNoticeReason
  personaName: string
  onCreateSession: () => void
  onSuppressForever: () => void
}) {
  const [dismissed, setDismissed] = useState(false)
  if (dismissed) return null
  const isModified = reason === 'modified'
  return (
    <div
      className="agent-context-bar"
      style={{
        justifyContent: 'space-between',
        flexWrap: 'wrap',
        borderColor: 'var(--border-strong)',
        background: 'color-mix(in srgb, var(--bg-surface) 90%, var(--accent) 10%)'
      }}
    >
      <span style={{ fontSize: '0.8846rem' }}>
        {isModified
          ? `「${personaName}」的人设内容已修改，建议新开对话让新设定干净生效（继续在本对话发送会受前文语气影响且需重算缓存）`
          : `已切换为「${personaName}」，继续在本对话发送会重新计算上下文缓存，且旧对话语气可能影响新设定（建议新开对话）`}
      </span>
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
        <button type="button" className="agent-mini-btn" onClick={onCreateSession}>
          {isModified ? '用新设定新开对话' : '用新人设新开对话'}
        </button>
        <button type="button" className="agent-mini-btn" onClick={() => setDismissed(true)}>
          关闭提示
        </button>
        <button
          type="button"
          className="agent-mini-btn"
          onClick={() => {
            setDismissed(true)
            onSuppressForever()
          }}
        >
          不再提醒
        </button>
      </div>
    </div>
  )
}

function ProviderSwitchNotice({
  profileName,
  onCreateSession
}: {
  profileName: string
  onCreateSession: () => void
}) {
  const [dismissed, setDismissed] = useState(false)

  if (dismissed) return null

  return (
    <div
      className="agent-context-bar"
      style={{
        justifyContent: 'space-between',
        flexWrap: 'wrap',
        borderColor: 'var(--accent)',
        background: 'color-mix(in srgb, var(--accent) 8%, transparent)'
      }}
    >
      <span style={{ fontSize: '0.8846rem' }}>
        已切换至新服务商「{profileName}」，发送前将确认是否携带本对话历史
      </span>
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
        <button type="button" className="agent-mini-btn" onClick={onCreateSession}>
          用新模型新开对话
        </button>
        <button type="button" className="agent-mini-btn" onClick={() => setDismissed(true)}>
          关闭提示
        </button>
      </div>
    </div>
  )
}

interface AgentDrawerProps {
  open: boolean
  floating?: boolean
  onClose: () => void
  onToggleFloating?: (floating: boolean) => void
  onPopOut?: () => void
  onRunningChange?: (running: boolean) => void
  onPillStateChange?: (snapshot: AgentPillSnapshot) => void
  externalControlsRef?: React.MutableRefObject<{ stop: () => void } | null>
  standalone?: boolean
  contextChip: AgentActiveContextChip | null
  filteredItems?: CuratorItem[]
  filterLabel?: string | null
  settings: DesktopSettings
  onApplySettingsPatch: (patch: Partial<DesktopSettings>) => void
  onExecuteUiAction: (action: AgentUiActionCommand) => void
  onOpenWork?: (kind: string, id: number) => void
  onDomainsChanged: (domains: string[]) => void
  onToast: (msg: string) => void
}

const PERSONA_LABELS: Record<string, string> = {
  curator: '温和策展官',
  otaku_friend: '二次元老友',
  efficient: '极简效率派',
  spoiler_guard: '防剧透伴看',
  diagnostic: '专业诊断',
  custom: '自定义人设'
}

export const AgentDrawer: React.FC<AgentDrawerProps> = ({
  open,
  floating = false,
  onClose,
  onToggleFloating,
  onPopOut,
  onRunningChange,
  onPillStateChange,
  externalControlsRef,
  standalone = false,
  contextChip,
  filteredItems,
  filterLabel,
  settings,
  onApplySettingsPatch,
  onExecuteUiAction,
  onOpenWork,
  onDomainsChanged,
  onToast
}) => {
  const dialog = useStudioDialog()
  const { zIndex: drawerZ, bringToFront: bringDrawerToFront } = useFloatingLayer(
    open || floating,
    'panel'
  )
  const {
    offset: drawerOffset,
    isMoved: drawerMoved,
    resetOffset: resetDrawerOffset,
    dragHandlers: drawerDragHandlers
  } = useDraggablePanel({ open, minY: -8 })
  const drawerAsideRef = useRef<HTMLElement | null>(null)
  const [pillMorphOrigin, setPillMorphOrigin] = useState<MorphRect | null>(null)
  const drawerMorphOriginRef = useRef<MorphRect | null>(null)
  const wideMorphOriginRef = useRef<MorphRect | null>(null)
  const [wideMode, setWideMode] = useState(false)

  const [configOpen, setConfigOpen] = useState(false)
  const [configTab, setConfigTab] = useState<AgentConfigTab>('models')
  const [trajectoryOpen, setTrajectoryOpen] = useState(false)

  const [profiles, setProfiles] = useState<AgentProfile[]>([])
  const [selectedProfileId, setSelectedProfileId] = useState<string>('')
  const [policy, setPolicy] = useState<AgentPolicyConfig | null>(null)
  const [personas, setPersonas] = useState<AgentPersona[]>([])
  const [commands, setCommands] = useState<AgentSlashCommand[]>([])
  const [memoryCount, setMemoryCount] = useState(0)

  const feedRef = useRef<HTMLDivElement | null>(null)
  const activeRunRef = useRef<string | null>(null)
  const isDrawerVisible = open && !floating

  useModalFocusRestore(isDrawerVisible, drawerAsideRef, {
    disabled: standalone || floating,
    initialFocusSelector: '.agent-composer textarea, .agent-composer input'
  })

  const personaOptions = useMemo<StudioSelectOption[]>(
    () => [
      ...Object.entries(PERSONA_LABELS).map(([k, lbl]) => ({
        value: k,
        label: lbl
      })),
      ...personas.map((p) => ({
        value: p.id,
        label: p.name,
        sublabel: p.summary,
        badges: [p.mode === 'pure_roleplay' ? '纯扮演' : '角色助手']
      }))
    ],
    [personas]
  )

  const personaLabelMap = useMemo(() => {
    const map: Record<string, string> = { ...PERSONA_LABELS }
    for (const p of personas) {
      map[p.id] = p.name
    }
    return map
  }, [personas])

  const profileSelectOptions = useMemo<StudioSelectOption[]>(
    () =>
      profiles.map((p) => {
        const badges: string[] = []
        if (p.isDefault) badges.push('默认')
        if (p.enableWebSearch) badges.push('联网')
        if (!p.supportsTools) badges.push('纯聊')
        return {
          value: p.id,
          label: p.name,
          sublabel: p.model,
          badges,
          title: `${p.name} (${p.model})`
        }
      }),
    [profiles]
  )

  const activeProfile = useMemo(
    () => profiles.find((p) => p.id === selectedProfileId) ?? profiles[0] ?? null,
    [profiles, selectedProfileId]
  )

  const refreshMetadata = useCallback(async () => {
    try {
      const [profs, pol, pers, cmds, mems] = await Promise.all([
        studioApi.agentListProfiles(),
        studioApi.agentGetPolicy(),
        studioApi.agentListPersonas(),
        studioApi.agentListCommands(),
        studioApi.agentListMemories()
      ])
      setProfiles(profs)
      setPolicy(pol)
      setPersonas(pers)
      setCommands(cmds)
      setMemoryCount(mems.filter((m) => m.enabled).length)
      if (profs.length > 0) {
        const defaultId = getDefaultProfileId(profs)
        setSelectedProfileId((prev) =>
          prev && profs.some((p) => p.id === prev) ? prev : defaultId
        )
      } else {
        setSelectedProfileId('')
      }
    } catch (err) {
      console.warn('[AgentDrawer] 加载助手配置失败:', err)
      onToast(`加载 AI 助手配置失败：${err instanceof Error ? err.message : String(err)}`)
    }
  }, [onToast])

  useEffect(() => {
    if (!open && !floating) return
    refreshMetadata()
  }, [open, floating, refreshMetadata])

  const {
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
    setVerifyJobs,
    importJobs,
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
    handleCreateSession,
    handleCompactNow,
    handleSaveSummaryManual,
    handleExportSession,
    handleClearSession,
    handleDeleteSession,
    handleForkFromMessage,
    handleSwitchVersion,
    handleEditResend: sessionHandleEditResend
  } = useAgentSessions({
    open,
    floating,
    isDrawerVisible,
    policy,
    profiles,
    selectedProfileId,
    activeRunRef,
    dialog,
    onToast
  })

  // 会话级模型独立绑定：切换对话时恢复该对话各自保存的模型（不再沿用上个对话的模型）
  const activeSessionLastProfileId =
    sessionProvider?.sessionId === activeSessionId ? sessionProvider?.provider?.profileId : null
  useEffect(() => {
    if (!activeSessionId || profiles.length === 0) return
    const resolved = resolveSessionProfileId(activeSession, profiles, activeSessionLastProfileId)
    if (resolved) {
      setSelectedProfileId((prev) => (prev === resolved ? prev : resolved))
    }
  }, [activeSessionId, activeSession?.profileId, activeSessionLastProfileId, profiles])

  const handleProposalDomainsChanged = useCallback(
    (domains?: string[]) => {
      if (!domains || domains.length === 0) return
      const assistantDomains = new Set([
        'agent_personas',
        'agent_memories',
        'agent_commands',
        'agent_sessions'
      ])
      if (domains.some((d) => assistantDomains.has(d))) {
        void refreshMetadata()
        void refreshSessions(false)
      }
      const libraryDomains = domains.filter((d) => !assistantDomains.has(d))
      if (libraryDomains.length > 0) {
        onDomainsChanged(libraryDomains)
      }
    },
    [refreshMetadata, refreshSessions, onDomainsChanged]
  )

  const {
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
  } = useAgentProposals({
    activeSessionId,
    proposalsMap,
    setProposalsMap,
    policy,
    setPolicy,
    onDomainsChanged: handleProposalDomainsChanged,
    onToast
  })

  const {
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
  } = useAgentStream({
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
    onSessionTitleUpdated: (sid, nextTitle) => {
      setSessions((prev) =>
        prev.map((s) => (s.id === sid ? { ...s, title: nextTitle } : s))
      )
    },
    setMessages,
    setProposalsMap,
    setSessionProvider,
    setSessionPersona,
    setSummaryDraft
  })

  // 智能滚动控制：进入旧对话首帧前瞬时定格最新内容；流式回复时支持随时上翻浏览历史，不抢滚动条
  const {
    showScrollToBottom,
    hasUnreadBelow,
    scrollToBottom,
    handleFeedScroll,
    handleFeedWheel
  } = useAgentAutoScroll({
    feedRef,
    visible: isDrawerVisible,
    sessionKey: activeSessionId,
    sessionLoadSeq,
    isStreaming: Boolean(activeRunId),
    messageCount: messages.length,
    streamingContentLen: streamingContent.length,
    streamingReasoningLen: streamingReasoning.length,
    streamingTracesCount: streamingTraces.length,
    streamingPendingTool,
    streamingStepText
  })

  const {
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
  } = useAgentComposer({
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
  })

  const handleEditResend = async (msg: AgentMessage) => {
    const restored = await sessionHandleEditResend(msg)
    if (restored !== null) {
      setDraft(restored)
    }
  }

  const handleQuickFix = async (err: AgentDiagnosticError) => {
    if (err.quickFix === 'open_config') {
      setConfigTab('models')
      setConfigOpen(true)
      return
    }
    if (err.quickFix === 'apply_suggested_url' && err.suggestedBaseUrl && activeProfile) {
      await studioApi.agentSaveProfile({
        id: activeProfile.id,
        name: activeProfile.name,
        providerId: activeProfile.providerId,
        baseUrl: err.suggestedBaseUrl,
        model: activeProfile.model,
        temperature: activeProfile.temperature,
        maxSteps: activeProfile.maxSteps,
        maxTurnTokens: activeProfile.maxTurnTokens,
        supportsTools: activeProfile.supportsTools,
        supportsReasoning: activeProfile.supportsReasoning,
        enableWebSearch: activeProfile.enableWebSearch,
        isDefault: activeProfile.isDefault
      })
      await refreshMetadata()
      onToast(`已自动修正接口地址为 ${err.suggestedBaseUrl}`)
      return
    }
    if (err.quickFix === 'disable_tools' && activeProfile) {
      await studioApi.agentSaveProfile({
        id: activeProfile.id,
        name: activeProfile.name,
        providerId: activeProfile.providerId,
        baseUrl: activeProfile.baseUrl,
        model: activeProfile.model,
        temperature: activeProfile.temperature,
        maxSteps: activeProfile.maxSteps,
        maxTurnTokens: activeProfile.maxTurnTokens,
        supportsTools: false,
        supportsReasoning: activeProfile.supportsReasoning,
        enableWebSearch: activeProfile.enableWebSearch,
        isDefault: activeProfile.isDefault
      })
      await refreshMetadata()
      onToast('已切换当前模型档案为「仅对话模式」，现在可重试发送')
      return
    }
    if (err.quickFix === 'retry') {
      await handleRegenerateMessage()
    }
  }

  useLayoutEffect(() => {
    if (!isDrawerVisible) return
    const fromRect = drawerMorphOriginRef.current
    if (!fromRect) return
    drawerMorphOriginRef.current = null
    animateFlipMorph(drawerAsideRef.current, fromRect, {
      duration: MOTION_DURATION.morph,
      easing: MOTION_EASING.snappy,
      minScaleX: 0.24,
      maxScaleX: 1,
      minScaleY: 0.12,
      maxScaleY: 1,
      baseOffset: drawerMoved ? drawerOffset : undefined,
      fromOpacity: 0.4,
      skipWhenReduced: true
    })
  }, [isDrawerVisible, drawerMoved, drawerOffset.x, drawerOffset.y])

  useLayoutEffect(() => {
    if (!isDrawerVisible) return
    const fromRect = wideMorphOriginRef.current
    if (!fromRect) return
    wideMorphOriginRef.current = null
    animateFlipMorph(drawerAsideRef.current, fromRect, {
      anchor: 'top-right',
      duration: MOTION_DURATION.base,
      easing: MOTION_EASING.continuity,
      baseOffset: drawerMoved ? drawerOffset : undefined,
      skipWhenReduced: true
    })
  }, [wideMode, isDrawerVisible, drawerMoved, drawerOffset.x, drawerOffset.y])

  const clearPillMorphOrigin = useCallback(() => {
    setPillMorphOrigin(null)
  }, [])

  useEffect(() => {
    onPillStateChange?.({
      status: floatingStatus,
      title: floatingTitle,
      detail: floatingDetail,
      pendingProposalCount: pendingProposals.length,
      canStop: Boolean(activeRunId)
    })
  }, [
    activeRunId,
    floatingDetail,
    floatingStatus,
    floatingTitle,
    onPillStateChange,
    pendingProposals.length
  ])

  useEffect(() => {
    if (!externalControlsRef) return
    externalControlsRef.current = {
      stop: () => {
        void handleStop()
      }
    }
    return () => {
      externalControlsRef.current = null
    }
  }, [externalControlsRef, handleStop])

  if (!open && !floating) return null

  const renderDrawerPane = standalone ? open : isDrawerVisible

  return (
    <>
      {!standalone && floating && (
        <AgentFloatingPill
          status={floatingStatus}
          title={floatingTitle}
          detail={floatingDetail}
          pendingProposalCount={pendingProposals.length}
          zIndex={drawerZ}
          morphFromRect={pillMorphOrigin}
          onMorphConsumed={clearPillMorphOrigin}
          onBringToFront={bringDrawerToFront}
          onExpand={(originRect) => {
            drawerMorphOriginRef.current = originRect ?? null
            onToggleFloating?.(false)
          }}
          onClose={onClose}
          onStop={activeRunId ? handleStop : undefined}
        />
      )}

      {renderDrawerPane && (
        <aside
        ref={drawerAsideRef}
        className={`agent-drawer ${wideMode ? 'is-wide' : ''}`}
        aria-label="追番喵 AI 智能体"
        onPointerDownCapture={standalone ? undefined : bringDrawerToFront}
        style={
          standalone
            ? {
                position: 'relative',
                inset: 'auto',
                width: '100%',
                maxWidth: '100%',
                height: '100%',
                border: 'none',
                borderRadius: 0,
                boxShadow: 'none'
              }
            : {
                zIndex: drawerZ,
                transform: drawerMoved ? `translate(${drawerOffset.x}px, ${drawerOffset.y}px)` : undefined
              }
        }
      >
        <div
          className="agent-drawer-header"
          {...(standalone ? {} : drawerDragHandlers)}
          onMouseDown={standalone ? startNativeWindowDragFromEvent : undefined}
          title={
            standalone
              ? '按住空白处可拖到桌面任意位置或副屏，双击最大化'
              : '按住空白处可自由拖动 AI 助手窗口，双击归位'
          }
        >
          <div className="agent-drawer-title-row">
            {!standalone && <span className="agent-drag-grip" aria-hidden="true">⋮⋮</span>}
            <button
              type="button"
              className={`agent-icon-btn ${showSessions ? 'is-active' : ''}`}
              title="对话管理（搜索/置顶/归档/切换）"
              onClick={() => setShowSessions((v) => !v)}
            >
              ☰{wideMode ? ' 对话' : ''}
            </button>
            <div className="agent-session-heading" title={activeSession?.title ?? '新对话'}>
              <strong>{activeSession?.title ?? '追番喵智能体'}</strong>
              {activeSession && (
                <span className="agent-session-sub">
                  {activeSession.messageCount} 条 ·{' '}
                  {Math.round(
                    (activeSession.totalPromptTokens + activeSession.totalCompletionTokens) / 100
                  ) / 10}
                  k tok
                </span>
              )}
            </div>
          </div>

          <div className="agent-header-actions">
            <button
              type="button"
              className="agent-icon-btn"
              title="新建对话（使用默认模型）"
              disabled={Boolean(activeRunId)}
              onClick={() => {
                void handleCreateSession()
              }}
            >
              +{wideMode ? ' 新对话' : ''}
            </button>
            <button
              type="button"
              className="agent-icon-btn"
              title="管理长期口味与偏好记忆"
              onClick={() => {
                setConfigTab('memory')
                setConfigOpen(true)
              }}
            >
              <IconBrain size={13} />
              {wideMode ? ` 记忆${memoryCount > 0 ? `(${memoryCount})` : ''}` : memoryCount > 0 ? ` ${memoryCount}` : ''}
            </button>
            <button
              type="button"
              className="agent-icon-btn"
              title="模型接入、人设、自动审批、扩展(MCP)与技能配置"
              onClick={() => {
                setConfigTab('models')
                setConfigOpen(true)
              }}
            >
              <IconSliders size={13} />
              {wideMode ? ' 配置' : ''}
            </button>
            {!standalone && onPopOut && (
              <button
                type="button"
                className="agent-icon-btn"
                title="弹出为独立系统窗口，可拖出应用外或副屏"
                onClick={onPopOut}
              >
                独立窗口
              </button>
            )}
            {!standalone && drawerMoved && (
              <button
                type="button"
                className="agent-icon-btn"
                title="恢复停靠到窗口右侧默认位置"
                onClick={resetDrawerOffset}
              >
                归位
              </button>
            )}
            {!standalone && onToggleFloating && (
              <button
                type="button"
                className="agent-icon-btn"
                title="收起为悬浮球（后台保持运行并显示状态）"
                onClick={() => {
                  const el = drawerAsideRef.current
                  if (el) {
                    const r = el.getBoundingClientRect()
                    setPillMorphOrigin({ left: r.left, top: r.top, width: r.width, height: r.height })
                  }
                  onToggleFloating(true)
                }}
              >
                悬浮
              </button>
            )}
            {!standalone && (
              <button
                type="button"
                className="agent-icon-btn"
                title={wideMode ? '收窄为侧边抽屉' : '展开为宽屏工作台'}
                onClick={() => {
                  wideMorphOriginRef.current = measureRect(drawerAsideRef.current)
                  setWideMode((v) => !v)
                }}
              >
                {wideMode ? '◧' : '◨'}
              </button>
            )}
            {!standalone && (
              <button type="button" className="agent-icon-btn" title="关闭窗口 (Ctrl+J)" onClick={onClose}>
                ✕
              </button>
            )}
          </div>
        </div>

        {/* 二级工具条：对话人设、长对话前文摘要与导出 */}
        <div className="agent-subbar">
          <div className="agent-subbar-left">
            {activeSession && (
              <>
                <StudioSelect
                  className="agent-compact-select"
                  value={activeSession.personaId}
                  options={personaOptions}
                  triggerLabel={`人设：${personaLabelMap[activeSession.personaId] ?? activeSession.personaId}`}
                  ariaLabel="当前对话人设风格"
                  title="当前对话人设风格"
                  placement="bottom"
                  zIndex={drawerZ + 25}
                  minMenuWidth={200}
                  maxMenuWidth={260}
                  onChange={async (nextPersona) => {
                    const updated = await studioApi.agentUpdateSession({
                      sessionId: activeSession.id,
                      personaId: nextPersona
                    })
                    setSessions((prev) => prev.map((s) => (s.id === updated.id ? updated : s)))
                    refreshSessions(false)
                  }}
                  footerAction={{
                    label: '+ 新建或管理人设',
                    onClick: () => {
                      setConfigTab('policy')
                      setConfigOpen(true)
                    }
                  }}
                />
                {(() => {
                  const curPersona = personas.find((p) => p.id === activeSession.personaId)
                  if (curPersona?.mode !== 'pure_roleplay') return null
                  return (
                    <span
                      className="agent-tag-pill"
                      title={
                        curPersona.allowLibraryRead
                          ? '纯角色陪伴模式（已授权只读藏品库，仍禁止写库与改设置）'
                          : '纯角色陪伴模式（默认仅保留记忆与沉浸对话，不查改藏品库）'
                      }
                    >
                      {curPersona.allowLibraryRead ? '纯扮演 · 可读库' : '纯扮演'}
                    </span>
                  )
                })()}
              </>
            )}
            <button
              type="button"
              className={`agent-mini-pill ${activeSession?.rollingSummary ? 'is-highlight' : ''}`}
              title="查看或编辑本对话的前文摘要"
              onClick={() => setShowSummaryBox((v) => !v)}
            >
              <IconSummary size={12} />{' '}
              {wideMode
                ? activeSession?.rollingSummary
                  ? '已生成摘要'
                  : '前文摘要'
                : activeSession?.rollingSummary
                  ? '有摘要'
                  : '摘要'}
            </button>
          </div>

          <div className="agent-subbar-right">
            <button
              type="button"
              className="agent-mini-btn"
              disabled={!activeSessionId}
              title="查看当前对话的工具调用、耗时和异常"
              onClick={() => setTrajectoryOpen(true)}
            >
              <IconActivity size={12} /> {wideMode ? '运行记录' : '记录'}
            </button>
            <button
              type="button"
              className="agent-mini-btn"
              disabled={compacting || Boolean(activeRunId) || visibleMessages.length < 4}
              title="把较早的聊天整理成一份简明摘要，既不断片又能省额度"
              onClick={handleCompactNow}
            >
              {compacting ? '整理中…' : wideMode ? '整理前文' : '整理'}
            </button>
            <button
              type="button"
              className="agent-mini-btn"
              disabled={visibleMessages.length === 0}
              title="导出当前对话为 Markdown"
              onClick={handleExportSession}
            >
              {wideMode ? '导出 MD' : '导出'}
            </button>
            <button
              type="button"
              className="agent-mini-btn"
              disabled={visibleMessages.length === 0 || Boolean(activeRunId)}
              onClick={handleClearSession}
            >
              清空
            </button>
          </div>
        </div>

        {showSummaryBox && (
          <div className="agent-summary-drawer">
            <div className="agent-summary-head">
              <strong>长对话前文摘要（对话变长时自动携带，可自由编辑）</strong>
              <button
                type="button"
                className="agent-link-btn"
                onClick={() => setShowSummaryBox(false)}
              >
                收起
              </button>
            </div>
            <textarea
              rows={4}
              value={summaryDraft}
              onChange={(e) => setSummaryDraft(e.target.value)}
              placeholder="对话变长后系统会自动生成滚动摘要，你也可以手动写入本对话的长期背景约束…"
            />
            <div className="agent-summary-actions">
              <button type="button" className="btn-primary agent-btn-xs" onClick={handleSaveSummaryManual}>
                保存摘要
              </button>
              <button
                type="button"
                className="btn-ghost agent-btn-xs"
                onClick={() => {
                  setSummaryDraft('')
                }}
              >
                清空文本
              </button>
            </div>
          </div>
        )}

        <div className="agent-drawer-body">
          {/* 左侧可折叠对话管理面板 */}
          {showSessions && (
            <div className="agent-sessions-pane">
              <div className="agent-sessions-search">
                <input
                  value={sessionSearch}
                  onChange={(e) => setSessionSearch(e.target.value)}
                  placeholder="搜标题或聊天内容…"
                />
                <label className="agent-archived-toggle">
                  <input
                    type="checkbox"
                    checked={showArchivedSessions}
                    onChange={(e) => setShowArchivedSessions(e.target.checked)}
                  />
                  <span>含归档</span>
                </label>
              </div>
              <div className="agent-sessions-list">
                {sessions.length === 0 ? (
                  <div className="agent-empty-hint">没有匹配的对话</div>
                ) : (
                  sessions.map((s) => (
                    <div
                      key={s.id}
                      className={`agent-session-item ${s.id === activeSessionId ? 'is-active' : ''}`}
                      onClick={() => {
                        if (activeRunId) return
                        setActiveSessionId(s.id)
                        if (!wideMode) setShowSessions(false)
                      }}
                    >
                      {renamingSessionId === s.id ? (
                        <div
                          className="agent-session-rename-row"
                          onClick={(e) => e.stopPropagation()}
                        >
                          <input
                            autoFocus
                            value={renameText}
                            onChange={(e) => setRenameText(e.target.value)}
                            onKeyDown={async (e) => {
                              if (e.nativeEvent.isComposing || e.keyCode === 229) return
                              if (e.key === 'Enter' && renameText.trim()) {
                                await studioApi.agentUpdateSession({
                                  sessionId: s.id,
                                  title: renameText.trim()
                                })
                                setRenamingSessionId(null)
                                refreshSessions(false)
                              } else if (e.key === 'Escape') {
                                setRenamingSessionId(null)
                              }
                            }}
                          />
                          <button
                            type="button"
                            className="agent-link-btn"
                            onClick={async () => {
                              if (renameText.trim()) {
                                await studioApi.agentUpdateSession({
                                  sessionId: s.id,
                                  title: renameText.trim()
                                })
                              }
                              setRenamingSessionId(null)
                              refreshSessions(false)
                            }}
                          >
                            存
                          </button>
                        </div>
                      ) : (
                        <>
                          <div className="agent-session-item-top">
                            <span className="agent-session-title">
                              {s.pinned ? (
                                <>
                                  <IconPin size={11} style={{ marginRight: 4 }} />
                                </>
                              ) : null}
                              {s.archived ? '[归档] ' : ''}
                              {s.title}
                            </span>
                          </div>
                          <div className="agent-session-item-meta">
                            {(() => {
                              const sessionTimeIso = s.updatedAt || s.createdAt
                              const sessionTimeLabel = formatAgentSessionTime(sessionTimeIso)
                              const sessionFullTime = formatAgentFullTimestamp(sessionTimeIso)
                              return (
                                <span
                                  className="agent-session-meta-text"
                                  title={sessionFullTime ? `最后活跃：${sessionFullTime}` : undefined}
                                >
                                  {s.messageCount} 条{sessionTimeLabel ? ` · ${sessionTimeLabel}` : ''}
                                </span>
                              )
                            })()}
                            <div
                              className="agent-session-item-ops"
                              onClick={(e) => e.stopPropagation()}
                            >
                              <button
                                type="button"
                                title={s.pinned ? '取消置顶' : '置顶'}
                                onClick={async () => {
                                  await studioApi.agentUpdateSession({
                                    sessionId: s.id,
                                    pinned: !s.pinned
                                  })
                                  refreshSessions(false)
                                }}
                              >
                                {s.pinned ? '取消置顶' : '置顶'}
                              </button>
                              <button
                                type="button"
                                title="重命名"
                                onClick={() => {
                                  setRenamingSessionId(s.id)
                                  setRenameText(s.title)
                                }}
                              >
                                改名
                              </button>
                              <button
                                type="button"
                                title={s.archived ? '取消归档' : '归档'}
                                onClick={async () => {
                                  await studioApi.agentUpdateSession({
                                    sessionId: s.id,
                                    archived: !s.archived
                                  })
                                  refreshSessions(false)
                                }}
                              >
                                {s.archived ? '恢复' : '归档'}
                              </button>
                              <button
                                type="button"
                                className="is-danger"
                                title="删除"
                                onClick={() => handleDeleteSession(s)}
                              >
                                删
                              </button>
                            </div>
                          </div>
                        </>
                      )}
                    </div>
                  ))
                )}
              </div>
            </div>
          )}

          {/* 主对话流 */}
          <div className="agent-main-pane">
            {profiles.length === 0 && (
              <div className="agent-onboarding-banner">
                <div>
                  <strong>先接入你的大模型即可开聊</strong>
                  <p>
                    支持 DeepSeek、硅基流动、阿里百炼、智谱、Kimi、Gemini、OpenAI 及本地 Ollama（免费免密钥）。密钥仅加密保存在你的电脑本地，不会上传。
                  </p>
                </div>
                <button
                  type="button"
                  className="btn-primary agent-btn-sm"
                  onClick={() => {
                    setConfigTab('models')
                    setConfigOpen(true)
                  }}
                >
                  立即 30 秒配置
                </button>
              </div>
            )}

            <div className="agent-feed-wrap">
              <div
                className="agent-feed"
                ref={feedRef}
                onScroll={handleFeedScroll}
                onWheel={handleFeedWheel}
              >
              {(() => {
                const curPersonaId = activeSession?.personaId ?? policy?.personaId ?? 'curator'
                const currentPersonaObj = personas.find((p) => p.id === curPersonaId) ?? null
                const isCurrentPureRoleplay = currentPersonaObj?.mode === 'pure_roleplay'
                if (visibleMessages.length === 0 && !activeRunId) {
                  const activePersonaObj = currentPersonaObj
                  const activeMode: AgentPersonaMode = activePersonaObj?.mode ?? 'assistant_roleplay'
                  const { items: starterList } = resolveStarterPrompts(activeMode, policy)
                  const isPureRoleplay = activeMode === 'pure_roleplay'
                  const heroTitle = activePersonaObj
                    ? activePersonaObj.name
                    : '追番喵私人智能体'
                  const heroSubtitle = activePersonaObj
                    ? activePersonaObj.summary?.trim() ||
                      (isPureRoleplay
                        ? '纯角色陪伴模式 · 随时开始对话'
                        : '带人设的藏品库助手 · 查库整理、推荐复盘，改动均先预览确认且可撤销。')
                    : '查库整理不剧透、批量补全封面与角色档案、导入清单自动去重——所有改动均先预览确认且可撤销。'

                  return (
                    <div className="agent-empty-stage">
                      <div className="agent-empty-hero">
                        <div className="agent-hero-emblem" aria-hidden="true">
                          {activePersonaObj?.avatarUrl ? (
                            <CoverImage
                              coverUrl={activePersonaObj.avatarUrl}
                              alt={activePersonaObj.name}
                              style={{
                                width: '100%',
                                height: '100%',
                                objectFit: 'cover',
                                objectPosition: 'top center',
                                borderRadius: 'inherit'
                              }}
                              fallback={<span style={{ fontWeight: 700 }}>{activePersonaObj.name.slice(0, 1)}</span>}
                            />
                          ) : activePersonaObj ? (
                            <span style={{ fontWeight: 700 }}>{activePersonaObj.name.slice(0, 1)}</span>
                          ) : (
                            <IconSpark size={18} />
                          )}
                        </div>
                        <div className="agent-hero-copy" style={{ flex: 1, minWidth: 0 }}>
                          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
                            <h4>{heroTitle}</h4>
                            <button
                              type="button"
                              className="agent-link-btn"
                              onClick={() => {
                                setConfigTab('policy')
                                setConfigOpen(true)
                              }}
                            >
                              自定义开场白
                            </button>
                          </div>
                          <p className="agent-muted">{heroSubtitle}</p>
                        </div>
                      </div>
                      {starterList.length === 0 ? (
                        <div className="agent-empty-hint">
                          当前模式尚未配置开场白，可点击右上角「自定义开场白」添加，或直接在下方输入消息开始对话。
                        </div>
                      ) : (
                        <div className="agent-starter-grid">
                          {starterList.map((sp, idx) => (
                            <button
                              key={`${sp.id}-${idx}`}
                              type="button"
                              className="agent-starter-card"
                              style={{ animationDelay: `${idx * 35}ms` }}
                              onClick={() => handleSend(sp.prompt, sp.slash ?? null)}
                            >
                              <span className="agent-starter-tag">{sp.tag}</span>
                              <strong>{sp.title}</strong>
                              <span>{sp.desc || sp.prompt}</span>
                            </button>
                          ))}
                        </div>
                      )}
                    </div>
                  )
                }
                return (
                <>
                  {(() => {
                    const renderProposalCard = (p: AgentProposal) => (
                      <AgentProposalCard
                        key={p.id}
                        proposal={p}
                        personas={personas}
                        onUpdated={(nextProp, domains) => {
                          setProposalsMap((prev) => ({ ...prev, [nextProp.id]: nextProp }))
                          handleProposalDomainsChanged(domains)
                        }}
                        onToast={onToast}
                      />
                    )

                    const renderVerifyJobBlock = (job: AgentVerifyJobSummary) => {
                      if (!activeSessionId) return null
                      const jobProps = timelineAnchors.proposalsByJob.get(job.id) ?? []
                      return (
                        <React.Fragment key={job.id}>
                          <AgentVerifyJobCard
                            sessionId={activeSessionId}
                            summary={job}
                            onChanged={() => refreshVerifyJobs(activeSessionId)}
                            onProposalCreated={(prop) => {
                              setProposalsMap((prev) => ({ ...prev, [prop.id]: prop }))
                              setProposalJobAnchors((prev) => ({ ...prev, [prop.id]: job.id }))
                            }}
                            onToast={onToast}
                          />
                          {jobProps.length > 0 && (
                            <div
                              style={{
                                display: 'flex',
                                flexDirection: 'column',
                                gap: 8,
                                padding: '4px 12px 6px'
                              }}
                            >
                              {jobProps.map(renderProposalCard)}
                            </div>
                          )}
                        </React.Fragment>
                      )
                    }

                    let lastDayKey: string | null = null

                    return (
                      <>
                        {visibleMessages.map((msg) => {
                          const pidList =
                            msg.proposalIds && msg.proposalIds.length > 0
                              ? msg.proposalIds
                              : msg.proposalId
                                ? [msg.proposalId]
                                : []
                          const msgProposals = pidList
                            .map((id) => proposalsMap[id])
                            .filter((p): p is AgentProposal => Boolean(p))
                          const msgImportJobs = timelineAnchors.importJobsAfterMsg.get(msg.id) ?? []
                          const msgJobs = timelineAnchors.jobsAfterMsg.get(msg.id) ?? []
                          const msgOrphanProps = timelineAnchors.proposalsAfterMsg.get(msg.id) ?? []
                          const dayKey = getLocalDayKey(msg.createdAt)
                          const showDateDivider = Boolean(dayKey && dayKey !== lastDayKey)
                          if (dayKey) lastDayKey = dayKey
                          const dateDividerLabel = showDateDivider
                            ? formatAgentDateDivider(msg.createdAt)
                            : ''

                          return (
                            <React.Fragment key={msg.id}>
                              {showDateDivider && dateDividerLabel && (
                                <div className="agent-date-divider" role="separator">
                                  <span>{dateDividerLabel}</span>
                                </div>
                              )}
                              <AgentMessageItem
                                message={msg}
                                proposal={msgProposals[0] ?? null}
                                proposals={msgProposals}
                                personas={personas}
                                activePersona={currentPersonaObj}
                                isLastAssistant={msg.id === lastAssistantId}
                                busy={Boolean(activeRunId)}
                                onProposalUpdated={(nextProp, domains) => {
                                  setProposalsMap((prev) => ({ ...prev, [nextProp.id]: nextProp }))
                                  handleProposalDomainsChanged(domains)
                                }}
                                onUndoSettings={(undo) => {
                                  onApplySettingsPatch(undo.revertPatch as Partial<DesktopSettings>)
                                  onToast('已恢复修改前的桌面设置')
                                }}
                                onDeleteMemory={async (id) => {
                                  await studioApi.agentDeleteMemory(id)
                                  refreshMetadata()
                                  onToast('已撤销该条记忆')
                                }}
                                onOpenMemoryTab={() => {
                                  setConfigTab('memory')
                                  setConfigOpen(true)
                                }}
                                onOpenWork={onOpenWork}
                                onQuickFix={handleQuickFix}
                                onRegenerate={handleRegenerateMessage}
                                onEditResend={handleEditResend}
                                onForkFrom={handleForkFromMessage}
                                onSwitchVersion={handleSwitchVersion}
                                onToast={onToast}
                              />

                              {activeSessionId && msgImportJobs.length > 0 && (
                                <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginTop: 4 }}>
                                  {msgImportJobs.map((ijob) => (
                                    <AgentImportJobCard
                                      key={ijob.id}
                                      sessionId={activeSessionId}
                                      job={ijob}
                                      onOpenPreview={(picked) => setPreviewImportJobId(picked.id)}
                                      onChanged={() => refreshVerifyJobs(activeSessionId)}
                                      onDomainsChanged={onDomainsChanged}
                                      onVerifyStarted={async () => {
                                        await refreshVerifyJobs(activeSessionId)
                                      }}
                                      onProposalCreated={(prop) => {
                                        setProposalsMap((prev) => ({ ...prev, [prop.id]: prop }))
                                      }}
                                      onToast={onToast}
                                    />
                                  ))}
                                </div>
                              )}

                              {msgJobs.length > 0 && (
                                <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginTop: 4 }}>
                                  {msgJobs.map(renderVerifyJobBlock)}
                                </div>
                              )}

                              {msgOrphanProps.length > 0 && (
                                <div
                                  style={{
                                    display: 'flex',
                                    flexDirection: 'column',
                                    gap: 8,
                                    padding: '4px 12px 6px'
                                  }}
                                >
                                  {msgOrphanProps.map(renderProposalCard)}
                                </div>
                              )}
                            </React.Fragment>
                          )
                        })}

                        {activeSessionId && timelineAnchors.trailingJobs.length > 0 && (
                          <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginTop: 8 }}>
                            {timelineAnchors.trailingJobs.map(renderVerifyJobBlock)}
                          </div>
                        )}

                        {activeSessionId && timelineAnchors.trailingImportJobs.length > 0 && (
                          <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginTop: 8 }}>
                            {timelineAnchors.trailingImportJobs.map((ijob) => (
                              <AgentImportJobCard
                                key={ijob.id}
                                sessionId={activeSessionId}
                                job={ijob}
                                onOpenPreview={(picked) => setPreviewImportJobId(picked.id)}
                                onChanged={() => refreshVerifyJobs(activeSessionId)}
                                onDomainsChanged={onDomainsChanged}
                                onVerifyStarted={async () => {
                                  await refreshVerifyJobs(activeSessionId)
                                }}
                                onProposalCreated={(prop) => {
                                  setProposalsMap((prev) => ({ ...prev, [prop.id]: prop }))
                                }}
                                onToast={onToast}
                              />
                            ))}
                          </div>
                        )}

                        {timelineAnchors.trailingProposals.length > 0 && (
                          <div style={{ display: 'flex', flexDirection: 'column', gap: 8, padding: '8px 12px' }}>
                            {timelineAnchors.trailingProposals.map(renderProposalCard)}
                          </div>
                        )}
                      </>
                    )
                  })()}

                  {activeRunId && (
                    <div
                      className={`agent-msg is-assistant is-streaming${
                        isCurrentPureRoleplay ? ' is-pure-roleplay' : ''
                      }`}
                    >
                      {isCurrentPureRoleplay && currentPersonaObj && (
                        <RoleplayAvatarHeader persona={currentPersonaObj} />
                      )}
                      <div className="agent-msg-bubble">
                        <div className="agent-stream-status">
                          <span className="agent-pulse-dot" />
                          <span>{streamingPendingTool ?? streamingStepText ?? '思考中…'}</span>
                        </div>
                        {streamingReasoning && (
                          <div className="agent-reasoning-body is-live">{streamingReasoning}</div>
                        )}
                        {streamingTraces.length > 0 && (
                          <div className="agent-trace-live-strip">
                            {streamingTraces.map((tr) => (
                              <span key={tr.id} className={`agent-ui-pill ${tr.ok ? '' : 'is-fail'}`}>
                                {tr.ok ? '✓' : '!'} {tr.label}（{tr.summary}）
                              </span>
                            ))}
                          </div>
                        )}
                        {streamingUiActions.length > 0 && (
                          <div className="agent-ui-action-strip">
                            {streamingUiActions.map((act, i) => (
                              <span key={i} className="agent-ui-pill">
                                <IconBolt size={12} /> {act.label}
                              </span>
                            ))}
                          </div>
                        )}
                        {streamingMemEvents.length > 0 && (
                          <div className="agent-ui-action-strip">
                            {streamingMemEvents.map((me, i) => (
                              <span key={i} className="agent-ui-pill">
                                <IconBrain size={12} /> 已记住：{me.content.slice(0, 22)}
                              </span>
                            ))}
                          </div>
                        )}
                        {streamingSettingsUndo && (
                          <div className="agent-ui-pill">
                            <IconSliders size={12} /> {streamingSettingsUndo.summary}
                          </div>
                        )}
                        {streamingContent && (
                          isCurrentPureRoleplay ? (
                            <SimpleMarkdown text={streamingContent} roleplayStyle />
                          ) : (
                            <div className="agent-stream-text">{streamingContent}</div>
                          )
                        )}
                      </div>
                    </div>
                  )}
                </>
                )
              })()}
              </div>
              {showScrollToBottom && (
                <button
                  type="button"
                  className={`agent-scroll-bottom-btn ${hasUnreadBelow ? 'has-unread' : ''}`}
                  title="回到对话底部查看最新消息"
                  onClick={() => scrollToBottom(true)}
                >
                  <span>{hasUnreadBelow ? '最新回复' : '回到底部'}</span>
                  <svg
                    width="12"
                    height="12"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    strokeWidth="2.3"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                    aria-hidden="true"
                  >
                    <polyline points="6 9 12 15 18 9" />
                  </svg>
                </button>
              )}
            </div>

            {/* 多提案一键批量审批总控条 / 整批撤销条 */}
            {pendingProposals.length >= 2 && (
              <div className="agent-batch-bar">
                <div className="agent-batch-bar-info">
                  <strong>待确认 {pendingProposals.length} 份方案</strong>
                  <span>共 {pendingTotalDiffs} 项改动</span>
                </div>
                <div className="agent-batch-bar-actions">
                  <button
                    type="button"
                    className="btn-primary agent-btn-sm"
                    disabled={batchBusy}
                    onClick={() => handleBatchCommitProposals(false)}
                  >
                    {batchBusy ? '正在审批…' : '全部确认执行'}
                  </button>
                  <button
                    type="button"
                    className="agent-mini-btn"
                    disabled={batchBusy}
                    title="仅执行可撤销的低风险方案，自动跳过含删除或合并的方案"
                    onClick={() => handleBatchCommitProposals(true)}
                  >
                    仅确认安全项
                  </button>
                  <button
                    type="button"
                    className="agent-mini-btn"
                    disabled={batchBusy}
                    onClick={handleBatchRejectProposals}
                  >
                    全部放弃
                  </button>
                </div>
              </div>
            )}
            {pendingProposals.length < 2 && lastBatchUndo && (
              <div className="agent-batch-bar is-undo">
                <div className="agent-batch-bar-info">
                  <span>{lastBatchUndo.summary}</span>
                </div>
                <div className="agent-batch-bar-actions">
                  <button
                    type="button"
                    className="agent-mini-btn"
                    disabled={batchBusy}
                    onClick={handleRevertLastBatch}
                  >
                    {batchBusy ? '撤销中…' : '↶ 撤销整批'}
                  </button>
                  <button
                    type="button"
                    className="agent-mini-btn"
                    onClick={() => setLastBatchUndo(null)}
                  >
                    知道了
                  </button>
                </div>
              </div>
            )}

            {/* 输入与上下文区 */}
            <div className="agent-composer">
              {isCrossProviderSwitch && activeSessionId && activeProfile && (
                <ProviderSwitchNotice
                  key={JSON.stringify([activeSessionId, activeProfile.id])}
                  profileName={activeProfile.name}
                  onCreateSession={() => {
                    void handleCreateSession(activeProfile.id, activeSession?.personaId ?? null)
                  }}
                />
              )}

              {(() => {
                const curPersonaId = activeSession?.personaId ?? policy?.personaId ?? 'curator'
                const curPersonaObj = personas.find((p) => p.id === curPersonaId) ?? null
                const hasHist =
                  Boolean(activeSession?.rollingSummary) ||
                  messages.some((m) => m?.sessionId === activeSessionId && m.role === 'user')
                const personaNoticeReason = getPersonaCacheNoticeReason({
                  activeSessionId,
                  personaHistoryLoaded: sessionPersona?.sessionId === activeSessionId,
                  hasModelHistory: hasHist,
                  lastUsedPersona: sessionPersona?.persona,
                  currentPersonaId: curPersonaId,
                  currentPersonaObj: curPersonaObj,
                  suppressedByPolicy: policy?.suppressPersonaCacheNotice
                })
                if (!personaNoticeReason || !activeSessionId) return null
                return (
                  <PersonaCacheSwitchNotice
                    key={JSON.stringify([
                      activeSessionId,
                      curPersonaId,
                      curPersonaObj?.mode ?? '',
                      curPersonaObj?.fingerprint ?? ''
                    ])}
                    reason={personaNoticeReason}
                    personaName={personaLabelMap[curPersonaId] ?? curPersonaId}
                    onCreateSession={() => {
                      void handleCreateSession(null, curPersonaId)
                    }}
                    onSuppressForever={() => {
                      if (!policy) return
                      const nextPol = { ...policy, suppressPersonaCacheNotice: true }
                      setPolicy(nextPol)
                      void studioApi.agentSavePolicy(nextPol).catch((err) => {
                        console.warn('[AgentDrawer] 保存不再提醒开关失败:', err)
                      })
                    }}
                  />
                )
              })()}

              {pendingImportFile && (
                <div className="agent-file-attach-card is-composer">
                  <div className="agent-file-attach-main">
                    <span className="agent-file-ext-badge">
                      {(pendingImportFile.card.fileExt ||
                        pendingImportFile.card.fileName.split('.').pop() ||
                        'FILE').toUpperCase()}
                    </span>
                    <div className="agent-file-attach-info">
                      <strong className="agent-file-attach-name" title={pendingImportFile.card.fileName}>
                        {pendingImportFile.card.fileName}
                      </strong>
                      <div className="agent-file-attach-meta">
                        <span>共 {pendingImportFile.card.totalRows} 行</span>
                        <span>· {pendingImportFile.card.headers.length} 列</span>
                        {pendingImportFile.card.availableSheets.length > 1 ? (
                          <select
                            value={pendingImportFile.card.sheetName}
                            disabled={pickingImportFile}
                            onChange={(e) => handleSwitchImportSheet(e.target.value)}
                            className="agent-file-sheet-select"
                          >
                            {pendingImportFile.card.availableSheets.map((s) => (
                              <option key={s} value={s}>
                                工作表：{s}
                              </option>
                            ))}
                          </select>
                        ) : pendingImportFile.card.sheetName ? (
                          <span>· 工作表「{pendingImportFile.card.sheetName}」</span>
                        ) : null}
                      </div>
                    </div>
                    <button
                      type="button"
                      className="agent-mini-btn"
                      onClick={() => setPendingImportFile(null)}
                      title="移除附加文件"
                    >
                      移除
                    </button>
                  </div>
                </div>
              )}

              {(contextChip?.workTitle || (filteredItems && filteredItems.length > 0)) && (
                <div className="agent-context-bar" style={{ flexWrap: 'wrap', gap: 8 }}>
                  {contextChip?.workTitle && (
                    <>
                      <label className="agent-context-chip">
                        <input
                          type="checkbox"
                          checked={attachContext}
                          onChange={(e) => setAttachContext(e.target.checked)}
                        />
                        <span>
                          当前关注：《{contextChip.workTitle}》
                          {contextChip.mediaFormat ? ` · ${contextChip.mediaFormat}` : ''}
                          {contextChip.progressPrimary != null
                            ? `（进度 ${contextChip.progressPrimary}${
                                contextChip.progressTotal ? `/${contextChip.progressTotal}` : ''
                              }${contextChip.progressUnit ? ` ${contextChip.progressUnit}` : ''}）`
                            : ''}
                        </span>
                      </label>
                      {attachContext && (
                        <label className="agent-spoiler-toggle">
                          <input
                            type="checkbox"
                            checked={antiSpoiler}
                            onChange={(e) => setAntiSpoiler(e.target.checked)}
                          />
                          <span>
                            <IconShield size={12} /> 防剧透锁
                          </span>
                        </label>
                      )}
                    </>
                  )}
                  {filteredItems && filteredItems.length > 0 && (
                    <label
                      className="agent-context-chip"
                      title="开启后将把你当前筛选出的藏品清单快照直接附带给助手，方便它直接批量整理、核实或筛选"
                    >
                      <input
                        type="checkbox"
                        checked={attachFilterSnapshot}
                        onChange={(e) => setAttachFilterSnapshot(e.target.checked)}
                      />
                      <span>使用当前筛选结果（{filteredItems.length} 部）</span>
                    </label>
                  )}
                </div>
              )}

              {slashMatches.length > 0 && (
                <div className="agent-slash-popup">
                  {slashMatches.map((cmd, idx) => (
                    <button
                      key={cmd.id}
                      type="button"
                      className={`agent-slash-item ${idx === slashIndex ? 'is-active' : ''}`}
                      onClick={() => {
                        setDraft(`${cmd.command} `)
                        setSlashIndex(0)
                      }}
                    >
                      <strong>{cmd.command}</strong>
                      <span>{cmd.label}</span>
                      <small>{cmd.description}</small>
                    </button>
                  ))}
                </div>
              )}

              <textarea
                className="agent-input"
                rows={3}
                value={draft}
                onChange={(e) => {
                  setDraft(e.target.value)
                  setSlashIndex(0)
                }}
                onCompositionStart={() => {
                  imeComposingRef.current = true
                }}
                onCompositionEnd={() => {
                  window.setTimeout(() => {
                    imeComposingRef.current = false
                  }, 30)
                }}
                onKeyDown={(e) => {
                  if (imeComposingRef.current || e.nativeEvent.isComposing || e.keyCode === 229) return
                  if (slashMatches.length > 0) {
                    if (e.key === 'ArrowDown') {
                      e.preventDefault()
                      setSlashIndex((i) => (i + 1) % slashMatches.length)
                      return
                    }
                    if (e.key === 'ArrowUp') {
                      e.preventDefault()
                      setSlashIndex((i) => (i - 1 + slashMatches.length) % slashMatches.length)
                      return
                    }
                    if (e.key === 'Tab' || (e.key === 'Enter' && !e.shiftKey)) {
                      e.preventDefault()
                      const picked = slashMatches[slashIndex] ?? slashMatches[0]
                      if (picked) setDraft(`${picked.command} `)
                      return
                    }
                  }
                  if (e.key === 'Enter' && !e.shiftKey) {
                    e.preventDefault()
                    handleSend()
                  }
                }}
                placeholder="输入问题，或输入 / 呼出快捷工作流（Enter 发送，Shift+Enter 换行）"
              />

              <div className="agent-composer-footer">
                <div className="agent-composer-left">
                  <StudioSelect
                    className="agent-profile-select"
                    value={selectedProfileId}
                    options={profileSelectOptions}
                    placeholder="未配置模型"
                    emptyText="尚未接入大模型档案"
                    triggerLabel={
                      activeProfile
                        ? wideMode
                          ? `${activeProfile.name} · ${activeProfile.model}`
                          : activeProfile.name
                        : '未配置模型'
                    }
                    ariaLabel="选择对话模型"
                    title={
                      activeProfile
                        ? `${activeProfile.name} (${activeProfile.model})`
                        : '点击接入大模型'
                    }
                    disabled={Boolean(activeRunId)}
                    placement="top"
                    zIndex={drawerZ + 25}
                    minMenuWidth={248}
                    maxMenuWidth={330}
                    onChange={(nextId) => {
                      setSelectedProfileId(nextId)
                      if (activeSessionId) {
                        setSessions((prev) =>
                          prev.map((s) => (s.id === activeSessionId ? { ...s, profileId: nextId } : s))
                        )
                        void studioApi
                          .agentUpdateSession({ sessionId: activeSessionId, profileId: nextId })
                          .catch((err) => {
                            console.warn('[AgentDrawer] 持久化会话模型失败:', err)
                            onToast('保存当前对话模型失败，请重试')
                          })
                      }
                    }}
                    footerAction={{
                      label: '+ 接入或管理模型',
                      onClick: () => {
                        setConfigTab('models')
                        setConfigOpen(true)
                      }
                    }}
                  />
                  <button
                    type="button"
                    className="agent-mini-btn"
                    title="输入 / 查看全部快捷指令"
                    onClick={() => setDraft('/')}
                  >
                    / 指令
                  </button>
                  <button
                    type="button"
                    className="agent-mini-btn"
                    title="上传表格或清单文件（支持 .md / .csv / .tsv / .json / .txt / .xlsx / .xls / .docx）"
                    disabled={pickingImportFile || Boolean(activeRunId)}
                    onClick={handlePickImportFile}
                  >
                    <IconUpload size={12} /> {pickingImportFile ? '解析中…' : '导入文件'}
                  </button>
                  <div className="agent-approval-pills" role="group" aria-label="提案审批模式">
                    <button
                      type="button"
                      className={`agent-approval-pill ${activeApprovalMode === 'balanced' ? 'is-active' : ''}`}
                      title="手动确认：写库先展示预览卡片，多提案支持一键批量确认"
                      onClick={() => handleSelectApprovalMode('balanced')}
                    >
                      手动
                    </button>
                    <button
                      type="button"
                      className={`agent-approval-pill ${activeApprovalMode === 'auto_safe' ? 'is-active' : ''}`}
                      title="安全自动：记账、空值补全、高置信绑定自动生效并可一键撤销；删除与合并仍强制确认"
                      onClick={() => handleSelectApprovalMode('auto_safe')}
                    >
                      安全自动
                    </button>
                    <button
                      type="button"
                      className={`agent-approval-pill ${activeApprovalMode === 'autopilot' ? 'is-active is-autopilot' : ''}`}
                      title="本会话临时托管：仅本会话放行所有可撤销非破坏性改动，切会话自动关闭"
                      onClick={() => handleSelectApprovalMode('autopilot')}
                    >
                      托管
                    </button>
                  </div>
                </div>

                {activeRunId ? (
                  <button type="button" className="btn-danger agent-btn-sm" onClick={handleStop}>
                    ■ 停止生成
                  </button>
                ) : (
                  <button
                    type="button"
                    className="btn-primary agent-btn-sm"
                    disabled={!draft.trim() && !pendingImportFile}
                    onClick={() => handleSend()}
                  >
                    发送 ↵
                  </button>
                )}
              </div>
            </div>
          </div>
        </div>
        </aside>
      )}

      <AgentConfigModal
        open={configOpen}
        initialTab={configTab}
        initialStarterMode={
          personas.find((p) => p.id === (activeSession?.personaId ?? policy?.personaId ?? 'curator'))
            ?.mode ?? 'assistant_roleplay'
        }
        onClose={() => setConfigOpen(false)}
        onChanged={() => {
          refreshMetadata()
          refreshSessions(false)
        }}
        onToast={onToast}
      />

      <AgentTrajectoryModal
        open={trajectoryOpen}
        sessionId={activeSessionId}
        sessionTitle={activeSession?.title ?? '当前对话'}
        onClose={() => setTrajectoryOpen(false)}
        onToast={onToast}
      />

      <AgentImportPreviewModal
        open={previewImportJobId !== null}
        sessionId={activeSessionId}
        job={importJobs.find((j) => j.id === previewImportJobId) ?? null}
        onClose={() => setPreviewImportJobId(null)}
        onChanged={() => refreshVerifyJobs(activeSessionId)}
        onDomainsChanged={onDomainsChanged}
        onVerifyStarted={async () => {
          await refreshVerifyJobs(activeSessionId)
        }}
        onProposalCreated={(prop) => {
          setProposalsMap((prev) => ({ ...prev, [prop.id]: prop }))
        }}
        onToast={onToast}
      />
    </>
  )
}
