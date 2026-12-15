import {useStudioWindow} from './hooks/useStudioWindow'
import { Folders, PersonalDesk, matchesRule, type Rule } from './components/PersonalDesk'
import { LayoutEditor } from './layout/LayoutEditor'
import { DeferredPane } from './components/DeferredPane'
import { lazy, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useAgentWindowState } from './hooks/useAgentWindowState'
import { createPortal } from 'react-dom'
import { listen } from '@tauri-apps/api/event'
import { getCurrentWindow } from '@tauri-apps/api/window'
import { setDefaultMediaBaseUrl, studioApi } from './api'
import appIconUrl from './assets/app-icon.png'
import {
  IconPanelRight,
  IconSearch,
  IconSliders,
  IconSpark,
  IconUser
} from './components/agent/AgentIcons'
import type { CommandPaletteTab } from './components/CommandPaletteModal'
import { CuratorSheet, formatProgressText } from './components/CuratorSheet'
import { FeedbackModal } from './components/FeedbackModal'
import { InspectorDrawer } from './components/InspectorDrawer'
import {
  LibraryMaintenanceModal,
  type MaintenanceSection
} from './components/LibraryMaintenanceModal'
import { LoadingSpinner } from './components/LoadingIndicator'
import { SettingsModal, type SettingsSection } from './components/SettingsModal'
import { useStudioDialog } from './components/StudioDialog'
import { StudioSidebar } from './components/StudioSidebar'
import { UserManualModal } from './components/UserManualModal'
import { deriveTitleAlignTopbarBadge } from './hooks/titleAlignLogic'
import { useSlidingIndicator } from './hooks/useSlidingIndicator'
import type { InspectorMorphOrigin } from './utils/continuityMotion'
import { useDesktopUpdater } from './hooks/useDesktopUpdater'
import { useTitleAlignTask } from './hooks/useTitleAlignTask'
import {
  DEFAULT_TAB_ORDER,
  WORKSPACE_TAB_DEFS,
  type ManualJumpTarget
} from './manualData'
import {
  CLOUD_SESSION_CHANGED_EVENT,
  emitCloudSessionChanged
} from './utils/cloudSessionEvent'
import {
  buildAgentFilterLabel,
  computeLibraryCounts,
  filterCuratorItems,
  hasExtraCuratorFilters,
  isFilmGroup,
  type CarrierFilter,
  type RatingFilter,
  type SmartFilter
} from './utils/curatorFilters'
import {
  DEFAULT_DESKTOP_SETTINGS,
  DESKTOP_SETTINGS_EVENT,
  normalizeDesktopSettings,
  persistLocalDesktopSettings
} from './utils/desktopSettings'
import { resolveEffectiveProgress } from './utils/bookProgress'
import {
  COMMAND_PALETTE_POPOUT_LABEL,
  QUICK_CAPTURE_POPOUT_LABEL,
  emitPopoutSync,
  focusPopoutIfOpenSafe,
  listenPopoutSync,
  openAgentPopout,
  openCommandPalettePopout,
  openQuickCapturePopout,
  openWorkEditorPopout
} from './utils/popout'
import {
  ACCENT_PRESETS, APPEARANCE_STORAGE_KEY, DEFAULT_APPEARANCE, STUDIO_THEMES, TAB_ORDER_STORAGE_KEY,
  THEME_STORAGE_KEY, hexToRgba, loadInitialAppearance, loadInitialDesktopSettings, type CustomAppearance
} from './utils/workspaceAppearance'
import { matchesShortcut } from './utils/shortcuts'
import { computeAutoProgressStatus } from './utils/taxonomy'
import type {
  ActiveCompanionInfo,
  AgentActiveContextChip,
  AgentUiActionCommand,
  CellPatch,
  CuratorItem,
  CuratorSubView,
  DesktopSettings,
  LegacyDiscovery,
  LocalPlaybackTicket,
  MediaCarrier,
  PublicCloudSessionInfo,
  StudioThemeId,
  TagManageItem,
  UniverseMode,
  VaultFileRow,
  VaultRootRow,
  WatchStatusItem,
  WorkspaceTab
} from './types'

interface OpenReviewTab {
  tabId: string
  itemKey: string
  title: string
}

interface UndoAction {
  message: string
  revertPatch: CellPatch
  guard?: { progress: number; status: string; title: string }
  watchRecordId?: number | null
}

const EMPTY_DISCOVERY: LegacyDiscovery = {
  defaultUserDataDir: '',
  pointerTargetDir: null,
  effectiveDataDir: '',
  databaseExists: false,
  animeCount: 0,
  bookCount: 0,
  gameCount: 0,
  audioCount: 0,
  characterCount: 0,
  coverFileCount: 0
}

const WELCOME_THEME_OPTIONS = STUDIO_THEMES.map((t) => ({
  id: t.id,
  shortName: t.shortName,
  name: t.name,
  swatchBg: t.swatchBg,
  swatchAccent: t.swatchAccent
}))

const AnalyticsYearbookTab = lazy(() => import('./components/AnalyticsYearbookTab').then(m => ({default:m.AnalyticsYearbookTab})))
const BroadcastCalendarTab = lazy(() => import('./components/BroadcastCalendarTab').then(m => ({default:m.BroadcastCalendarTab})))
const CompanionTab = lazy(() => import('./components/CompanionTab').then(m => ({default:m.CompanionTab})))
const IpUniverseTab = lazy(() => import('./components/IpUniverseTab').then(m => ({default:m.IpUniverseTab})))
const LocalPlayerTab = lazy(() => import('./components/LocalPlayerTab').then(m => ({default:m.LocalPlayerTab})))
const ReviewStudioTab = lazy(() => import('./components/ReviewStudioTab').then(m => ({default:m.ReviewStudioTab})))
const VaultAndSyncTab = lazy(() => import('./components/VaultAndSyncTab').then(m => ({default:m.VaultAndSyncTab})))

export function App() {
  useStudioWindow()
  const [studioDataDir, setStudioDataDir] = useState<string>('')
  const [mediaBaseUrl, setMediaBaseUrl] = useState<string>('')
  const [legacyDiscovery, setLegacyDiscovery] = useState<LegacyDiscovery>(EMPTY_DISCOVERY)
  const [items, setItems] = useState<CuratorItem[]>([])
  const [bootLoaded, setBootLoaded] = useState<boolean>(false)
  useEffect(() => {
    if (!bootLoaded) return
    let id = requestAnimationFrame(() => {
      id = requestAnimationFrame(() => { delete document.documentElement.dataset.startup })
    })
    return () => cancelAnimationFrame(id)
  }, [bootLoaded])
  const [cloudSession, setCloudSession] = useState<PublicCloudSessionInfo | null>(null)
  const [vaultActionRequest, setVaultActionRequest] = useState<{
    action: 'focus_account' | 'import_zip'
    seq: number
  } | null>(null)
  const openSyncAction = useCallback((action: 'focus_account' | 'import_zip') => {
    setActiveTab('vault')
    setVaultActionRequest((prev) => ({ action, seq: (prev?.seq ?? 0) + 1 }))
  }, [])
  const [vaultRoots, setVaultRoots] = useState<VaultRootRow[]>([])
  const [vaultRevision, setVaultRevision] = useState<number>(0)
  const [activeCompanion, setActiveCompanion] = useState<ActiveCompanionInfo | null>(null)
  const [bootError, setBootError] = useState<string | null>(null)
  const [legacyBannerDismissed, setLegacyBannerDismissed] = useState<boolean>(() => {
    try {
      return localStorage.getItem('animeow.studio.legacyBannerDismissed.v1') === '1'
    } catch {
      return false
    }
  })
  const [legacyImporting, setLegacyImporting] = useState<boolean>(false)

  const [desktopSettings, setDesktopSettings] = useState(loadInitialDesktopSettings)
  const [theme, setTheme] = useState<StudioThemeId>(() => desktopSettings.theme)
  const [appearance, setAppearance] = useState<CustomAppearance>(() => ({
    ...loadInitialAppearance(),
    accentHex: desktopSettings.accentHex,
    fontScale: desktopSettings.fontScale,
    wallpaperOpacity: desktopSettings.wallpaperOpacity
  }))
  const [settingsOpen, setSettingsOpen] = useState<boolean>(false)
  const [settingsSection, setSettingsSection] = useState<SettingsSection>('appearance')
  const desktopUpdater = useDesktopUpdater(desktopSettings.autoCheckUpdate)
  const openSettingsAt = useCallback((sec: SettingsSection = 'appearance') => {
    setSettingsSection(sec)
    setSettingsOpen(true)
  }, [])
  const [showSidebar, setShowSidebar] = useState<boolean>(true)
  const [inspectorByTab, setInspectorByTab] = useState<Record<string, boolean>>({})
  const [maintenanceOpen, setMaintenanceOpen] = useState<boolean>(false)
  const [maintenanceSection, setMaintenanceSection] =
    useState<MaintenanceSection>('duplicates')
  const maintenanceOpenRef = useRef<boolean>(false)
  const maintenanceSectionRef = useRef<MaintenanceSection>('duplicates')
  maintenanceOpenRef.current = maintenanceOpen
  maintenanceSectionRef.current = maintenanceSection
  const [maintenanceCharFocus, setMaintenanceCharFocus] = useState<{
    id: number | null
    seq: number
  }>({ id: null, seq: 0 })
  const openCharacterManage = useCallback((characterId?: number | null) => {
    setMaintenanceSection('characters_manage')
    setMaintenanceCharFocus((prev) => ({
      id: characterId ?? null,
      seq: prev.seq + 1
    }))
    setMaintenanceOpen(true)
  }, [])
  const [universeRevision, setUniverseRevision] = useState<number>(0)
  const [universeRequestedMode, setUniverseRequestedMode] = useState<{
    mode: UniverseMode
    focusNodeId?: string | null
    seq: number
  } | null>(null)
  const [manualOpen, setManualOpen] = useState<boolean>(false)
  const [feedbackOpen, setFeedbackOpen] = useState<boolean>(false)
  const [agentToast, setAgentToast] = useState<string | null>(null)
  const agentToastTimerRef = useRef<number | null>(null)
  const showAgentToast = useCallback((msg: string) => {
    setAgentToast(msg)
    if (agentToastTimerRef.current) window.clearTimeout(agentToastTimerRef.current)
    agentToastTimerRef.current = window.setTimeout(() => setAgentToast(null), 3200)
  }, [])
  const [isMaximized, setIsMaximized] = useState<boolean>(false)
  const desktopSettingsRef = useRef<DesktopSettings>(desktopSettings)
  desktopSettingsRef.current = desktopSettings

  const [activeTab, setActiveTab] = useState<string>('curator')
  const showInspector = Boolean(inspectorByTab[activeTab])
  const setShowInspector = useCallback(
    (next: boolean | ((prev: boolean) => boolean), targetTab?: string) => {
      const tabKey = targetTab ?? activeTab
      setInspectorByTab((prev) => {
        const current = Boolean(prev[tabKey])
        const resolved = typeof next === 'function' ? next(current) : next
        if (current === resolved) return prev
        return { ...prev, [tabKey]: resolved }
      })
    },
    [activeTab]
  )
  const [visitedTabs, setVisitedTabs] = useState<Set<string>>(() => new Set(['curator']))
  const [tabOrder, setTabOrder] = useState<WorkspaceTab[]>(() => desktopSettings.tabOrder)
  const [draggingTabId, setDraggingTabId] = useState<WorkspaceTab | null>(null)
  const [dragOverTabId, setDragOverTabId] = useState<WorkspaceTab | null>(null)
  const tabDragRef = useRef<{
    tabId: WorkspaceTab
    pointerId: number
    startX: number
    dragging: boolean
  } | null>(null)
  const suppressTabClickRef = useRef<boolean>(false)

  useEffect(() => {
    setVisitedTabs((prev) => {
      if (prev.has(activeTab)) return prev
      const next = new Set(prev)
      next.add(activeTab)
      return next
    })
  }, [activeTab])

  useEffect(() => {
    document.documentElement.setAttribute(
      'data-reduce-motion',
      desktopSettings.reduceMotion ? 'true' : 'false'
    )
  }, [desktopSettings.reduceMotion])

  const applyDesktopSettings = useCallback((next: DesktopSettings, syncDisk = true) => {
    setDesktopSettings(next)
    desktopSettingsRef.current = next
    setTheme(next.theme)
    setAppearance((prev) => ({
      ...prev,
      accentHex: next.accentHex,
      fontScale: next.fontScale,
      wallpaperOpacity: next.wallpaperOpacity
    }))
    setTabOrder(next.tabOrder)
    setCuratorSubView(next.defaultSubView)
    try {
      localStorage.setItem(THEME_STORAGE_KEY, next.theme)
      localStorage.setItem(TAB_ORDER_STORAGE_KEY, JSON.stringify(next.tabOrder))
      localStorage.setItem('animeow.studio.curatorView', next.defaultSubView)
    } catch {
      // ignore
    }
    persistLocalDesktopSettings(next)
    void emitPopoutSync({
      domain: 'appearance',
      theme: next.theme,
      fontScale: next.fontScale,
      accentHex: next.accentHex,
      reduceMotion: next.reduceMotion
    })
    if (syncDisk) {
      studioApi.setCloseToTray(next.closeToTray).catch((err) => {
        console.warn('[App] 同步托盘关闭策略失败:', err)
      })
      studioApi
        .saveDesktopSettings(next as unknown as Record<string, unknown>)
        .catch((err) => {
          console.warn('[App] 保存桌面端设置到磁盘失败:', err)
        })
    }
  }, [])

  const updateDesktopSettings = useCallback(
    (patch: Partial<DesktopSettings>) => {
      const next: DesktopSettings = { ...desktopSettingsRef.current, ...patch }
      applyDesktopSettings(next, true)
    },
    [applyDesktopSettings]
  )

  useEffect(() => {
    const onExternalSettings = (e: Event) => {
      const detail = (e as CustomEvent<DesktopSettings>).detail
      if (!detail || typeof detail !== 'object') return
      const cur = desktopSettingsRef.current
      if (
        cur.upscaleMode === detail.upscaleMode &&
        cur.cloudIncludeCovers === detail.cloudIncludeCovers &&
        cur.defaultRestoreStrategy === detail.defaultRestoreStrategy
      ) {
        return
      }
      const merged = normalizeDesktopSettings(detail as unknown as Record<string, unknown>, cur)
      desktopSettingsRef.current = merged
      setDesktopSettings(merged)
    }
    window.addEventListener(DESKTOP_SETTINGS_EVENT, onExternalSettings)
    return () => window.removeEventListener(DESKTOP_SETTINGS_EVENT, onExternalSettings)
  }, [])

  const persistTabOrder = useCallback(
    (nextOrder: WorkspaceTab[]) => {
      updateDesktopSettings({ tabOrder: nextOrder })
    },
    [updateDesktopSettings]
  )

  const resetTabOrder = useCallback(() => {
    persistTabOrder([...DEFAULT_TAB_ORDER])
  }, [persistTabOrder])

  const handleTabPointerDown = (e: React.PointerEvent<HTMLButtonElement>, tabId: WorkspaceTab) => {
    if (e.button !== 0) return
    e.stopPropagation()
    e.currentTarget.setPointerCapture(e.pointerId)
    tabDragRef.current = {
      tabId,
      pointerId: e.pointerId,
      startX: e.clientX,
      dragging: false
    }
  }

  const handleTabPointerMove = (e: React.PointerEvent<HTMLButtonElement>) => {
    const st = tabDragRef.current
    if (!st || st.pointerId !== e.pointerId) return
    if (!st.dragging && Math.abs(e.clientX - st.startX) >= 6) {
      st.dragging = true
      setDraggingTabId(st.tabId)
    }
    if (!st.dragging) return
    const el = document.elementFromPoint(e.clientX, e.clientY) as HTMLElement | null
    const targetBtn = el?.closest<HTMLElement>('[data-workspace-tab-id]')
    const targetId = targetBtn?.dataset.workspaceTabId as WorkspaceTab | undefined
    if (targetId && targetId !== st.tabId) {
      setDragOverTabId(targetId)
      setTabOrder((prev) => {
        const fromIdx = prev.indexOf(st.tabId)
        const toIdx = prev.indexOf(targetId)
        if (fromIdx === -1 || toIdx === -1 || fromIdx === toIdx) return prev
        const next = [...prev]
        const [moved] = next.splice(fromIdx, 1)
        next.splice(toIdx, 0, moved)
        try {
          localStorage.setItem(TAB_ORDER_STORAGE_KEY, JSON.stringify(next))
        } catch {
          // ignore
        }
        const updatedSettings: DesktopSettings = { ...desktopSettingsRef.current, tabOrder: next }
        setDesktopSettings(updatedSettings)
        desktopSettingsRef.current = updatedSettings
        persistLocalDesktopSettings(updatedSettings)
        studioApi
          .saveDesktopSettings(updatedSettings as unknown as Record<string, unknown>)
          .catch(() => {})
        return next
      })
    } else {
      setDragOverTabId(null)
    }
  }

  const handleTabPointerEnd = (e: React.PointerEvent<HTMLButtonElement>) => {
    const st = tabDragRef.current
    if (!st || st.pointerId !== e.pointerId) return
    if (st.dragging) {
      suppressTabClickRef.current = true
      window.setTimeout(() => {
        suppressTabClickRef.current = false
      }, 60)
    }
    tabDragRef.current = null
    setDraggingTabId(null)
    setDragOverTabId(null)
  }
  const [curatorSubView, setCuratorSubView] = useState<CuratorSubView>(
    () => desktopSettings.defaultSubView
  )
  const handleCuratorSubViewChange = useCallback(
    (view: CuratorSubView) => {
      if(desktopSettingsRef.current.defaultSubView===view)return
      // A library view change needs no theme broadcast or tray reconfiguration.
      const next={...desktopSettingsRef.current,defaultSubView:view}
      desktopSettingsRef.current=next
      setDesktopSettings(next)
      setCuratorSubView(view)
      persistLocalDesktopSettings(next)
      try{localStorage.setItem('animeow.studio.curatorView',view)}
      catch(err){console.warn('[App] 无法缓存收藏视图',err)}
      void studioApi.saveDesktopSettings(next as unknown as Record<string,unknown>)
        .catch(err=>console.warn('[App] 无法保存收藏视图',err))
    },
    []
  )
  const [reviewTabs, setReviewTabs] = useState<OpenReviewTab[]>([])

  const [carrierFilter, setCarrierFilter] = useState<CarrierFilter>('all')
  const [smartFilter, setSmartFilter] = useState<SmartFilter>('none')
  const [seriesFilter, setSeriesFilter] = useState<string | null>(null)
  const [statusFilter, setStatusFilter] = useState<string>('all')
  const [tagFilter, setTagFilter] = useState<string>('all')
  const [ratingFilter, setRatingFilter] = useState<RatingFilter>('all')
  const [searchQuery, setSearchQuery] = useState<string>('')
  const [selectedKey, setSelectedKey] = useState<string | null>(null)
  const [watchStatuses, setWatchStatuses] = useState<WatchStatusItem[]>([])
  const [tagMetaList, setTagMetaList] = useState<TagManageItem[]>([])

  const openWorkEditorWindow = useCallback(
    (target: CuratorItem) => {
      void openWorkEditorPopout(target.kind, target.id, target.title).catch((err) => {
        showAgentToast(err instanceof Error ? err.message : '打开独立编辑窗口失败')
      })
    },
    [showAgentToast]
  )

  const selectedItemRef = useRef<CuratorItem | null>(null)
  const inspectorMorphOriginRef = useRef<InspectorMorphOrigin | null>(null)
  const agentContextSnapshotRef = useRef<{
    contextChip: AgentActiveContextChip | null
    filterLabel: string
    filteredWorkKeys: string[]
  }>({
    contextChip: null,
    filterLabel: '当前全部藏品',
    filteredWorkKeys: []
  })
  const agentUiActionHandlerRef = useRef<((cmd: AgentUiActionCommand) => void) | null>(null)

  const openCommandPalette = useCallback(
    (tab: CommandPaletteTab = 'local') => {
      if(tab==='online'||tab==='bangumi'){
        const carrier=isFilmGroup(carrierFilter)?'live_action':carrierFilter.startsWith('book')?'book':carrierFilter
        if(carrier==='book'||carrier==='anime'||carrier==='game'||carrier==='audio'||carrier==='live_action')tab=carrier
      }
      void focusPopoutIfOpenSafe(COMMAND_PALETTE_POPOUT_LABEL)
        .then((focused) => {
          if (focused) {
            void emitPopoutSync({ domain: 'popout-params', commandTab: tab })
            return
          }
          return openCommandPalettePopout(tab)
        })
        .catch((err) => {
          showAgentToast(err instanceof Error ? err.message : '打开独立检索窗口失败')
        })
    },
    [showAgentToast,carrierFilter]
  )

  const requestOpenQuickCapture = useCallback(() => {
    void focusPopoutIfOpenSafe(QUICK_CAPTURE_POPOUT_LABEL)
      .then((focused) => {
        if (focused) {
          const sel = selectedItemRef.current
          if (sel) {
            void emitPopoutSync({
              domain: 'popout-params',
              quickCaptureWork: { kind: sel.kind, id: sel.id }
            })
          }
          return
        }
        const sel = selectedItemRef.current
        return openQuickCapturePopout(sel ? { kind: sel.kind, id: sel.id } : null)
      })
      .catch((err) => {
        showAgentToast(err instanceof Error ? err.message : '打开灵感速记窗口失败')
      })
  }, [showAgentToast])

  const requestToggleAgent = useCallback(() => {
    void openAgentPopout().catch((err) => {
      showAgentToast(err instanceof Error ? err.message : '打开 AI 助手独立窗口失败')
    })
  }, [showAgentToast])

  const handleManualJump = useCallback(
    (target: ManualJumpTarget) => {
      if (target.type === 'tab') {
        setActiveTab(target.tab)
      } else if (target.type === 'universe') {
        if (target.mode) {
          setUniverseRequestedMode((prev) => ({
            mode: target.mode!,
            focusNodeId: null,
            seq: (prev?.seq ?? 0) + 1
          }))
        }
        setActiveTab('universe')
      } else if (target.type === 'palette') {
        openCommandPalette('bangumi')
      } else if (target.type === 'maintenance') {
        setMaintenanceSection(target.section ?? 'duplicates')
        setMaintenanceOpen(true)
      } else if (target.type === 'capture') {
        requestOpenQuickCapture()
      } else if (target.type === 'inspector') {
        setActiveTab('curator')
        setInspectorByTab((prev) => ({ ...prev, curator: true }))
      } else if (target.type === 'settings') {
        setSettingsOpen(true)
      } else if (target.type === 'agent') {
        requestToggleAgent()
      }
    },
    [openCommandPalette, requestOpenQuickCapture, requestToggleAgent]
  )

  const focusWorkInCanvas = useCallback((target: CuratorItem) => {
    const preferredMode: UniverseMode = target.seriesName
      ? 'ip'
      : target.kind === 'anime' || target.kind === 'book' || target.kind === 'live_action'
        ? 'characters'
        : 'seiyuu'
    setUniverseRequestedMode((prev) => ({
      mode: preferredMode,
      focusNodeId: `work:${target.kind}:${target.id}`,
      seq: (prev?.seq ?? 0) + 1
    }))
    setActiveTab('universe')
  }, [])

  const [playerTicket, setPlayerTicket] = useState<LocalPlaybackTicket | null>(null)
  const [playerBoundKey, setPlayerBoundKey] = useState<string | null>(null)
  const [onlineWatchAnimeId, setOnlineWatchAnimeId] = useState<number | null>(null)
  const [onlineSearchTitle, setOnlineSearchTitle] = useState<string | null>(null)
  const [playerPreferredMode, setPlayerPreferredMode] = useState<'online' | 'local'>('online')

  const [undoAction, setUndoAction] = useState<UndoAction | null>(null)
  const undoTimerRef = useRef<number | null>(null)
  const [watchRecordsRevision, setWatchRecordsRevision] = useState(0)
  const bumpWatchRecordsRevision = useCallback(() => {
    setWatchRecordsRevision((v) => v + 1)
  }, [])

  const tabStripRef = useRef<HTMLElement | null>(null)
  const tabIndicator = useSlidingIndicator(
    tabStripRef,
    '.workspace-tab.active',
    [activeTab, tabOrder, reviewTabs.length, showSidebar, draggingTabId],
    {
      axis: 'x',
      stretchOnMove: false,
      fixedHeight: 2.5,
      disabled: draggingTabId !== null
    }
  )
  const [tabOverflow, setTabOverflow] = useState<{ left: boolean; right: boolean }>({
    left: false,
    right: false
  })

  const syncTabOverflow = useCallback(() => {
    const el = tabStripRef.current
    if (!el) return
    const left = el.scrollLeft > 2
    const right = el.scrollLeft + el.clientWidth < el.scrollWidth - 2
    setTabOverflow((prev) =>
      prev.left === left && prev.right === right ? prev : { left, right }
    )
  }, [])

  useEffect(() => {
    const el = tabStripRef.current
    if (!el) return
    syncTabOverflow()
    const ro = new ResizeObserver(() => syncTabOverflow())
    ro.observe(el)
    window.addEventListener('resize', syncTabOverflow)
    return () => {
      ro.disconnect()
      window.removeEventListener('resize', syncTabOverflow)
    }
  }, [reviewTabs.length, syncTabOverflow])

  useEffect(() => {
    const el = tabStripRef.current
    if (!el) return
    const activeEl = el.querySelector('.workspace-tab.active') as HTMLElement | null
    activeEl?.scrollIntoView({ behavior: 'smooth', block: 'nearest', inline: 'nearest' })
    syncTabOverflow()
  }, [activeTab, reviewTabs.length, syncTabOverflow])

  const scrollTabsBy = (delta: number) => {
    tabStripRef.current?.scrollBy({ left: delta, behavior: 'smooth' })
  }

  // 一体化无边框窗口状态同步与拖拽支持
  const syncMaximizedState = useCallback(() => {
    try {
      getCurrentWindow()
        .isMaximized()
        .then(setIsMaximized)
        .catch(() => {})
    } catch {
      // 非 Tauri 浏览器预览环境忽略
    }
  }, [])

  useEffect(() => {
    syncMaximizedState()
    window.addEventListener('resize', syncMaximizedState)
    return () => window.removeEventListener('resize', syncMaximizedState)
  }, [syncMaximizedState])

  const handleDragMouseDown = useCallback(
    (e: React.MouseEvent<HTMLElement>) => {
      if (e.button !== 0) return
      const target = e.target as HTMLElement | null
      if (
        target?.closest(
          'button, input, select, textarea, a, .workspace-tab, .theme-popover, .vfd-readout'
        )
      ) {
        return
      }
      try {
        const win = getCurrentWindow()
        if (e.detail === 2) {
          win
            .toggleMaximize()
            .then(syncMaximizedState)
            .catch(() => {})
        } else {
          win.startDragging().catch(() => {})
        }
      } catch {
        // ignore
      }
    },
    [syncMaximizedState]
  )

  const handleWinMinimize = () => {
    try {
      getCurrentWindow().minimize().catch(() => {})
    } catch {
      // ignore
    }
  }

  const handleWinToggleMaximize = () => {
    try {
      getCurrentWindow()
        .toggleMaximize()
        .then(syncMaximizedState)
        .catch(() => {})
    } catch {
      // ignore
    }
  }

  const handleWinCloseToTray = () => {
    try {
      getCurrentWindow().close().catch(() => {})
    } catch {
      // ignore
    }
  }

  useEffect(() => {
    document.documentElement.setAttribute('data-theme', theme)
  }, [theme])

  useEffect(() => {
    try {
      localStorage.setItem(APPEARANCE_STORAGE_KEY, JSON.stringify(appearance))
    } catch {
      // ignore
    }
    const rootStyle = document.documentElement.style
    if (appearance.accentHex) {
      rootStyle.setProperty('--accent', appearance.accentHex)
      rootStyle.setProperty('--accent-soft', hexToRgba(appearance.accentHex, 0.14))
    } else {
      rootStyle.removeProperty('--accent')
      rootStyle.removeProperty('--accent-soft')
    }
    const baseFont =
      appearance.fontScale === 'compact'
        ? '11.5px'
        : appearance.fontScale === 'comfortable'
          ? '15px'
          : '13px'
    document.documentElement.setAttribute('data-font-scale', appearance.fontScale)
    rootStyle.setProperty('font-size', baseFont)
  }, [appearance])

  const dialog = useStudioDialog()

  const handleWallpaperPick = (file: File | null) => {
    if (!file) return
    if (file.size > 4 * 1024 * 1024) {
      void dialog.alert({
        title: '壁纸图片过大',
        message: '壁纸图片请控制在 4 MB 以内，以保证启动流畅。',
        tone: 'warning'
      })
      return
    }
    const reader = new FileReader()
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        setAppearance((prev) => ({ ...prev, wallpaperDataUrl: reader.result as string }))
      }
    }
    reader.readAsDataURL(file)
  }

  const refreshTaxonomy = useCallback(async () => {
    const [wsList, tmList] = await Promise.all([
      studioApi.listWatchStatuses().catch((err) => {
        console.warn('[App] 读取自定义状态列表失败:', err)
        return null
      }),
      studioApi.listTagsManage().catch((err) => {
        console.warn('[App] 读取标签管理列表失败:', err)
        return null
      })
    ])
    if (wsList) setWatchStatuses(wsList)
    if (tmList) setTagMetaList(tmList)
  }, [])

  const refreshAll = useCallback(async () => {
    try {
      const [boot, diskSettings] = await Promise.all([
        studioApi.bootstrap(),
        studioApi.getDesktopSettings().catch((err) => {
          console.warn('[App] 读取磁盘桌面设置失败，将回退本地缓存:', err)
          return null
        })
      ])
      setStudioDataDir(boot.studioDataDir)
      setMediaBaseUrl(boot.mediaBaseUrl)
      setDefaultMediaBaseUrl(boot.mediaBaseUrl)
      setLegacyDiscovery(boot.legacyDiscovery)
      setItems(boot.items)
      setVaultRoots(boot.vaultRoots)
      setActiveCompanion(boot.activeCompanion)
      setVaultRevision((v) => v + 1)
      bumpWatchRecordsRevision()
      setBootError(null)
      void refreshTaxonomy()
      if (diskSettings && Object.keys(diskSettings).length > 0) {
        const normalized = normalizeDesktopSettings(diskSettings, desktopSettingsRef.current)
        applyDesktopSettings(normalized, false)
      } else {
        studioApi
          .saveDesktopSettings(desktopSettingsRef.current as unknown as Record<string, unknown>)
          .catch((err) => {
            console.warn('[App] 初始化同步桌面设置到磁盘失败:', err)
          })
      }
    } catch (err) {
      setBootError(err instanceof Error ? err.message : String(err))
    } finally {
      setBootLoaded(true)
    }
  }, [applyDesktopSettings])

  useEffect(() => {
    refreshAll()
  }, [refreshAll])

  useEffect(() => {
    let cancelled = false
    studioApi
      .getCloudSession()
      .then((sess) => {
        if (!cancelled) setCloudSession(sess)
      })
      .catch((err) => {
        console.warn('[App] 读取云账号登录状态失败:', err)
      })
    const onSessionChanged = (e: Event) => {
      const detail = (e as CustomEvent<PublicCloudSessionInfo>).detail
      if (detail) setCloudSession(detail)
    }
    window.addEventListener(CLOUD_SESSION_CHANGED_EVENT, onSessionChanged)
    return () => {
      cancelled = true
      window.removeEventListener(CLOUD_SESSION_CHANGED_EVENT, onSessionChanged)
    }
  }, [])

  useEffect(() => {
    let disposed = false
    const subscription = listen<{ Ok: PublicCloudSessionInfo } | { Err: string }>(
      'studio://bangumi-oauth-result',
      ({ payload }) => {
        if (disposed) return
        if ('Err' in payload) {
          showAgentToast(`Bangumi 绑定未完成：${payload.Err}`)
          return
        }
        emitCloudSessionChanged(payload.Ok)
        showAgentToast(`Bangumi 账号已绑定：${payload.Ok.bangumi?.nickname || payload.Ok.bangumi?.username || '已连接'}`)
      },
      { target: 'main' }
    )
    void subscription.catch((err) => {
      console.warn('[App] 监听 Bangumi 授权结果失败:', err)
    })
    return () => {
      disposed = true
      void subscription.then((unlisten) => unlisten(), () => undefined)
    }
  }, [showAgentToast])

  const refreshItemsOnly = useCallback(async () => {
    const list = await studioApi.listCurator()
    setItems(list)
    void refreshTaxonomy()
  }, [refreshTaxonomy])

  const handleMaintenanceDataChanged = useCallback(async () => {
    await refreshItemsOnly()
    setUniverseRevision((v) => v + 1)
    void emitPopoutSync({ domain: 'items' }).catch((err) => {
      console.warn('[App] 通知独立窗口刷新数据失败:', err)
    })
  }, [refreshItemsOnly])

  const titleAlign = useTitleAlignTask({
    onLibraryDataChanged: handleMaintenanceDataChanged,
    onScanFinished: (summary) => {
      const isViewingTitleAlign =
        maintenanceOpenRef.current && maintenanceSectionRef.current === 'title_align'
      if (!isViewingTitleAlign && !summary.stopped) {
        showAgentToast(
          summary.actionable > 0
            ? `标题对齐拉取完成：发现 ${summary.actionable} 部可更新标题，点击顶栏「标题对齐」查看确认`
            : summary.message
        )
      }
    }
  })

  const closeMaintenanceModal = useCallback(() => {
    setMaintenanceOpen(false)
    const snap = titleAlign.getStatusSnapshot()
    if (snap.scanStatus === 'scanning') {
      showAgentToast(
        `标题对齐已在后台继续（已对比 ${snap.scanProgress.done}/${snap.scanProgress.total}），可随时从顶栏查看`
      )
    }
  }, [showAgentToast, titleAlign.getStatusSnapshot])

  // 监听来自独立弹出窗口（编辑窗 / AI 助手 / 速记 / 检索入库）的数据与外观同步事件
  useEffect(() => {
    let unlisten: (() => void) | null = null
    let cancelled = false
    void listenPopoutSync((payload) => {
      if (payload.domain === 'context' && payload.requestContext) {
        const snap = agentContextSnapshotRef.current
        void emitPopoutSync({
          domain: 'context',
          contextChip: snap.contextChip,
          filterLabel: snap.filterLabel,
          filteredWorkKeys: snap.filteredWorkKeys
        })
      }
      if(payload.deskCommand){
        const name=payload.deskCommand
        if(['calendar','player','yearbook','curator'].includes(name)){setActiveTab(name);setDesk(false)}
        if(name==='home'){setDesk(true);setActiveTab('curator')}
        if(name==='sync')setActiveTab('vault')
        if(name==='manual')setManualOpen(true)
        if(name==='trash'){setMaintenanceSection('trash');setMaintenanceOpen(true)}
        if(name==='reader'){setDesk(false);setCarrierFilter('book');setActiveTab('curator')}
        if(name==='layout')document.querySelector<HTMLButtonElement>('[data-open-layout]')?.click()
        if(name==='migrate'){
          setActiveTab('curator');setDesk(false)
          requestAnimationFrame(()=>document.querySelector<HTMLButtonElement>('[data-open-import]')?.click())
        }
        if(['settings','shortcuts','update'].includes(name)){
          setSettingsSection(name==='shortcuts'?'shortcuts':name==='update'?'storage':'appearance');setSettingsOpen(true)
        }
      }
      if (payload.domain === 'ui-action' && payload.uiAction) {
        agentUiActionHandlerRef.current?.(payload.uiAction)
      }
      if (payload.domain === 'items' || payload.domain === 'all') {
        void refreshItemsOnly()
        setVaultRevision((v) => v + 1)
        setUniverseRevision((v) => v + 1)
      }
      if (payload.selectWork) {
        setSelectedKey(`${payload.selectWork.kind}:${payload.selectWork.id}`)
        setActiveTab('curator')
        setShowInspector(true, 'curator')
      }
      if (payload.domain === 'appearance' || payload.domain === 'all') {
        const cur = desktopSettingsRef.current
        const next: DesktopSettings = {
          ...cur,
          theme: payload.theme ?? cur.theme,
          fontScale: payload.fontScale ?? cur.fontScale,
          accentHex: payload.accentHex !== undefined ? payload.accentHex : cur.accentHex,
          reduceMotion:
            payload.reduceMotion !== undefined ? payload.reduceMotion : cur.reduceMotion
        }
        applyDesktopSettings(next, false)
      }
    }).then((fn) => {
      if (cancelled) {
        fn()
      } else {
        unlisten = fn
      }
    })
    return () => {
      cancelled = true
      unlisten?.()
    }
  }, [applyDesktopSettings, refreshItemsOnly, setShowInspector])

  const agentWindowState = useAgentWindowState()

  const refreshCompanion = useCallback(async () => {
    const status = await studioApi.getCompanionStatus()
    setActiveCompanion((prev) => {
      if (prev && !status) {
        // 游戏刚刚退出并完成自动归档，刷新主库藏品时长
        refreshItemsOnly().catch((err) => {
          console.warn('[App] 游戏退出后刷新藏品列表失败:', err)
        })
      }
      return status
    })
  }, [refreshItemsOnly])

  useEffect(() => {
    if (!activeCompanion) return
    const timer = window.setInterval(() => {
      refreshCompanion().catch(() => {})
    }, 2500)
    return () => window.clearInterval(timer)
  }, [activeCompanion?.pid, refreshCompanion])

  const handleUpdateCell = useCallback(
    async (patch: CellPatch) => {
      const watchRecordId = await studioApi.updateCell(patch)
      if (watchRecordId != null || patch.recordWatchHistory) {
        bumpWatchRecordsRevision()
      }
      await refreshItemsOnly()
      await emitPopoutSync({ domain: 'items' })
    },
    [bumpWatchRecordsRevision, refreshItemsOnly]
  )

  const handleBatchStatus = useCallback(
    async (targets: [MediaCarrier, number][], status: string) => {
      await studioApi.batchStatus(targets, status)
      await refreshItemsOnly()
    },
    [refreshItemsOnly]
  )

  const handleBatchSeries = useCallback(
    async (targets: [MediaCarrier, number][], seriesName: string, seriesRole: string) => {
      await studioApi.batchSeries(targets, seriesName, seriesRole)
      await refreshItemsOnly()
    },
    [refreshItemsOnly]
  )

  const handleStepProgressWithUndo = useCallback(
    async (item: CuratorItem, deltaSign: 1 | -1) => {
      const revertPatch: CellPatch = {
        kind: item.kind,
        id: item.id,
        status: item.status,
        progressPrimary: item.progressPrimary
      }
      if (item.kind === 'anime' || item.kind === 'book' || item.kind === 'live_action') {
        revertPatch.watchStartDate = item.watchStartDate ?? ''
        revertPatch.watchFinishDate = item.watchFinishDate ?? ''
      }
      const nextPatch: CellPatch = {
        kind: item.kind,
        id: item.id
      }

      if (item.kind === 'book' && item.bookChapters != null) {
        revertPatch.bookChapters = item.bookChapters
        let nextCh = Math.max(0, item.bookChapters + deltaSign)
        if (item.progressTotal > 0) {
          nextCh = Math.min(nextCh, item.progressTotal)
        }
        if (nextCh === item.bookChapters) return
        nextPatch.bookChapters = nextCh
      } else if (item.kind === 'book' && item.bookVolumes != null) {
        revertPatch.bookVolumes = item.bookVolumes
        const nextVol = Math.max(0, item.bookVolumes + deltaSign)
        if (nextVol === item.bookVolumes) return
        nextPatch.bookVolumes = nextVol
      } else {
        const unit = item.kind === 'game' ? 30 : item.kind === 'audio' ? 300 : 1
        let nextVal = Math.max(0, item.progressPrimary + deltaSign * unit)
        if ((item.kind === 'anime' || item.kind === 'book' || item.kind === 'live_action' || item.kind === 'audio') && item.progressTotal > 0) {
          nextVal = Math.min(nextVal, item.progressTotal)
        }
        if (nextVal === item.progressPrimary) return
        nextPatch.progressPrimary = nextVal
        if ((item.kind === 'anime'||item.kind === 'live_action') && deltaSign === 1) {
          nextPatch.recordWatchHistory = true
        }
      }

      const video=item.kind==='anime'||item.kind==='live_action'
      const result=video?await studioApi.updateAnimeProgressGuarded(nextPatch,item.progressPrimary,item.status,item.title):null
      if(result&&!result.updated){showAgentToast('进度已变化，请刷新再试');return}
      const watchRecordId = result?result.watchRecordId:await studioApi.updateCell(nextPatch)
      if (watchRecordId != null) {
        bumpWatchRecordsRevision()
      }
      const list = await studioApi.listCurator()
      setItems(list)

      const updated = list.find((it) => it.kind === item.kind && it.id === item.id)
      if(!updated||video&&updated.progressPrimary!==nextPatch.progressPrimary)return
      const summary = formatProgressText(updated)

      if (undoTimerRef.current != null) {
        window.clearTimeout(undoTimerRef.current)
      }
      setUndoAction({
        message: `已更新《${item.title}》进度 → ${summary}`,
        revertPatch,
        guard:video?{progress:updated.progressPrimary,status:updated.status,title:item.title}:undefined,
        watchRecordId
      })
      undoTimerRef.current = window.setTimeout(() => {
        setUndoAction(null)
      }, 4500)
    },
    [bumpWatchRecordsRevision]
  )

  const handleUndoClick = async () => {
    if (!undoAction) return
    const patch = undoAction.revertPatch
    const recordIdToDelete = undoAction.watchRecordId
    setUndoAction(null)
    if (undoTimerRef.current != null) {
      window.clearTimeout(undoTimerRef.current)
    }
    if (undoAction.guard) {
      const res = await studioApi.updateAnimeProgressGuarded(
        patch,
        undoAction.guard.progress,
        undoAction.guard.status,
        undoAction.guard.title, recordIdToDelete
      )
      if (!res.updated) {
        showAgentToast('进度已变化，无法撤销本次记录')
        return
      }
      if (recordIdToDelete != null) bumpWatchRecordsRevision()
      await refreshItemsOnly()
    } else {
      await handleUpdateCell(patch)
    }
  }

  const handleSoftDeleteItem = useCallback(
    async (item: CuratorItem) => {
      await studioApi.softDeleteItem(item.kind, item.id)
      const itemKey = `${item.kind}:${item.id}`
      if (selectedKey === itemKey) {
        setSelectedKey(null)
        setShowInspector(false)
      }
      await refreshItemsOnly()
    },
    [refreshItemsOnly, selectedKey]
  )

  const handleSyncAnimeEpisodeWithUndo = useCallback(
    async (animeId: number, targetEpisode: number, automatic = false) => {
      const target = items.find((it) => (it.kind === 'anime' || it.kind === 'live_action') && it.id === animeId)
      if (!target) return
      const revertPatch: CellPatch = {
        kind: target.kind,
        id: animeId,
        status: target.status,
        progressPrimary: target.progressPrimary,
        watchStartDate: target.watchStartDate ?? '',
        watchFinishDate: target.watchFinishDate ?? ''
      }
      const boundedEp =
        target.progressTotal > 0 ? Math.min(targetEpisode, target.progressTotal) : targetEpisode
      const nextStatus = computeAutoProgressStatus(
        target.kind,
        target.status,
        target.progressTotal > 0 && boundedEp >= target.progressTotal
      )
      const patch = {
        kind: target.kind,
        id: animeId,
        status: nextStatus,
        progressPrimary: boundedEp,
        recordWatchHistory: true
      }
      let watchRecordId: number | null = null
      if (automatic && boundedEp !== target.progressPrimary + 1) return
      const res = await studioApi.updateAnimeProgressGuarded(patch, target.progressPrimary, target.status, target.title)
      if (!res.updated) return
      watchRecordId = res.watchRecordId
      if (watchRecordId != null) {
        bumpWatchRecordsRevision()
      }
      await refreshItemsOnly()
      if (undoTimerRef.current != null) {
        window.clearTimeout(undoTimerRef.current)
      }
      setUndoAction({
        message: `已同步《${target.title}》进度 → 第 ${boundedEp} 集（${nextStatus}）`,
        revertPatch,
        guard: { progress: boundedEp, status: nextStatus, title: target.title },
        watchRecordId
      })
      undoTimerRef.current = window.setTimeout(() => {
        setUndoAction(null)
      }, 5000)
    },
    [bumpWatchRecordsRevision, items, refreshItemsOnly]
  )

  const openReviewStudio = useCallback((item: CuratorItem) => {
    const itemKey = `${item.kind}:${item.id}`
    const tabId = `review:${itemKey}`
    setReviewTabs((prev) => {
      if (prev.some((t) => t.tabId === tabId)) return prev
      return [...prev, { tabId, itemKey, title: item.title }]
    })
    setSelectedKey(itemKey)
    setActiveTab(tabId)
  }, [])

  const closeReviewTab = (tabId: string) => {
    setReviewTabs((prev) => prev.filter((t) => t.tabId !== tabId))
    if (activeTab === tabId) {
      setActiveTab('curator')
    }
  }

  const handlePlayVaultFile = useCallback(
    async (file: VaultFileRow, boundItem: CuratorItem | null) => {
      const ticket = await studioApi.openLocalPlayer(
        file.filePath,
        file.subtitlePath,
        file.scriptPath
      )
      setPlayerTicket(ticket)
      setPlayerBoundKey(boundItem ? `${boundItem.kind}:${boundItem.id}` : null)
      setPlayerPreferredMode('local')
      setActiveTab('player')
    },
    []
  )

  const handleWatchAnimeOnline = useCallback((item: CuratorItem) => {
    if (item.kind !== 'anime' && item.kind !== 'live_action') return
    setOnlineWatchAnimeId(item.id)
    setPlayerPreferredMode('online')
    setActiveTab('player')
  }, [])

  const counts = useMemo(
    () => computeLibraryCounts(items, carrierFilter, watchStatuses, tagMetaList),
    [items, carrierFilter, watchStatuses, tagMetaList]
  )

  const [folder,setFolder]=useState<Rule|null>(null)
  const [desk,setDesk]=useState(()=>localStorage.getItem('studio.startDesk')==='yes')
  const filteredItems = useMemo(
    () =>
      filterCuratorItems(folder?items.filter(it=>matchesRule(it,folder)):items, {
        carrierFilter,
        smartFilter,
        seriesFilter,
        statusFilter,
        tagFilter,
        ratingFilter,
        searchQuery
      }),
    [
      items, folder,
      carrierFilter,
      smartFilter,
      seriesFilter,
      statusFilter,
      tagFilter,
      ratingFilter,
      searchQuery
    ]
  )

  const selectedItem = useMemo(
    () => items.find((it) => `${it.kind}:${it.id}` === selectedKey) ?? null,
    [items, selectedKey]
  )

  const animeItems = useMemo(() => items.filter((it) => it.kind === 'anime' || it.kind === 'live_action'), [items])
  const itemsRef = useRef<CuratorItem[]>(items)
  itemsRef.current = items

  const playerBoundItem = useMemo(
    () => items.find((it) => `${it.kind}:${it.id}` === playerBoundKey) ?? null,
    [items, playerBoundKey]
  )

  const currentThemeInfo = useMemo(
    () => STUDIO_THEMES.find((t) => t.id === theme) ?? STUDIO_THEMES[0],
    [theme]
  )

  // 全局键盘流：支持在「偏好设置 -> 快捷键」中自定义的全局组合键，以及画册内 J/K / [ / ] 浏览流
  useEffect(() => {
    const sc = desktopSettings.shortcuts
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.defaultPrevented||document.querySelector('.layout-panel,dialog[open]'))return
      if (matchesShortcut(e, sc.commandPalette)) {
        e.preventDefault()
        openCommandPalette('local')
        return
      }
      if (matchesShortcut(e, sc.toggleAgent)) {
        e.preventDefault()
        requestToggleAgent()
        return
      }
      if (matchesShortcut(e, sc.quickCapture)) {
        e.preventDefault()
        requestOpenQuickCapture()
        return
      }
      if (matchesShortcut(e, sc.toggleSidebar)) {
        e.preventDefault()
        setShowSidebar((v) => !v)
        return
      }
      if (matchesShortcut(e, sc.toggleInspector)) {
        e.preventDefault()
        setShowInspector((v) => !v)
        return
      }
      if (matchesShortcut(e, sc.settings)) {
        e.preventDefault()
        setSettingsOpen((v) => !v)
        return
      }
      if (matchesShortcut(e, sc.manual)) {
        e.preventDefault()
        setManualOpen((v) => !v)
        return
      }
      if (e.key === 'Escape') {
        if (manualOpen || maintenanceOpen || settingsOpen) {
          setManualOpen(false)
          if (maintenanceOpen) closeMaintenanceModal()
          setSettingsOpen(false)
        } else if (showInspector) {
          setShowInspector(false)
        }
        return
      }

      const tag = (e.target as HTMLElement | null)?.tagName
      if (
        tag === 'INPUT' ||
        tag === 'TEXTAREA' ||
        tag === 'SELECT' ||
        manualOpen ||
        maintenanceOpen ||
        settingsOpen
      ) {
        return
      }

      if (activeTab === 'curator' && filteredItems.length > 0) {
        if (e.key === 'j' || e.key === 'ArrowDown') {
          e.preventDefault()
          const idx = filteredItems.findIndex((it) => `${it.kind}:${it.id}` === selectedKey)
          const next = filteredItems[Math.min(filteredItems.length - 1, idx + 1)] ?? filteredItems[0]
          setSelectedKey(`${next.kind}:${next.id}`)
        } else if (e.key === 'k' || e.key === 'ArrowUp') {
          e.preventDefault()
          const idx = filteredItems.findIndex((it) => `${it.kind}:${it.id}` === selectedKey)
          const prev = filteredItems[Math.max(0, idx <= 0 ? 0 : idx - 1)]
          setSelectedKey(`${prev.kind}:${prev.id}`)
        } else if ((e.key === ']' || e.key === '=') && selectedItem) {
          e.preventDefault()
          handleStepProgressWithUndo(selectedItem, 1)
        } else if ((e.key === '[' || e.key === '-') && selectedItem) {
          e.preventDefault()
          handleStepProgressWithUndo(selectedItem, -1)
        } else if (e.key === 'Enter' && selectedItem) {
          e.preventDefault()
          openReviewStudio(selectedItem)
        }
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [
    activeTab,
    closeMaintenanceModal,
    desktopSettings.shortcuts,
    filteredItems,
    handleStepProgressWithUndo,
    maintenanceOpen,
    manualOpen,
    openCommandPalette,
    openReviewStudio,
    requestOpenQuickCapture,
    requestToggleAgent,
    selectedItem,
    selectedKey,
    settingsOpen,
    showInspector
  ])

  const workspaceTabMap = useMemo(
    () => new Map(WORKSPACE_TAB_DEFS.map((t) => [t.id, t])),
    []
  )

  selectedItemRef.current = selectedItem

  const agentContextChip = useMemo<AgentActiveContextChip>(() => {
    const sel = selectedKey ? items.find((i) => i.syncKey === selectedKey) ?? null : null
    const eff = sel ? resolveEffectiveProgress(sel) : null
    return {
      activeTab,
      activeSubView: activeTab === 'curator' ? curatorSubView : null,
      workKind: sel?.kind ?? null,
      workId: sel?.id ?? null,
      workTitle: sel?.title ?? null,
      workStatus: sel?.status ?? null,
      mediaFormat: sel?.mediaFormat ?? null,
      progressUnit: eff?.unit ?? null,
      progressPrimary: eff?.value ?? null,
      progressTotal: sel?.progressTotal ?? null,
      antiSpoilerEnabled: true
    }
  }, [activeTab, curatorSubView, items, selectedKey])

  const agentFilterLabel = useMemo(
    () =>
      buildAgentFilterLabel({
        carrierFilter,
        statusFilter,
        seriesFilter,
        tagFilter,
        searchQuery
      }),
    [carrierFilter, searchQuery, seriesFilter, statusFilter, tagFilter]
  )

  const filteredWorkKeys = useMemo(() => filteredItems.map((i) => i.syncKey), [filteredItems])

  useEffect(() => {
    agentContextSnapshotRef.current = {
      contextChip: agentContextChip,
      filterLabel: agentFilterLabel,
      filteredWorkKeys
    }
    void emitPopoutSync({
      domain: 'context',
      contextChip: agentContextChip,
      filterLabel: agentFilterLabel,
      filteredWorkKeys
    })
  }, [agentContextChip, agentFilterLabel, filteredWorkKeys])

  const handleAgentUiAction = useCallback(
    (cmd: AgentUiActionCommand) => {
      const p = cmd.payload ?? {}
      if (cmd.action === 'navigate') {
        const target = String(p.target ?? 'tab')
        if (target === 'settings') {
          const sec = (p.section as SettingsSection | undefined) ?? 'appearance'
          openSettingsAt(sec)
        } else if (target === 'manual') {
          setManualOpen(true)
        } else if (target === 'maintenance') {
          const rawSec = typeof p.section === 'string' ? p.section.trim() : ''
          const validSections: string[] = [
            'title_align',
            'duplicates',
            'series',
            'series_manage',
            'tags_manage',
            'characters_manage',
            'trash',
            'csv'
          ]
          const sec = validSections.includes(rawSec)
            ? (rawSec as MaintenanceSection)
            : 'duplicates'
          setMaintenanceSection(sec)
          setMaintenanceOpen(true)
        } else if (target === 'series_mgr') {
          setMaintenanceSection('series_manage')
          setMaintenanceOpen(true)
        } else if (target === 'tag_mgr') {
          setMaintenanceSection('tags_manage')
          setMaintenanceOpen(true)
        } else if (target === 'character_mgr') {
          setMaintenanceSection('characters_manage')
          setMaintenanceOpen(true)
        } else if (target === 'sync') {
          setActiveTab('vault')
        } else if (target === 'quick_capture') {
          requestOpenQuickCapture()
        } else {
          const tab = (p.tab as string | undefined) ?? 'curator'
          setActiveTab(tab)
          if (tab === 'curator' && typeof p.subView === 'string') {
            const sv = p.subView as CuratorSubView
            if (sv === 'table' || sv === 'kanban' || sv === 'shelf') {
              handleCuratorSubViewChange(sv)
            }
          }
        }
        showAgentToast(`AI 操作：${cmd.label}`)
      } else if (cmd.action === 'apply_filter') {
        setActiveTab('curator')
        if (p.clear) {
          setSearchQuery('')
          setCarrierFilter('all')
          setStatusFilter('all')
          setSeriesFilter(null)
          setTagFilter('all')
        } else {
          if (typeof p.keyword === 'string') setSearchQuery(p.keyword)
          if (typeof p.kind === 'string') setCarrierFilter(p.kind as CarrierFilter)
          if (typeof p.status === 'string') setStatusFilter(p.status)
          if (typeof p.series === 'string') setSeriesFilter(p.series)
          if (typeof p.tag === 'string') setTagFilter(p.tag)
        }
        if (typeof p.selectWorkId === 'number') {
          const found = items.find(
            (i) =>
              i.id === p.selectWorkId && (!p.selectWorkKind || i.kind === p.selectWorkKind)
          )
          if (found) {
            setSelectedKey(found.syncKey)
            if (p.openInspector !== false) {
              setShowInspector(true, 'curator')
            }
          }
        }
        showAgentToast(`AI 操作：${cmd.label}`)
      } else if (cmd.action === 'focus_canvas') {
        const rawMode = String(p.mode ?? 'ip')
        const mode: UniverseMode =
          rawMode === 'characters' ? 'characters' : rawMode === 'seiyuu' ? 'seiyuu' : 'ip'
        const nodeId = typeof p.nodeId === 'string' ? p.nodeId : null
        setUniverseRequestedMode((prev) => ({
          mode,
          focusNodeId: nodeId,
          seq: (prev?.seq ?? 0) + 1
        }))
        setUniverseRevision((v) => v + 1)
        setActiveTab('universe')
        showAgentToast(`AI 操作：${cmd.label}`)
      }
    },
    [
      handleCuratorSubViewChange,
      items,
      openSettingsAt,
      requestOpenQuickCapture,
      setShowInspector,
      showAgentToast
    ]
  )

  agentUiActionHandlerRef.current = handleAgentUiAction

  const handleCollapseSidebar = useCallback(() => setShowSidebar(false), [])
  const handleSelectCarrier = useCallback((key: CarrierFilter) => {
    setDesk(false);setFolder(null)
    setCarrierFilter(key)
    setSeriesFilter(null)
    setActiveTab('curator')
  }, [])
  const handleSelectStatus = useCallback((status: string) => {
    setDesk(false)
    setStatusFilter(status)
    setActiveTab('curator')
  }, [])
  const handleToggleSmartFilter = useCallback((key: SmartFilter) => {
    setSmartFilter((prev) => (prev === key ? 'none' : key))
    setActiveTab('curator')
  }, [])
  const handleResetSmartFilter = useCallback(() => setSmartFilter('none'), [])
  const handleToggleSeriesFilter = useCallback((sName: string) => {
    setSeriesFilter((prev) => (prev === sName ? null : sName))
    setCarrierFilter('all')
    setActiveTab('curator')
  }, [])
  const handleClearSeriesFilter = useCallback(() => setSeriesFilter(null), [])
  const handleOpenMaintenance = useCallback((section: MaintenanceSection) => {
    setMaintenanceSection(section)
    setMaintenanceOpen(true)
  }, [])
  const handleOpenManual = useCallback(() => setManualOpen(true), [])
  const handleOpenFeedback = useCallback(() => setFeedbackOpen(true), [])
  const handleOpenSettings = useCallback(() => setSettingsOpen(true), [])

  const handleSelectTheme = useCallback(
    (id: StudioThemeId) => updateDesktopSettings({ theme: id }),
    [updateDesktopSettings]
  )
  const handleOpenSyncLogin = useCallback(() => openSyncAction('focus_account'), [openSyncAction])
  const handleImportLocalBackup = useCallback(() => openSyncAction('import_zip'), [openSyncAction])
  const handleOpenDiscover = useCallback(() => setActiveTab('calendar'), [])
  const handleClearAllFilters = useCallback(() => {
    setFolder(null)
    setCarrierFilter(current => isFilmGroup(current) ? 'live_action' : current)
    setStatusFilter('all')
    setTagFilter('all')
    setRatingFilter('all')
    setSmartFilter('none')
    setSeriesFilter(null)
    setSearchQuery('')
  }, [])
  const handleSelectCuratorItem = useCallback(
    (item: CuratorItem, origin?: InspectorMorphOrigin | null) => {
      inspectorMorphOriginRef.current = origin ?? null
      setSelectedKey(`${item.kind}:${item.id}`)
      setShowInspector(true)
    },
    [setShowInspector]
  )
  const handleSelectWorkFromTab = useCallback(
    (kind: string, id: number) => {
      setSelectedKey(`${kind}:${id}`)
      setShowInspector(true)
    },
    [setShowInspector]
  )
  const handleCalendarOpenOnlinePlay = useCallback(
    (work: CuratorItem | null, titleFallback?: string) => {
      if (work) {
        setOnlineSearchTitle(null)
        handleWatchAnimeOnline(work)
      } else {
        setOnlineWatchAnimeId(null)
        setOnlineSearchTitle(titleFallback ?? null)
        setPlayerPreferredMode('online')
        setActiveTab('player')
      }
    },
    [handleWatchAnimeOnline]
  )
  const handleUniverseOpenReview = useCallback(
    (kind: string, id: number) => {
      const target = itemsRef.current.find((it) => it.kind === kind && it.id === id)
      if (target) openReviewStudio(target)
    },
    [openReviewStudio]
  )
  const handleUniverseOpenSeriesManage = useCallback(() => {
    setMaintenanceSection('series_manage')
    setMaintenanceOpen(true)
  }, [])
  const handleUniverseDataChanged = useCallback(async () => {
    await refreshItemsOnly()
    setUniverseRevision((v) => v + 1)
  }, [refreshItemsOnly])

  return (
    <div className={`studio-shell ${isMaximized ? 'is-maximized' : ''}`}>
      {/* 一体化双区主结构：左侧藏品筛选树，右侧顶栏可拖拽页签与主内容区 */}
      <div className="studio-workspace">
        <StudioSidebar
          personal={<Folders items={items} active={folder} home={desk&&activeTab==='curator'} openHome={()=>{setDesk(!(desk&&activeTab==='curator'));setActiveTab('curator')}}
            apply={rule=>{handleClearAllFilters();setCarrierFilter('all');setDesk(false);setFolder(rule);setActiveTab('curator')}}/>}
          showSidebar={showSidebar}
          hasBootstrapped={bootLoaded && !bootError}
          activeTab={activeTab}
          carrierFilter={carrierFilter}
          statusFilter={statusFilter}
          watchStatuses={watchStatuses}
          smartFilter={smartFilter}
          seriesFilter={seriesFilter}
          counts={counts}
          shortcuts={desktopSettings.shortcuts}
          feedbackOpen={feedbackOpen}
          settingsOpen={settingsOpen}
          onDragMouseDown={handleDragMouseDown}
          onCollapseSidebar={handleCollapseSidebar}
          onSelectCarrier={handleSelectCarrier}
          onSelectStatus={handleSelectStatus}
          onToggleSmartFilter={handleToggleSmartFilter}
          onResetSmartFilter={handleResetSmartFilter}
          onToggleSeriesFilter={handleToggleSeriesFilter}
          onClearSeriesFilter={handleClearSeriesFilter}
          onOpenMaintenance={handleOpenMaintenance}
          onOpenQuickCapture={requestOpenQuickCapture}
          onOpenManual={handleOpenManual}
          onOpenFeedback={handleOpenFeedback}
          onOpenSettings={handleOpenSettings}
        />

        <div className="studio-main-column">
          {/* 顶部可拖拽排序工作区页签 + 工具按钮 + 窗口控制 */}
          <header className="studio-topbar" onMouseDown={handleDragMouseDown}>
            <button
              className={`topbar-collapsed-brand ${showSidebar ? 'is-hidden' : 'is-visible'}`}
              onClick={() => setShowSidebar(true)}
              tabIndex={showSidebar ? -1 : 0}
              aria-hidden={showSidebar}
              title="展开侧边栏 (Ctrl+B)"
            >
              <img className="brand-app-icon is-sm" src={appIconUrl} alt="追番喵" />
              <span className="heading-font" style={{ fontWeight: 700, fontSize: '1.0385rem' }}>
                追番喵
              </span>
            </button>

            <div className="tab-strip-wrap">
              <nav
                ref={tabStripRef}
                className={`tab-strip ${tabIndicator.box ? 'has-sliding-indicator' : ''}`}
                onScroll={syncTabOverflow}
                onWheel={(e) => {
                  if (e.deltaY !== 0 && tabStripRef.current) {
                    tabStripRef.current.scrollLeft += e.deltaY
                  }
                }}
              >
                {tabOrder.map((tabId) => {
                  const def = workspaceTabMap.get(tabId)
                  if (!def) return null
                  const badgeText =
                    tabId === 'player' && playerTicket
                      ? '●'
                      : tabId === 'companion' && activeCompanion
                        ? `${Math.floor(activeCompanion.elapsedSeconds / 60)}m`
                        : null
                  const isDragging = draggingTabId === tabId
                  const isDragOver = dragOverTabId === tabId && draggingTabId !== tabId
                  return (
                    <button
                      key={tabId}
                      data-workspace-tab-id={tabId}
                      className={`workspace-tab ${activeTab === tabId ? 'active' : ''} ${isDragging ? 'is-dragging' : ''} ${isDragOver ? 'is-drag-over' : ''}`}
                      title={`${def.fullTitle} — ${def.hint}（按住可左右拖动调整顺序）`}
                      onPointerDown={(e) => handleTabPointerDown(e, tabId)}
                      onPointerMove={handleTabPointerMove}
                      onPointerUp={handleTabPointerEnd}
                      onPointerCancel={handleTabPointerEnd}
                      onClick={() => {
                        if (suppressTabClickRef.current) return
                        setActiveTab(tabId)
                      }}
                    >
                      <span>{def.label}</span>
                      {badgeText && (
                        <span
                          className="mono"
                          style={{
                            fontSize: '0.7692rem',
                            color: 'var(--accent)',
                            marginLeft: 3
                          }}
                        >
                          {badgeText}
                        </span>
                      )}
                    </button>
                  )
                })}

                {reviewTabs.map((rt) => (
                  <div
                    key={rt.tabId}
                    className={`workspace-tab ${activeTab === rt.tabId ? 'active' : ''}`}
                    onClick={() => setActiveTab(rt.tabId)}
                  >
                    <span className="heading-font">漫评 · {rt.title.slice(0, 8)}</span>
                    <span
                      className="tab-close"
                      onClick={(e) => {
                        e.stopPropagation()
                        closeReviewTab(rt.tabId)
                      }}
                      title="关闭此漫评标签页"
                    >
                      ×
                    </span>
                  </div>
                ))}
                {tabIndicator.box && (
                  <span
                    ref={tabIndicator.indicatorRef}
                    className="sliding-pill tab-strip-indicator"
                    aria-hidden="true"
                    style={{
                      width: tabIndicator.box.width,
                      height: tabIndicator.box.height,
                      transform: `translate3d(${tabIndicator.box.left}px, ${tabIndicator.box.top}px, 0)`
                    }}
                  />
                )}
              </nav>

              {(tabOverflow.left || tabOverflow.right) && (
                <div className="tab-scroll-nav">
                  <button
                    className="tab-scroll-btn"
                    disabled={!tabOverflow.left}
                    onClick={() => scrollTabsBy(-150)}
                    title="向左翻阅标签"
                  >
                    ‹
                  </button>
                  <button
                    className="tab-scroll-btn"
                    disabled={!tabOverflow.right}
                    onClick={() => scrollTabsBy(150)}
                    title="向右翻阅标签"
                  >
                    ›
                  </button>
                </div>
              )}
            </div>

            <div className="topbar-drag-spacer" />

            <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexShrink: 0 }}>
              {activeCompanion && (
                <div
                  className="vfd-readout"
                  title="点击进入进程无感伴侣"
                  style={{ cursor: 'pointer' }}
                  onClick={() => setActiveTab('companion')}
                >
                  <span>
                    ● {activeCompanion.workTitle.slice(0, 6)}{' '}
                    {Math.floor(activeCompanion.elapsedSeconds / 60)}m
                  </span>
                </div>
              )}

              {(() => {
                const titleAlignBadge = deriveTitleAlignTopbarBadge({
                  scanStatus: titleAlign.scanStatus,
                  scanMode: titleAlign.scanMode,
                  scanProgress: titleAlign.scanProgress,
                  previewRowCount: titleAlign.previewRows.length,
                  remainingCount: titleAlign.remainingCount,
                  actionableCount: titleAlign.counts.actionable,
                  failedCount: titleAlign.counts.failed,
                  modalOpen: maintenanceOpen,
                  isViewingTitleAlign: maintenanceSection === 'title_align'
                })
                if (!titleAlignBadge) return null
                return (
                  <button
                    className={`btn ${
                      titleAlignBadge.kind === 'ready'
                        ? 'btn-primary'
                        : titleAlignBadge.kind === 'scanning' ||
                            titleAlignBadge.kind === 'paused'
                          ? 'is-soft-active'
                          : ''
                    }`}
                    style={{
                      height: 26,
                      padding: '0 9px',
                      fontSize: '0.8846rem',
                      display: 'inline-flex',
                      alignItems: 'center',
                      gap: 5
                    }}
                    onClick={() => {
                      setMaintenanceSection('title_align')
                      setMaintenanceOpen(true)
                    }}
                    title={titleAlignBadge.title}
                  >
                    {titleAlignBadge.kind === 'scanning' && <LoadingSpinner size="sm" />}
                    <span>{titleAlignBadge.label}</span>
                  </button>
                )
              })()}

              {(desktopUpdater.state.status === 'available' ||
                desktopUpdater.state.status === 'downloading' ||
                desktopUpdater.state.status === 'verifying' ||
                desktopUpdater.state.status === 'ready') && (
                <button
                  className="btn btn-primary"
                  style={{ height: 26, padding: '0 9px', fontSize: '0.8846rem' }}
                  onClick={() => openSettingsAt('storage')}
                  title="点击查看更新详情并完成应用内更新"
                >
                  {desktopUpdater.state.status === 'ready'
                    ? '更新就绪 · 重启'
                    : desktopUpdater.state.status === 'downloading'
                      ? `更新下载中 ${desktopUpdater.state.percent !== null ? `${Math.round(desktopUpdater.state.percent)}%` : ''}`
                      : desktopUpdater.state.status === 'verifying'
                        ? '正在验签...'
                        : `新版本 v${desktopUpdater.state.targetVersion ?? ''}`}
                </button>
              )}

              <button
                className="btn topbar-icon-btn"
                onClick={() => openCommandPalette('local')}
                title={`全局检索与入库 (${desktopSettings.shortcuts.commandPalette})`}
                aria-label={`全局检索与入库 (${desktopSettings.shortcuts.commandPalette})`}
              >
                <IconSearch size={14} />
              </button>

              <button
                className={`btn ${
                  agentWindowState === 'open'
                    ? 'btn-primary'
                    : agentWindowState === 'floating'
                      ? 'is-soft-active'
                      : ''
                }`}
                onClick={requestToggleAgent}
                title={
                  agentWindowState === 'floating'
                    ? `AI 助手正在桌面悬浮球运行，点击展开独立窗口 (${desktopSettings.shortcuts.toggleAgent})`
                    : agentWindowState === 'open'
                      ? `AI 助手已在独立窗口打开，点击切换过去 (${desktopSettings.shortcuts.toggleAgent})`
                      : `以独立窗口打开追番喵 AI 助手 (${desktopSettings.shortcuts.toggleAgent})`
                }
              >
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
                  <IconSpark size={13} />
                  <span>{agentWindowState === 'floating' ? 'AI 悬浮中' : 'AI 助手'}</span>
                </span>
              </button>

              <LayoutEditor page={activeTab==='curator'&&desk?'home':activeTab} view={curatorSubView} category={carrierFilter} />
              <button
                className={`btn topbar-icon-btn ${showInspector ? 'btn-primary' : ''}`}
                onClick={() => setShowInspector((v) => !v)}
                title={`显示/隐藏右侧作品详情面板 (${desktopSettings.shortcuts.toggleInspector} / Esc)`}
                aria-label={`显示/隐藏右侧作品详情面板 (${desktopSettings.shortcuts.toggleInspector} / Esc)`}
              >
                <IconPanelRight size={14} />
              </button>

              <button
                className={`btn topbar-icon-btn ${settingsOpen ? 'btn-primary' : ''}`}
                onClick={() => setSettingsOpen(true)}
                title={`偏好设置：主题、快捷键、超分与同步 (${desktopSettings.shortcuts.settings}) · 当前主题：${currentThemeInfo.name}`}
                aria-label={`偏好设置 (${desktopSettings.shortcuts.settings})`}
              >
                <IconSliders size={14} />
              </button>

              {cloudSession?.loggedIn ? (
                <button
                  className={`btn topbar-account-btn is-logged-in ${activeTab === 'vault' ? 'is-soft-active' : ''}`}
                  onClick={() => openSyncAction('focus_account')}
                  title={`已登录追番喵账号（${cloudSession.username ?? `UID ${cloudSession.userId}`}），点击管理云同步与备份`}
                >
                  <span className="topbar-account-dot" aria-hidden="true" />
                  <IconUser size={13} />
                  <span className="topbar-account-name">
                    {cloudSession.username ?? `UID ${cloudSession.userId}`}
                  </span>
                </button>
              ) : (
                <button
                  className={`btn topbar-account-btn ${bootLoaded && items.length === 0 ? 'btn-primary' : ''}`}
                  onClick={() => openSyncAction('focus_account')}
                  title="登录追番喵账号，与手机端同步藏品与云备份"
                >
                  <IconUser size={13} />
                  <span>登录 / 同步</span>
                </button>
              )}
            </div>

            {/* 随主题一体化的原生窗口控制组 */}
            <div className="win-controls">
              <button
                className="win-ctrl-btn"
                onClick={handleWinMinimize}
                title="最小化"
              >
                —
              </button>
              <button
                className="win-ctrl-btn"
                onClick={handleWinToggleMaximize}
                title={isMaximized ? '向下还原' : '最大化'}
              >
                {isMaximized ? '❐' : '▢'}
              </button>
              <button
                className="win-ctrl-btn win-close"
                onClick={handleWinCloseToTray}
                title="关闭主窗口并退驻系统托盘守护"
              >
                ✕
              </button>
            </div>
          </header>

          {bootError && (
            <div style={{ padding: '8px 14px', background: 'var(--accent-soft)', color: 'var(--danger)' }}>
              追番喵初始化异常：{bootError}
            </div>
          )}

          {!bootError &&
            items.length === 0 &&
            legacyDiscovery?.databaseExists &&
            !legacyBannerDismissed && (
              <div
                style={{
                  padding: '8px 14px',
                  background: 'var(--accent-soft)',
                  borderBottom: '1px solid var(--border-subtle)',
                  display: 'flex',
                  alignItems: 'center',
                  gap: 10,
                  flexWrap: 'wrap',
                  fontSize: '0.9615rem'
                }}
              >
                <span style={{ fontWeight: 600, color: 'var(--text-primary)' }}>
                  检测到本机旧版追番喵数据（共{' '}
                  {legacyDiscovery.animeCount +
                    legacyDiscovery.bookCount +
                    legacyDiscovery.gameCount +
                    legacyDiscovery.audioCount}{' '}
                  部藏品），是否直接导入只读副本？（绝不修改旧版原数据）
                </span>
                <div style={{ display: 'inline-flex', gap: 6, marginLeft: 'auto' }}>
                  <button
                    className="btn btn-primary"
                    style={{ height: 26, fontSize: '0.8846rem' }}
                    disabled={legacyImporting}
                    onClick={async () => {
                      setLegacyImporting(true)
                      try {
                        await studioApi.importLegacyCopy()
                        await refreshAll()
                      } catch (err) {
                        void dialog.alert({
                          title: '旧版数据导入失败',
                          message: err instanceof Error ? err.message : String(err),
                          tone: 'warning'
                        })
                      } finally {
                        setLegacyImporting(false)
                      }
                    }}
                  >
                    {legacyImporting ? '正在导入...' : '一键导入旧版副本'}
                  </button>
                  <button
                    className="btn"
                    style={{ height: 26, fontSize: '0.8846rem' }}
                    onClick={() => setActiveTab('vault')}
                  >
                    登录云同步
                  </button>
                  <button
                    className="btn btn-ghost"
                    style={{ height: 26, fontSize: '0.8846rem' }}
                    onClick={() => {
                      setLegacyBannerDismissed(true)
                      try {
                        localStorage.setItem('animeow.studio.legacyBannerDismissed.v1', '1')
                      } catch {
                        // ignore
                      }
                    }}
                  >
                    稍后再说
                  </button>
                </div>
              </div>
            )}

          <div className="studio-content-row">
            <main className="studio-stage" style={{ position: 'relative' }}>
              {appearance.wallpaperDataUrl && (
                <div
                  aria-hidden="true"
                  style={{
                    position: 'absolute',
                    inset: 0,
                    backgroundImage: `url(${appearance.wallpaperDataUrl})`,
                    backgroundSize: 'cover',
                    backgroundPosition: 'center',
                    opacity: appearance.wallpaperOpacity,
                    pointerEvents: 'none',
                    zIndex: 0
                  }}
                />
              )}
              <div style={{ position: 'relative', zIndex: 1, height: '100%', display: 'flex', flexDirection: 'column', minHeight: 0 }}>
              {/* 保活工作区：首次访问后保持挂载，切换页签不重新加载、不打断看番播放与筛选状态 */}
              {visitedTabs.has('curator') && (
                <div data-initial-pane={visitedTabs.size === 1 && activeTab === 'curator' ? true : undefined} className={`workspace-pane ${activeTab === 'curator' ? 'is-active' : 'is-hidden'}`}>
                  {desk && <PersonalDesk items={items} pick={handleSelectCuratorItem} play={handleWatchAnimeOnline}
                    add={()=>openCommandPalette('online')} settings={handleOpenSettings} discover={handleOpenDiscover} close={()=>setDesk(false)}/>}
                  <div style={{display:desk?'none':'contents'}}>
                  <div className="desk-chips">
                    {folder&&<button onClick={()=>setFolder(null)}>{folder.name||'临时筛选'} ×</button>}
                    {searchQuery&&<button onClick={()=>setSearchQuery('')}>搜索 · {searchQuery} ×</button>}
                    {statusFilter!=='all'&&<button onClick={()=>setStatusFilter('all')}>{statusFilter} ×</button>}
                    {tagFilter!=='all'&&<button onClick={()=>setTagFilter('all')}>标签 · {tagFilter} ×</button>}
                    {ratingFilter!=='all'&&<button onClick={()=>setRatingFilter('all')}>评分筛选 ×</button>}
                    {smartFilter!=='none'&&<button onClick={handleResetSmartFilter}>智能筛选 ×</button>}
                  </div>
                  <CuratorSheet allWorks={items} refreshWorks={refreshItemsOnly}
                    items={filteredItems}
                    totalLibraryCount={items.length}
                    liveAction={carrierFilter === 'live_action' || isFilmGroup(carrierFilter)}
                    bootLoaded={bootLoaded}
                    theme={theme}
                    themes={WELCOME_THEME_OPTIONS}
                    loggedIn={Boolean(cloudSession?.loggedIn)}
                    accountName={cloudSession?.username ?? null}
                    onSelectTheme={handleSelectTheme}
                    onOpenSyncLogin={handleOpenSyncLogin}
                    onImportLocalBackup={handleImportLocalBackup}
                    onOpenDiscover={handleOpenDiscover}
                    mediaBaseUrl={mediaBaseUrl}
                    selectedKey={selectedKey}
                    subView={curatorSubView}
                    searchQuery={searchQuery}
                    onSearchQueryChange={setSearchQuery}
                    statusFilter={statusFilter}
                    watchStatuses={watchStatuses}
                    tagFilter={tagFilter}
                    onTagFilterChange={setTagFilter}
                    availableTags={counts.availableTags}
                    tagMetaMap={counts.tagMetaMap}
                    ratingFilter={ratingFilter}
                    onRatingFilterChange={setRatingFilter}
                    activeSeriesFilter={seriesFilter}
                    onClearSeriesFilter={handleClearSeriesFilter}
                    hasExtraFilters={isFilmGroup(carrierFilter) || hasExtraCuratorFilters({
                      smartFilter,
                      seriesFilter,
                      statusFilter,
                      tagFilter,
                      ratingFilter,
                      searchQuery
                    })}
                    onClearAllFilters={handleClearAllFilters}
                    onSubViewChange={handleCuratorSubViewChange}
                    onSelectItem={handleSelectCuratorItem}
                    onOpenEditor={openWorkEditorWindow}
                    onFocusInCanvas={focusWorkInCanvas}
                    onOpenReviewStudio={openReviewStudio}
                    onWatchAnimeOnline={handleWatchAnimeOnline}
                    onOpenCommandPalette={openCommandPalette}
                    onStepProgressWithUndo={handleStepProgressWithUndo}
                    onUpdateCell={handleUpdateCell}
                    onBatchStatus={handleBatchStatus}
                    onBatchSeries={handleBatchSeries}
                    onSoftDeleteItem={handleSoftDeleteItem}
                  />
                  </div>
                </div>
              )}

              {visitedTabs.has('calendar') && (
                <div className={`workspace-pane ${activeTab === 'calendar' ? 'is-active' : 'is-hidden'}`}>
                  <DeferredPane>
                  <BroadcastCalendarTab
                    items={items}
                    mediaBaseUrl={mediaBaseUrl}
                    onDataChanged={refreshItemsOnly}
                    onOpenOnlinePlay={handleCalendarOpenOnlinePlay}
                    onSelectWork={handleSelectWorkFromTab}
                  />
                  </DeferredPane>
                </div>
              )}

              {visitedTabs.has('player') && (
                <div className={`workspace-pane ${activeTab === 'player' ? 'is-active' : 'is-hidden'}`}>
                  <DeferredPane>
                  <LocalPlayerTab
                    ticket={playerTicket}
                    boundItem={playerBoundItem}
                    items={items}
                    animeItems={animeItems}
                    vaultRoots={vaultRoots}
                    vaultRevision={vaultRevision}
                    onlineTargetAnime={
                      onlineWatchAnimeId != null
                        ? items.find((it) => (it.kind === 'anime' || it.kind === 'live_action') && it.id === onlineWatchAnimeId) ?? null
                        : null
                    }
                    onlineSearchTitle={onlineSearchTitle}
                    preferredMode={playerPreferredMode}
                    onSelectOnlineAnime={(item) => {
                      setPlayerPreferredMode('online')
                      setOnlineWatchAnimeId(item?.id ?? null)
                    }}
                    onTicketChange={(ticket, item) => {
                      setPlayerTicket(ticket)
                      setPlayerBoundKey(item ? `${item.kind}:${item.id}` : null)
                      if (ticket) setPlayerPreferredMode('local')
                    }}
                    onPlayVaultFile={handlePlayVaultFile}
                    onVaultChanged={refreshAll}
                    onUpdateCell={handleUpdateCell}
                    onSyncAnimeEpisodeWithUndo={handleSyncAnimeEpisodeWithUndo}
                  />
                  </DeferredPane>
                </div>
              )}

              {visitedTabs.has('companion') && (
                <div className={`workspace-pane ${activeTab === 'companion' ? 'is-active' : 'is-hidden'}`}>
                  <DeferredPane>
                  <CompanionTab
                    items={items}
                    activeCompanion={activeCompanion}
                    onRefreshCompanion={refreshCompanion}
                    onOpenQuickCapture={requestOpenQuickCapture}
                    onSyncAnimeEpisodeWithUndo={handleSyncAnimeEpisodeWithUndo}
                    onUpdateCell={handleUpdateCell}
                  />
                  </DeferredPane>
                </div>
              )}

              {visitedTabs.has('universe') && (
                <div className={`workspace-pane ${activeTab === 'universe' ? 'is-active' : 'is-hidden'}`}>
                  <DeferredPane>
                  <IpUniverseTab
                    items={items}
                    mediaBaseUrl={mediaBaseUrl}
                    refreshRevision={universeRevision}
                    requestedMode={universeRequestedMode}
                    onSelectWork={handleSelectWorkFromTab}
                    onOpenReview={handleUniverseOpenReview}
                    onOpenCharacterManage={openCharacterManage}
                    onOpenSeriesManage={handleUniverseOpenSeriesManage}
                    onDataChanged={handleUniverseDataChanged}
                  />
                  </DeferredPane>
                </div>
              )}

              {visitedTabs.has('vault') && (
                <div className={`workspace-pane ${activeTab === 'vault' ? 'is-active' : 'is-hidden'}`}>
                  <DeferredPane>
                  <VaultAndSyncTab
                    studioDataDir={studioDataDir}
                    legacyDiscovery={legacyDiscovery}
                    vaultRoots={vaultRoots}
                    items={items}
                    updater={desktopUpdater}
                    actionRequest={vaultActionRequest}
                    onRefreshAll={refreshAll}
                    onPlayVaultFile={handlePlayVaultFile}
                  />
                  </DeferredPane>
                </div>
              )}

              {visitedTabs.has('yearbook') && (
                <div className={`workspace-pane ${activeTab === 'yearbook' ? 'is-active' : 'is-hidden'}`}>
                  <DeferredPane>
                  <AnalyticsYearbookTab
                    items={items}
                    mediaBaseUrl={mediaBaseUrl}
                    watchRecordsRevision={watchRecordsRevision}
                    onSelectWork={handleSelectWorkFromTab}
                    onDataChanged={refreshItemsOnly}
                  />
                  </DeferredPane>
                </div>
              )}

              {reviewTabs.map((rt) => {
                const reviewItem = items.find((it) => `${it.kind}:${it.id}` === rt.itemKey)
                if (!reviewItem) return null
                return (
                  <div
                    key={rt.tabId}
                    className={`workspace-pane ${activeTab === rt.tabId ? 'is-active' : 'is-hidden'}`}
                  >
                    <DeferredPane>
                  <ReviewStudioTab
                      item={reviewItem}
                      mediaBaseUrl={mediaBaseUrl}
                      captureRevision={vaultRevision}
                      onUpdateCell={handleUpdateCell}
                      onOpenCloudAccount={() => setActiveTab('vault')}
                    />
                  </DeferredPane>
                  </div>
                )
              })}
              </div>
            </main>

            {showInspector &&
              (activeTab === 'curator' ||
                activeTab === 'calendar' ||
                activeTab === 'universe' ||
                activeTab === 'yearbook') && (
              <InspectorDrawer
                item={selectedItem}
                morphOriginRef={inspectorMorphOriginRef}
                mediaBaseUrl={mediaBaseUrl}
                vaultRevision={vaultRevision}
                watchStatuses={watchStatuses}
                tagMetaMap={counts.tagMetaMap}
                onClose={() => setShowInspector(false)}
                onUpdateCell={handleUpdateCell}
                onOpenEditor={openWorkEditorWindow}
                onOpenReviewStudio={openReviewStudio}
                onWatchAnimeOnline={handleWatchAnimeOnline}
                onFocusInCanvas={focusWorkInCanvas}
                onOpenCharacterManage={(charId) => {
                  openCharacterManage(charId)
                }}
                onCharactersChanged={() => {
                  setUniverseRevision((v) => v + 1)
                }}
                onPlayVaultFile={handlePlayVaultFile}
                onVaultChanged={refreshAll}
                onRefreshItems={refreshItemsOnly}
              />
            )}
          </div>
        </div>
      </div>

      {/* 进度步进撤销浮条（遵循产品必读规范：快捷 +1 操作提供一键撤销） */}
      {undoAction && createPortal(
        <div className="undo-toast">
          <span style={{ fontWeight: 600 }}>{undoAction.message}</span>
          <button className="btn btn-primary" onClick={handleUndoClick}>
            撤销
          </button>
          <button className="btn btn-ghost" onClick={() => setUndoAction(null)}>
            ×
          </button>
        </div>,
        document.fullscreenElement ?? document.body
      )}

      {/* 藏品库整理与管理（系列管理 / 智能归类 / 标签管理 / 角色管理 / 查重 / 回收站 / CSV） */}
      <LibraryMaintenanceModal
        open={maintenanceOpen}
        initialSection={maintenanceSection}
        initialCharacterId={maintenanceCharFocus.id}
        initialCharacterSeq={maintenanceCharFocus.seq}
        allItems={items}
        mediaBaseUrl={mediaBaseUrl}
        titleAlign={titleAlign}
        onClose={closeMaintenanceModal}
        onDataChanged={handleMaintenanceDataChanged}
        onOpenCanvasCharacters={() => {
          setMaintenanceOpen(false)
          setUniverseRequestedMode((prev) => ({
            mode: 'characters',
            seq: (prev?.seq ?? 0) + 1
          }))
          setUniverseRevision((v) => v + 1)
          setActiveTab('universe')
        }}
      />

      {/* 动态使用手册 */}
      <UserManualModal
        open={manualOpen}
        items={items}
        vaultRootCount={vaultRoots.length}
        tabOrder={tabOrder}
        themeName={currentThemeInfo.name}
        onClose={() => setManualOpen(false)}
        onJump={handleManualJump}
        onResetTabOrder={resetTabOrder}
      />

      {/* 桌面端统一偏好设置中心 (Ctrl+,) */}
      <SettingsModal
        open={settingsOpen}
        onClose={() => setSettingsOpen(false)}
        initialSection={settingsSection}
        updater={desktopUpdater}
        settings={desktopSettings}
        onChange={updateDesktopSettings}
        onResetAll={() => {
          setAppearance(DEFAULT_APPEARANCE)
          applyDesktopSettings({ ...DEFAULT_DESKTOP_SETTINGS }, true)
        }}
        onResetTabOrder={resetTabOrder}
        themes={STUDIO_THEMES}
        accentPresets={ACCENT_PRESETS}
        wallpaperDataUrl={appearance.wallpaperDataUrl}
        onPickWallpaper={handleWallpaperPick}
        onClearWallpaper={() => setAppearance((prev) => ({ ...prev, wallpaperDataUrl: '' }))}
        libraryStats={{
          total: counts.total,
          anime: counts.anime,
          liveAction: counts.liveAction,
          book: counts.book,
          game: counts.game,
          audio: counts.audio
        }}
        onJumpToSync={() => setActiveTab('vault')}
        onOpenManual={() => setManualOpen(true)}
        onOpenFeedback={() => setFeedbackOpen(true)}
        onOpenMaintenance={() => {
          setMaintenanceSection('trash')
          setMaintenanceOpen(true)
        }}
      />

      {/* 问题反馈与 QQ 用户交流群弹窗 */}
      <FeedbackModal
        open={feedbackOpen}
        onClose={() => setFeedbackOpen(false)}
        onToast={showAgentToast}
      />

      {agentToast && <div className="agent-floating-toast">{agentToast}</div>}
    </div>
  )
}
