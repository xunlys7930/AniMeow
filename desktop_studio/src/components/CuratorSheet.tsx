import { columns as renderColumns, useColumns } from '../layout/Columns'
import { BatchTools } from './BatchTools'
import { CarrierBadge, ScreenIcon } from './CarrierBadge'
import { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  classifyStatusLane,
  formatArchiveCode,
  formatItemCarrierLabel,
  statusOptionsFor,
  studioApi
} from '../api'
import { EmptyLibraryWelcome, type WelcomeThemeOption } from './EmptyLibraryWelcome'
import { ShelfCard } from './ShelfCard'
import { StudioSelect } from './StudioSelect'
import { IconFilter, IconMoreHorizontal, IconSearch } from './agent/AgentIcons'
import { useSlidingIndicator } from '../hooks/useSlidingIndicator'
import { useViewportFlip } from '../hooks/useViewportFlip'
import { measureRect, type InspectorMorphOrigin } from '../utils/continuityMotion'
import type { CommandPaletteTab } from './CommandPaletteModal'
import { DESKTOP_SETTINGS_EVENT, loadLocalDesktopSettings } from '../utils/desktopSettings'
import { resolveEffectiveProgress } from '../utils/bookProgress'
import { argbIntToHex, buildColorPillStyle } from '../utils/taxonomy'
import type {
  CellPatch,
  CuratorItem,
  CuratorSubView,
  DesktopSettings,
  MediaCarrier,
  StudioThemeId,
  TagManageItem,
  WatchStatusItem
} from '../types'

type SortField =
  | 'lastModifiedAt'
  | 'code'
  | 'title'
  | 'kind'
  | 'status'
  | 'progress'
  | 'personalScore'
  | 'publicScore'
  | 'scoreDelta'
  | 'localFileCount'
  | 'releaseDate'

interface CuratorSheetProps {
  allWorks:CuratorItem[]
  refreshWorks:()=>Promise<void>
  items: CuratorItem[]
  totalLibraryCount: number
  liveAction: boolean
  bootLoaded: boolean
  theme: StudioThemeId
  themes: WelcomeThemeOption[]
  loggedIn: boolean
  accountName: string | null
  onSelectTheme: (id: StudioThemeId) => void
  onOpenSyncLogin: () => void
  onImportLocalBackup: () => void
  onOpenDiscover: () => void
  mediaBaseUrl: string
  selectedKey: string | null
  subView: CuratorSubView
  searchQuery: string
  onSearchQueryChange: (q: string) => void
  statusFilter: string
  watchStatuses?: WatchStatusItem[]
  tagFilter: string
  onTagFilterChange: (v: string) => void
  availableTags: [string, number][]
  tagMetaMap?: Map<string, TagManageItem>
  ratingFilter: 'all' | 'rated' | 'unrated' | 'high'
  onRatingFilterChange: (v: 'all' | 'rated' | 'unrated' | 'high') => void
  activeSeriesFilter: string | null
  onClearSeriesFilter: () => void
  hasExtraFilters: boolean
  onClearAllFilters: () => void
  onSubViewChange: (view: CuratorSubView) => void
  onSelectItem: (item: CuratorItem, origin?: InspectorMorphOrigin | null) => void
  onOpenEditor?: (item: CuratorItem) => void
  onFocusInCanvas?: (item: CuratorItem) => void
  onOpenReviewStudio: (item: CuratorItem) => void
  onWatchAnimeOnline?: (item: CuratorItem) => void
  onOpenCommandPalette: (initialTab?: CommandPaletteTab) => void
  onStepProgressWithUndo: (item: CuratorItem, deltaSign: 1 | -1) => Promise<void>
  onUpdateCell: (patch: CellPatch) => Promise<void>
  onBatchStatus: (targets: [MediaCarrier, number][], status: string) => Promise<void>
  onBatchSeries: (
    targets: [MediaCarrier, number][],
    seriesName: string,
    seriesRole: string
  ) => Promise<void>
  onSoftDeleteItem: (item: CuratorItem) => Promise<void>
}

export function formatProgressText(item: CuratorItem): string {
  switch (item.kind) {
    case 'anime':
    case 'live_action':
      return item.progressTotal > 0
        ? `${item.progressPrimary} / ${item.progressTotal} 集`
        : `${item.progressPrimary} 集`
    case 'book': {
      const parts: string[] = []
      if (item.bookVolumes != null) parts.push(`${item.bookVolumes} 卷`)
      if (item.bookChapters != null) parts.push(`${item.bookChapters} 话`)
      if (parts.length > 0) return parts.join(' · ')
      return item.progressTotal > 0
        ? `${item.progressPrimary} / ${item.progressTotal}`
        : `${item.progressPrimary}`
    }
    case 'game': {
      const hrs = Math.floor(item.progressPrimary / 60)
      const mins = item.progressPrimary % 60
      return hrs > 0 ? `${hrs}h ${mins}m` : `${mins}m`
    }
    case 'audio': {
      const doneMin = Math.floor(item.progressPrimary / 60)
      const totalMin = Math.floor(item.progressTotal / 60)
      return totalMin > 0 ? `${doneMin} / ${totalMin} min` : `${doneMin} min`
    }
  }
}

function defaultStatusForColumn(kind: MediaCarrier, colKey: string): string {
  if (colKey === 'active') {
    return kind === 'game' ? '在玩' : kind === 'audio' ? '在听' : '在看'
  }
  if (colKey === 'done') {
    return kind === 'game' ? '已玩' : kind === 'audio' ? '已听' : '看完'
  }
  if (colKey === 'planned') {
    return kind === 'game' ? '想玩' : kind === 'audio' ? '想听' : '想看'
  }
  return '搁置'
}

function calcProgressRatio(item: CuratorItem): number | null {
  if ((item.kind === 'anime' || item.kind === 'book' || item.kind === 'live_action' || item.kind === 'audio') && item.progressTotal > 0) {
    const value = item.kind === 'book' ? resolveEffectiveProgress(item).value : item.progressPrimary
    return Math.min(1, Math.max(0, value / item.progressTotal))
  }
  if (classifyStatusLane(item.status) === 'done') return 1
  return null
}

function rowHeightForFontScale(scale: DesktopSettings['fontScale']): number {
  if (scale === 'compact') return 30
  if (scale === 'comfortable') return 44
  return 36
}

const TABLE_HEADER_HEIGHT = 31
const TABLE_OVERSCAN = 12
const CARD_VIEW_PAGE_STEP = 60
const KANBAN_LANE_INITIAL_LIMIT = 8

export const CuratorSheet = memo(function CuratorSheet({
  items,
  totalLibraryCount,
  liveAction,
  bootLoaded,
  theme,
  themes,
  loggedIn,
  accountName,
  onSelectTheme,
  onOpenSyncLogin,
  onImportLocalBackup,
  onOpenDiscover,
  mediaBaseUrl,
  selectedKey,
  subView,
  searchQuery,
  onSearchQueryChange,
  statusFilter,
  watchStatuses = [],
  tagFilter,
  onTagFilterChange,
  availableTags,
  tagMetaMap,
  ratingFilter,
  onRatingFilterChange,
  activeSeriesFilter,
  onClearSeriesFilter,
  hasExtraFilters,
  onClearAllFilters,
  onSubViewChange,
  onSelectItem,
  onOpenEditor,
  onFocusInCanvas,
  onOpenReviewStudio,
  onWatchAnimeOnline,
  onOpenCommandPalette,
  onStepProgressWithUndo,
  onUpdateCell,
  allWorks,refreshWorks,
  onBatchStatus,
  onBatchSeries,
  onSoftDeleteItem
}: CuratorSheetProps) {
  const [sortField, setSortField] = useState<SortField>('personalScore')
  const [sortAsc, setSortAsc] = useState(false)
  const [kanbanMode, setKanbanMode] = useState<'lane' | 'status'>('lane')
  const subViewSegRef = useRef<HTMLDivElement | null>(null)
  const kanbanModeSegRef = useRef<HTMLDivElement | null>(null)
  const shelfGridRef = useRef<HTMLDivElement | null>(null)
  const kanbanBoardRef = useRef<HTMLDivElement | null>(null)

  const subViewIndicator = useSlidingIndicator(
    subViewSegRef,
    '.segmented-btn.active',
    [subView, bootLoaded, totalLibraryCount === 0],
    { axis: 'x', stretchOnMove: true }
  )
  const kanbanModeIndicator = useSlidingIndicator(
    kanbanModeSegRef,
    '.segmented-btn.active',
    [subView, kanbanMode, bootLoaded, totalLibraryCount === 0],
    { axis: 'x', stretchOnMove: true }
  )
  const [checkedKeys, setCheckedKeys] = useState<Set<string>>(new Set())
  const [filtersOpen, setFiltersOpen] = useState<boolean>(false)
  const [moreMenuOpen, setMoreMenuOpen] = useState<boolean>(false)
  const moreMenuRef = useRef<HTMLDivElement | null>(null)

  useEffect(() => {
    if (!moreMenuOpen) return
    const onPointerDown = (e: PointerEvent) => {
      if (moreMenuRef.current && !moreMenuRef.current.contains(e.target as Node)) {
        setMoreMenuOpen(false)
      }
    }
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setMoreMenuOpen(false)
    }
    window.addEventListener('pointerdown', onPointerDown)
    window.addEventListener('keydown', onKeyDown)
    return () => {
      window.removeEventListener('pointerdown', onPointerDown)
      window.removeEventListener('keydown', onKeyDown)
    }
  }, [moreMenuOpen])

  const watchStatusColorMap = useMemo(() => {
    const map = new Map<string, number>()
    for (const ws of watchStatuses) {
      map.set(ws.name, ws.color)
    }
    return map
  }, [watchStatuses])
  const [batchStatusValue, setBatchStatusValue] = useState<string>('在看')
  const [seriesInput, setSeriesInput] = useState<string>('')
  const [seriesRoleInput, setSeriesRoleInput] = useState<string>('正作')
  const [kanbanDrag, setKanbanDrag] = useState<{
    item: CuratorItem
    startX: number
    startY: number
    curX: number
    curY: number
    dragging: boolean
  } | null>(null)
  const [kanbanHoverCol, setKanbanHoverCol] = useState<string | null>(null)
  const kanbanHoverColRef = useRef<string | null>(null)
  const [sheetNotice, setSheetNotice] = useState<string | null>(null)
  const [ctxMenu, setCtxMenu] = useState<{ x: number; y: number; item: CuratorItem } | null>(null)
  const lastCheckedIndexRef = useRef<number | null>(null)

  // 万行律表视口虚拟滚动状态
  const sheetScrollRef = useRef<HTMLDivElement | null>(null)
  const shelfLoadMoreRef = useRef<HTMLDivElement | null>(null)
  const rafScrollRef = useRef<number | null>(null)
  const [scrollTop, setScrollTop] = useState<number>(0)
  const [viewportHeight, setViewportHeight] = useState<number>(640)
  const pageKey = JSON.stringify([subView, searchQuery, sortField, sortAsc])
  const [paging, setPaging] = useState({ key: pageKey, extra: 0 })
  const columnsInWindow = Math.ceil((typeof window === 'undefined' ? 1200 : window.innerWidth) / 180)
  const initialCards = subView === 'kanban' ? KANBAN_LANE_INITIAL_LIMIT :
    Math.min(CARD_VIEW_PAGE_STEP, Math.max(12, columnsInWindow * Math.ceil(viewportHeight / 270)))
  const cardDisplayLimit = initialCards + (paging.key === pageKey ? paging.extra : 0)
  const loadMore = () => setPaging(prev => ({
    key: pageKey,
    extra: (prev.key === pageKey ? prev.extra : 0) + CARD_VIEW_PAGE_STEP
  }))

  useEffect(() => {
    const el = sheetScrollRef.current
    if (!el) return
    const syncHeight = () => setViewportHeight(el.clientHeight || 640)
    syncHeight()
    const ro = new ResizeObserver(syncHeight)
    ro.observe(el)
    return () => ro.disconnect()
  }, [])

  useEffect(() => {
    setPaging(prev => prev.key === pageKey ? prev : { key: pageKey, extra: 0 })
  }, [pageKey])

  useEffect(() => {
    return () => {
      if (rafScrollRef.current != null) {
        window.cancelAnimationFrame(rafScrollRef.current)
      }
    }
  }, [])

  const switchView = (next: CuratorSubView) => {
    if (subView === next) return
    onSubViewChange(next)
  }
  const handleSheetScroll = (e: React.UIEvent<HTMLDivElement>) => {
    if (subView !== 'table') return
    const scroller = e.currentTarget
    if (rafScrollRef.current != null) return
    rafScrollRef.current = window.requestAnimationFrame(() => {
      rafScrollRef.current = null
      setScrollTop(scroller.scrollTop)
    })
  }

  useEffect(() => {
    if (subView === 'table' && sheetScrollRef.current) {
      setScrollTop(sheetScrollRef.current.scrollTop)
    }
  }, [subView])

  useEffect(() => {
    if (!ctxMenu) return
    const close = () => setCtxMenu(null)
    window.addEventListener('click', close)
    window.addEventListener('scroll', close, true)
    return () => {
      window.removeEventListener('click', close)
      window.removeEventListener('scroll', close, true)
    }
  }, [ctxMenu])

  const sortedItems = useMemo(() => {
    const copy = [...items]
    const dir = sortAsc ? 1 : -1
    copy.sort((a, b) => {
      switch (sortField) {
        case 'lastModifiedAt':
          return ((a.lastModifiedAt || 0) - (b.lastModifiedAt || 0)) * dir || (a.id - b.id) * dir
        case 'code':
          return (a.id - b.id) * dir
        case 'title':
          return a.title.localeCompare(b.title, 'zh-CN') * dir
        case 'kind':
          return a.kind.localeCompare(b.kind) * dir
        case 'status':
          return a.status.localeCompare(b.status, 'zh-CN') * dir
        case 'progress':
          return (resolveEffectiveProgress(a).value - resolveEffectiveProgress(b).value) * dir
        case 'personalScore':
          return ((a.personalScore ?? -999) - (b.personalScore ?? -999)) * dir
        case 'publicScore':
          return ((a.publicScore ?? -999) - (b.publicScore ?? -999)) * dir
        case 'scoreDelta':
          return ((a.scoreDelta ?? -999) - (b.scoreDelta ?? -999)) * dir
        case 'localFileCount':
          return (a.localFileCount - b.localFileCount) * dir
        case 'releaseDate':
          return a.releaseDate.localeCompare(b.releaseDate) * dir
      }
    })
    return copy
  }, [items, sortField, sortAsc])

  useViewportFlip(
    shelfGridRef,
    '.shelf-card[data-flip-key]',
    [subView, sortField, sortAsc, sortedItems],
    {
      maxItems: 24,
      avoidDiagonalCrossRow: true,
      disabled: subView !== 'shelf'
    }
  )

  useViewportFlip(
    kanbanBoardRef,
    '.kanban-card[data-flip-key]',
    [subView, kanbanMode, sortField, sortAsc, sortedItems],
    {
      maxItems: 24,
      avoidDiagonalCrossRow: false,
      disabled: subView !== 'kanban' || Boolean(kanbanDrag?.dragging)
    }
  )

  useEffect(() => {
    if (subView !== 'shelf' || sortedItems.length <= cardDisplayLimit) return
    const target = shelfLoadMoreRef.current
    const root = sheetScrollRef.current
    if (!target || !root || typeof IntersectionObserver === 'undefined') return
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          loadMore()
        }
      },
      { root, rootMargin: '400px 0px' }
    )
    observer.observe(target)
    return () => observer.disconnect()
  }, [pageKey, subView, sortedItems.length, cardDisplayLimit])

  const toggleSort = (field: SortField) => {
    if (sortField === field) {
      setSortAsc((prev) => !prev)
    } else {
      setSortField(field)
      setSortAsc(field === 'title' || field === 'status' || field === 'code')
    }
  }

  const sortIndicator = (field: SortField) => {
    if (sortField !== field) return ''
    return sortAsc ? ' ▲' : ' ▼'
  }

  const rowKey = (item: CuratorItem) => `${item.kind}:${item.id}`

  const handleCheckboxClick = (
    idx: number,
    key: string,
    shiftKey: boolean
  ) => {
    setCheckedKeys((prev) => {
      const next = new Set(prev)
      const willCheck = !next.has(key)
      if (shiftKey && lastCheckedIndexRef.current != null) {
        const start = Math.min(lastCheckedIndexRef.current, idx)
        const end = Math.max(lastCheckedIndexRef.current, idx)
        for (let i = start; i <= end; i++) {
          const rk = rowKey(sortedItems[i])
          if (willCheck) next.add(rk)
          else next.delete(rk)
        }
      } else {
        if (willCheck) next.add(key)
        else next.delete(key)
      }
      lastCheckedIndexRef.current = idx
      return next
    })
  }

  const handleExportCsv = async () => {
    const stamp = new Date().toISOString().slice(0, 10)
    const outPath = await studioApi.pickSaveCsv(`animeow-curator-${stamp}.csv`)
    if (!outPath) return
    const count = await studioApi.exportCuratorCsv(outPath)
    setSheetNotice(`已导出 ${count} 条藏品报表至：${outPath}`)
    window.setTimeout(() => setSheetNotice(null), 5000)
  }

  const openItemContextMenu = useCallback((e: React.MouseEvent, item: CuratorItem) => {
    e.preventDefault()
    const x = Math.min(e.clientX, window.innerWidth - 210)
    const y = Math.min(e.clientY, window.innerHeight - 175)
    setCtxMenu({ x, y, item })
  }, [])

  const toggleCheckAllVisible = () => {
    const visibleKeys = sortedItems.map(rowKey)
    const allSelected = visibleKeys.length > 0 && visibleKeys.every((k) => checkedKeys.has(k))
    setCheckedKeys((prev) => {
      const next = new Set(prev)
      if (allSelected) visibleKeys.forEach((k) => next.delete(k))
      else visibleKeys.forEach((k) => next.add(k))
      return next
    })
  }

  const selectedTargets = useMemo(() => {
    const out: [MediaCarrier, number][] = []
    for (const item of items) {
      if (checkedKeys.has(rowKey(item))) out.push([item.kind, item.id])
    }
    return out
  }, [items, checkedKeys])

  const applyBatchStatus = async () => {
    if (selectedTargets.length === 0) return
    await onBatchStatus(selectedTargets, batchStatusValue)
    setCheckedKeys(new Set())
  }

  const applyBatchSeries = async () => {
    if (selectedTargets.length === 0 || !seriesInput.trim()) return
    await onBatchSeries(selectedTargets, seriesInput.trim(), seriesRoleInput)
    setSeriesInput('')
    setCheckedKeys(new Set())
  }

  const allVisibleChecked =
    sortedItems.length > 0 && sortedItems.every((item) => checkedKeys.has(rowKey(item)))

  const columnLayout=useColumns()
  const [defaultRowHeight, setTableRowHeight] = useState<number>(() =>
    rowHeightForFontScale(loadLocalDesktopSettings().fontScale)
  )

  useEffect(() => {
    const onSettingsChanged = (e: Event) => {
      const detail = (e as CustomEvent<DesktopSettings>).detail
      if (detail?.fontScale) {
        setTableRowHeight(rowHeightForFontScale(detail.fontScale))
      }
    }
    window.addEventListener(DESKTOP_SETTINGS_EVENT, onSettingsChanged)
    return () => window.removeEventListener(DESKTOP_SETTINGS_EVENT, onSettingsChanged)
  }, [])

  // 视口虚拟滚动窗口计算（仅挂载可见行 ± OVERSCAN，万行大库保持 60fps）
  const tableRowHeight=Math.max(30,Math.min(180, Number(columnLayout.row?.height??defaultRowHeight)))
  const virtualWindow = useMemo(() => {
    const total = sortedItems.length
    const effectiveScroll = Math.max(0, scrollTop - TABLE_HEADER_HEIGHT)
    const startIdx = Math.max(0, Math.floor(effectiveScroll / tableRowHeight) - TABLE_OVERSCAN)
    const visibleRows = Math.ceil(viewportHeight / tableRowHeight) + TABLE_OVERSCAN * 2
    const endIdx = Math.min(total, startIdx + visibleRows)
    return {
      startIdx,
      endIdx,
      topSpacer: startIdx * tableRowHeight,
      bottomSpacer: Math.max(0, (total - endIdx) * tableRowHeight),
      slice: sortedItems.slice(startIdx, endIdx)
    }
  }, [sortedItems, scrollTop, viewportHeight, tableRowHeight])

  // J / K 键盘选行超出视口时自动滚动跟随
  useEffect(() => {
    if (subView !== 'table' || !selectedKey) return
    const el = sheetScrollRef.current
    if (!el) return
    const idx = sortedItems.findIndex((it) => `${it.kind}:${it.id}` === selectedKey)
    if (idx < 0) return
    const rowTop = TABLE_HEADER_HEIGHT + idx * tableRowHeight
    const rowBottom = rowTop + tableRowHeight
    const viewTop = el.scrollTop + TABLE_HEADER_HEIGHT
    const viewBottom = el.scrollTop + el.clientHeight
    if (rowTop < viewTop) {
      el.scrollTop = Math.max(0, rowTop - TABLE_HEADER_HEIGHT)
    } else if (rowBottom > viewBottom) {
      el.scrollTop = Math.max(0, rowBottom - el.clientHeight)
    }
  }, [selectedKey, subView, sortedItems, tableRowHeight])

  const kanbanColumns = useMemo(() => {
    if (subView !== 'kanban') return []
    if (kanbanMode === 'status') {
      const grouped = new Map<string, CuratorItem[]>()
      for (const it of sortedItems) {
        const st = it.status.trim() || '未分类'
        const list = grouped.get(st)
        if (list) list.push(it)
        else grouped.set(st, [it])
      }
      const orderedNames: string[] = []
      const seen = new Set<string>()
      for (const ws of watchStatuses) {
        const name = ws.name.trim()
        if (name && !seen.has(name)) {
          seen.add(name)
          orderedNames.push(name)
        }
      }
      for (const name of grouped.keys()) {
        if (!seen.has(name)) {
          seen.add(name)
          orderedNames.push(name)
        }
      }
      return orderedNames
        .filter((name) => (grouped.get(name)?.length ?? 0) > 0 || watchStatusColorMap.has(name))
        .map((name) => ({
          key: `status:${name}`,
          title: name,
          hint: `状态：${name}`,
          dotColor: argbIntToHex(watchStatusColorMap.get(name)) ?? undefined,
          list: grouped.get(name) ?? []
        }))
    }

    const active: CuratorItem[] = []
    const done: CuratorItem[] = []
    const planned: CuratorItem[] = []
    const hold: CuratorItem[] = []
    const custom: CuratorItem[] = []
    for (const it of sortedItems) {
      const lane = classifyStatusLane(it.status)
      if (lane === 'active') active.push(it)
      else if (lane === 'done') done.push(it)
      else if (lane === 'planned') planned.push(it)
      else if (lane === 'custom') custom.push(it)
      else hold.push(it)
    }
    const cols: Array<{
      key: string
      title: string
      hint: string
      dotColor?: string
      list: CuratorItem[]
    }> = [
      { key: 'active', title: '正在进行', hint: '在看 / 在玩 / 在听', list: active },
      { key: 'planned', title: '想看 / 待开启', hint: '想看 / 想玩 / 想听', list: planned },
      { key: 'done', title: '已完成归档', hint: '看完 / 已玩 / 已听', list: done },
      { key: 'hold', title: '搁置与弃坑', hint: '搁置 / 弃坑 / 暂搁', list: hold }
    ]
    if (custom.length > 0) {
      cols.push({
        key: 'custom',
        title: '自定义状态',
        hint: '自定义 / 特殊状态（可在「按状态」模式细分）',
        list: custom
      })
    }
    return cols
  }, [subView, sortedItems, kanbanMode, watchStatuses, watchStatusColorMap])

  useEffect(() => {
    if (!kanbanDrag) return
    const handleMove = (e: PointerEvent) => {
      const dist = Math.hypot(e.clientX - kanbanDrag.startX, e.clientY - kanbanDrag.startY)
      const isNowDragging = kanbanDrag.dragging || dist >= 5
      setKanbanDrag((prev) =>
        prev
          ? {
              ...prev,
              curX: e.clientX,
              curY: e.clientY,
              dragging: prev.dragging || dist >= 5
            }
          : null
      )
      if (!isNowDragging) return
      const els = document.elementsFromPoint(e.clientX, e.clientY)
      let hitCol: string | null = null
      for (const el of els) {
        const attr = el.getAttribute('data-kanban-col')
        if (attr) {
          hitCol = attr
          break
        }
      }
      kanbanHoverColRef.current = hitCol
      setKanbanHoverCol(hitCol)
    }
    const handleUp = () => {
      const current = kanbanDrag
      const colKey = kanbanHoverColRef.current
      setKanbanDrag(null)
      setKanbanHoverCol(null)
      kanbanHoverColRef.current = null
      if (!current.dragging || !colKey) return
      if (colKey.startsWith('status:')) {
        const targetStatus = colKey.slice('status:'.length)
        if (targetStatus === current.item.status) return
        const allowed = statusOptionsFor(current.item.kind, undefined, watchStatuses)
        if (!allowed.includes(targetStatus)) {
          setSheetNotice(`「${targetStatus}」不适用于当前载体，未更改《${current.item.title}》状态`)
          window.setTimeout(() => setSheetNotice(null), 2600)
          return
        }
        void onUpdateCell({ kind: current.item.kind, id: current.item.id, status: targetStatus })
        return
      }
      if (colKey === 'custom') return
      const currentLane = classifyStatusLane(current.item.status)
      if (currentLane === colKey) return
      const nextStatus = defaultStatusForColumn(current.item.kind, colKey)
      if (nextStatus !== current.item.status) {
        void onUpdateCell({ kind: current.item.kind, id: current.item.id, status: nextStatus })
      }
    }
    window.addEventListener('pointermove', handleMove)
    window.addEventListener('pointerup', handleUp)
    return () => {
      window.removeEventListener('pointermove', handleMove)
      window.removeEventListener('pointerup', handleUp)
    }
  }, [kanbanDrag, onUpdateCell, watchStatuses])

  const isLibraryEmpty = bootLoaded && totalLibraryCount === 0 && !liveAction
  const emptyLiveCollection = liveAction && !hasExtraFilters && !activeSeriesFilter
  const isInitialBooting = !bootLoaded && totalLibraryCount === 0
  const activeFilterCount =
    (statusFilter !== 'all' ? 1 : 0) +
    (tagFilter !== 'all' ? 1 : 0) +
    (ratingFilter !== 'all' ? 1 : 0) +
    (activeSeriesFilter ? 1 : 0)

  return (
    <div style={{ display: 'flex', flexDirection: 'column', height: '100%', minHeight: 0 }}>
      {!isLibraryEmpty && !isInitialBooting && (
      <>
      <div className="sheet-toolbar">
        <div
          ref={subViewSegRef}
          className={`segmented-group ${subViewIndicator.box ? 'has-sliding-pill' : ''}`}
          style={{ flexShrink: 0 }}
        >
          {subViewIndicator.box && (
            <span
              ref={subViewIndicator.indicatorRef}
              className="sliding-pill segmented-sliding-pill"
              aria-hidden="true"
              style={{
                width: subViewIndicator.box.width,
                height: subViewIndicator.box.height,
                transform: `translate3d(${subViewIndicator.box.left}px, ${subViewIndicator.box.top}px, 0)`
              }}
            />
          )}
          <button
            className={`segmented-btn ${subView === 'shelf' ? 'active' : ''}`}
            onClick={() => switchView('shelf')}
            title="画册视图"
          >
            画册
          </button>
          <button
            className={`segmented-btn ${subView === 'kanban' ? 'active' : ''}`}
            onClick={() => switchView('kanban')}
            title="状态看板"
          >
            看板
          </button>
          <button
            className={`segmented-btn ${subView === 'table' ? 'active' : ''}`}
            onClick={() => switchView('table')}
            title="列表视图"
          >
            列表
          </button>
        </div>
        <span className="badge mono" style={{ flexShrink: 0 }}>{sortedItems.length} 项</span>
        {subView === 'kanban' && (
          <div
            ref={kanbanModeSegRef}
            className={`segmented-group kanban-mode-switch ${kanbanModeIndicator.box ? 'has-sliding-pill' : ''}`}
            style={{ flexShrink: 0 }}
          >
            {kanbanModeIndicator.box && (
              <span
                ref={kanbanModeIndicator.indicatorRef}
                className="sliding-pill segmented-sliding-pill"
                aria-hidden="true"
                style={{
                  width: kanbanModeIndicator.box.width,
                  height: kanbanModeIndicator.box.height,
                  transform: `translate3d(${kanbanModeIndicator.box.left}px, ${kanbanModeIndicator.box.top}px, 0)`
                }}
              />
            )}
            <button
              className={`segmented-btn ${kanbanMode === 'lane' ? 'active' : ''}`}
              onClick={() => setKanbanMode('lane')}
              title="按核心进度分组分栏"
            >
              按分组
            </button>
            <button
              className={`segmented-btn ${kanbanMode === 'status' ? 'active' : ''}`}
              onClick={() => setKanbanMode('status')}
              title="按具体状态名称（含自定义状态）分栏"
            >
              按状态
            </button>
          </div>
        )}

        <div className="command-search sheet-toolbar-search">
          <IconSearch size={13} style={{ color: 'var(--text-muted)' }} />
          <input
            value={searchQuery}
            onChange={(e) => onSearchQueryChange(e.target.value)}
            placeholder={liveAction ? '搜索真人影视、标签或备注' : '搜标题 / 标签 / 备注...'}
          />
          {searchQuery && (
            <button className="btn btn-ghost" onClick={() => onSearchQueryChange('')}>
              ×
            </button>
          )}
        </div>

        <div className="sheet-toolbar-actions">
          {!filtersOpen && hasExtraFilters && (
            <button
              className="btn btn-ghost"
              style={{ padding: '0 8px', color: 'var(--accent)' }}
              onClick={onClearAllFilters}
              title="清空全部筛选条件"
            >
              清空
            </button>
          )}
          <button
            className={`btn ${filtersOpen || activeFilterCount > 0 ? 'is-soft-active' : ''}`}
            onClick={() => setFiltersOpen((v) => !v)}
            title="展开或收起排序与多维筛选条"
          >
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
              <IconFilter size={12} />
              <span>{activeFilterCount > 0 ? `筛选 · ${activeFilterCount}` : '筛选'}</span>
            </span>
          </button>
          <button
            className="btn btn-primary"
            onClick={() => onOpenCommandPalette('bangumi')}
            title="从 Bangumi / VNDB / DLsite 检索或手动新增作品 (Ctrl+K)"
          >
            + 新增
          </button>
          <BatchTools items={allWorks} selected={items.filter(it=>checkedKeys.has(rowKey(it)))} refresh={refreshWorks} invert={()=>setCheckedKeys(new Set(items.filter(it=>!checkedKeys.has(rowKey(it))).map(rowKey)))}/>
          <div className="sheet-more-wrap" ref={moreMenuRef}>
            <button
              className={`btn sheet-more-btn ${moreMenuOpen ? 'is-soft-active' : ''}`}
              onClick={() => setMoreMenuOpen((v) => !v)}
              title="更多操作（导出 CSV、手动建档）"
              aria-label="更多操作"
            >
              <IconMoreHorizontal size={14} />
            </button>
            {moreMenuOpen && (
              <div className="sheet-more-menu" role="menu">
                <button
                  className="sheet-more-item"
                  disabled={sortedItems.length === 0}
                  onClick={() => {
                    setMoreMenuOpen(false)
                    void handleExportCsv()
                  }}
                >
                  导出 CSV 报表
                </button>
                <button
                  className="sheet-more-item"
                  onClick={() => {
                    setMoreMenuOpen(false)
                    onOpenCommandPalette('manual')
                  }}
                >
                  手动离线建档
                </button>
                {hasExtraFilters && (
                  <button
                    className="sheet-more-item is-accent"
                    onClick={() => {
                      setMoreMenuOpen(false)
                      onClearAllFilters()
                    }}
                  >
                    清空全部筛选
                  </button>
                )}
              </div>
            )}
          </div>
        </div>
      </div>

      {filtersOpen && (
        <div className="sheet-filter-bar">
          <div style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
            <span className="sheet-filter-label">排序</span>
            <StudioSelect
              className="studio-select-inline"
              value={sortField}
              onChange={(val) => setSortField(val as SortField)}
              title="排序维度"
              ariaLabel="排序维度"
              minMenuWidth={144}
              maxMenuWidth={190}
              options={[
                { value: 'lastModifiedAt', label: '按最后修改' },
                { value: 'personalScore', label: '按个人评分' },
                { value: 'publicScore', label: '按公共均分' },
                { value: 'scoreDelta', label: '按评分分差' },
                { value: 'progress', label: '按观看进度' },
                { value: 'releaseDate', label: '按放送日期' },
                { value: 'title', label: '按标题名称' },
                { value: 'code', label: '按归档编号' }
              ]}
            />
            <button
              className="btn"
              style={{ padding: '0 8px' }}
              onClick={() => setSortAsc((v) => !v)}
              title={sortAsc ? '当前升序，点击切换降序' : '当前降序，点击切换升序'}
            >
              {sortAsc ? '↑ 升序' : '↓ 降序'}
            </button>
          </div>

          <StudioSelect
            className="studio-select-inline studio-select-tag-cap"
            value={tagFilter}
            onChange={(val) => onTagFilterChange(val)}
            title="按标签筛选"
            ariaLabel="按标签筛选"
            minMenuWidth={184}
            maxMenuWidth={270}
            searchable
            searchPlaceholder={`搜索全部 ${availableTags.length} 个标签...`}
            maxVisibleOptions={150}
            options={[
              { value: 'all', label: '全部标签' },
              ...availableTags.map(([tg, cnt]) => ({
                value: tg,
                label: `#${tg} (${cnt})`,
                dotColor: argbIntToHex(tagMetaMap?.get(tg)?.color) ?? undefined
              }))
            ]}
          />

          <StudioSelect
            className="studio-select-inline"
            value={ratingFilter}
            onChange={(val) =>
              onRatingFilterChange(val as 'all' | 'rated' | 'unrated' | 'high')
            }
            title="按评分状态筛选"
            ariaLabel="按评分筛选"
            minMenuWidth={132}
            maxMenuWidth={180}
            options={[
              { value: 'all', label: '全部评分' },
              { value: 'high', label: '8 分及以上' },
              { value: 'rated', label: '已评分' },
              { value: 'unrated', label: '未评分' }
            ]}
          />

          {activeSeriesFilter && (
            <button
              className="btn"
              style={{ padding: '0 8px', fontSize: '0.8846rem' }}
              onClick={onClearSeriesFilter}
              title="点击取消当前系列筛选"
            >
              系列：{activeSeriesFilter} ×
            </button>
          )}

          {hasExtraFilters && (
            <button
              className="btn btn-ghost"
              style={{ padding: '0 8px', fontSize: '0.8846rem', color: 'var(--accent)' }}
              onClick={onClearAllFilters}
            >
              清空筛选
            </button>
          )}
        </div>
      )}
      </>
      )}

      {sheetNotice && (
        <div
          style={{
            padding: '5px 12px',
            background: 'var(--bg-panel)',
            borderBottom: '1px solid var(--border-subtle)',
            fontSize: '0.9231rem',
            color: 'var(--positive)'
          }}
        >
          {sheetNotice}
        </div>
      )}

      {selectedTargets.length > 0 && (
        <div
          style={{
            padding: '6px 12px',
            background: 'var(--accent-soft)',
            borderBottom: '1px solid var(--border-strong)',
            display: 'flex',
            flexWrap: 'wrap',
            alignItems: 'center',
            gap: 8
          }}
        >
          <span className="badge badge-accent">已勾选 {selectedTargets.length} 项</span>

          <StudioSelect
            className="studio-select-inline"
            value={batchStatusValue}
            onChange={(val) => setBatchStatusValue(val)}
            ariaLabel="批量目标状态"
            minMenuWidth={136}
            maxMenuWidth={180}
            options={(() => {
              const seen = new Set<string>()
              const opts: Array<{ value: string; label: string; dotColor?: string }> = []
              for (const ws of watchStatuses) {
                const name = ws.name.trim()
                if (name && !seen.has(name)) {
                  seen.add(name)
                  opts.push({
                    value: name,
                    label: `状态 → ${name}`,
                    dotColor: argbIntToHex(ws.color) ?? undefined
                  })
                }
              }
              for (const st of ['在看', '看完', '想看', '在玩', '已玩', '在听', '已听', '搁置', '弃坑']) {
                if (!seen.has(st)) {
                  seen.add(st)
                  opts.push({ value: st, label: `状态 → ${st}` })
                }
              }
              return opts
            })()}
          />
          <button className="btn" onClick={applyBatchStatus}>
            批量改状态
          </button>

          <span style={{ opacity: 0.35 }}>|</span>

          <input
            className="inline-input"
            style={{ width: 150 }}
            value={seriesInput}
            onChange={(e) => setSeriesInput(e.target.value)}
            placeholder="输入跨媒体企划名称..."
          />
          <StudioSelect
            className="studio-select-inline"
            value={seriesRoleInput}
            onChange={(val) => setSeriesRoleInput(val)}
            ariaLabel="企划系列定位"
            minMenuWidth={146}
            maxMenuWidth={190}
            options={[
              { value: '原作', label: '角色：原作' },
              { value: '正作', label: '角色：正作' },
              { value: '改编', label: '角色：改编' },
              { value: '续作', label: '角色：续作' },
              { value: '番外／衍生', label: '角色：番外／衍生' }
            ]}
          />
          <button
            className="btn btn-primary"
            disabled={!seriesInput.trim()}
            onClick={applyBatchSeries}
          >
            批量归入企划系列
          </button>

          <button className="btn btn-ghost" onClick={() => setCheckedKeys(new Set())}>
            取消勾选
          </button>
        </div>
      )}

      <div className="sheet-scroll" ref={sheetScrollRef} onScroll={handleSheetScroll}>
        {isInitialBooting ? (
          <div style={{ padding: 52, textAlign: 'center', color: 'var(--text-muted)' }}>
            正在载入藏品档案...
          </div>
        ) : isLibraryEmpty ? (
          <EmptyLibraryWelcome
            loggedIn={loggedIn}
            username={accountName}
            theme={theme}
            themes={themes}
            onSelectTheme={onSelectTheme}
            onOpenSyncLogin={onOpenSyncLogin}
            onImportLocalBackup={onImportLocalBackup}
            onOpenSearchAdd={() => onOpenCommandPalette('bangumi')}
            onOpenDiscover={onOpenDiscover}
          />
        ) : sortedItems.length === 0 ? (
          <div style={{ padding: 52, textAlign: 'center', color: 'var(--text-secondary)' }}>
            {liveAction && (
              <div style={{ display: 'inline-grid', placeItems: 'center', width: 68, height: 68, borderRadius: '50%', background: 'var(--accent-soft)', color: 'var(--accent)', marginBottom: 14 }}>
                <ScreenIcon size={34} />
              </div>
            )}
            <div className="heading-font" style={{ fontSize: '1.2308rem', fontWeight: 700, marginBottom: 8 }}>
              {emptyLiveCollection ? '还没有收藏真人影视' : '当前筛选条件下暂无匹配作品'}
            </div>
            <div style={{ maxWidth: 460, margin: '0 auto 16px' }}>
              {liveAction
                ? emptyLiveCollection
                  ? '搜一部喜欢的剧集、电影或特摄，在「真人影视」结果中添加收藏。'
                  : '试试其他关键词，或清空筛选查看收藏的真人影视。'
                : '可清空当前筛选条件查看全部藏品，或直接从 Bangumi / VNDB / DLsite 搜索添加新作品。'}
            </div>
            <div style={{ display: 'inline-flex', gap: 8, flexWrap: 'wrap', justifyContent: 'center' }}>
              {(hasExtraFilters || Boolean(activeSeriesFilter)) && (
                <button className="btn btn-primary" onClick={onClearAllFilters}>
                  清空筛选
                </button>
              )}
              <button
                className={hasExtraFilters || Boolean(activeSeriesFilter) ? 'btn' : 'btn btn-primary'}
                onClick={() => onOpenCommandPalette('bangumi')}
              >
                {liveAction ? '搜索真人影视' : '从 Bangumi 检索入库'}
              </button>
              <button className="btn" onClick={() => onOpenCommandPalette('manual')}>
                手动离线建档
              </button>
            </div>
          </div>
        ) : subView === 'table' ? (
          <table className="curator-table sheet-layout-table">
            <thead>
              <tr>
                {renderColumns([
                <th style={{ width: 34, minWidth: 34, cursor: 'default' }}>
                  <input
                    type="checkbox"
                    checked={allVisibleChecked}
                    onChange={toggleCheckAllVisible}
                    title="全选/取消当前视图"
                  />
                </th>,
                <th style={{ width: 280, minWidth: 240 }} onClick={() => toggleSort('title')}>
                  作品标题 / 跨媒体企划{sortIndicator('title')}
                </th>,
                <th style={{ width: 92, minWidth: 92 }} onClick={() => toggleSort('status')}>
                  状态{sortIndicator('status')}
                </th>,
                <th style={{ width: 156, minWidth: 156 }} onClick={() => toggleSort('progress')}>
                  进度与快捷步进{sortIndicator('progress')}
                </th>,
                <th style={{ width: '8rem' }} onClick={() => toggleSort('kind')}>
                  载体{sortIndicator('kind')}
                </th>,
                <th style={{ width: 72, minWidth: 72 }} onClick={() => toggleSort('personalScore')}>
                  个人分{sortIndicator('personalScore')}
                </th>,
                <th style={{ width: 66, minWidth: 66 }} onClick={() => toggleSort('publicScore')}>
                  均分{sortIndicator('publicScore')}
                </th>,
                <th style={{ width: 68, minWidth: 68 }} onClick={() => toggleSort('scoreDelta')}>
                  分差{sortIndicator('scoreDelta')}
                </th>,
                <th style={{ width: 92, minWidth: 92 }} onClick={() => toggleSort('localFileCount')}>
                  本机媒体{sortIndicator('localFileCount')}
                </th>,
                <th style={{ width: 132, minWidth: 120 }}>制作 / 社团</th>,
                <th style={{ width: 96, minWidth: 96 }} onClick={() => toggleSort('releaseDate')}>
                  放送/发售{sortIndicator('releaseDate')}
                </th>,
                <th style={{ width: 88, minWidth: 88 }} onClick={() => toggleSort('code')}>
                  编号{sortIndicator('code')}
                </th>
                ],columnLayout)}
              </tr>
            </thead>
            <tbody>
              {virtualWindow.topSpacer > 0 && (
                <tr className="curator-vspacer" aria-hidden="true">
                  <td colSpan={12} style={{ height: virtualWindow.topSpacer, padding: 0, border: 'none' }} />
                </tr>
              )}
              {virtualWindow.slice.map((item, localIdx) => {
                const rowIdx = virtualWindow.startIdx + localIdx
                const key = rowKey(item)
                const isSelected = selectedKey === key
                const isChecked = checkedKeys.has(key)
                return (
                  <tr
                    key={key}
                    className={`curator-vrow ${isSelected ? 'selected' : ''}`}
                    style={{ height: tableRowHeight }}
                    onClick={(e) => {
                      const rect = measureRect(e.currentTarget)
                      onSelectItem(item, rect ? { rect, kind: 'row' } : null)
                    }}
                    onDoubleClick={(e) => {
                      if ((e.target as HTMLElement)?.closest('button, input, select, textarea, a, [role="button"]')) return
                      onOpenReviewStudio(item)
                    }}
                    onContextMenu={(e) => openItemContextMenu(e, item)}
                  >
                    {renderColumns([
                    <td onClick={(e) => e.stopPropagation()} onDoubleClick={(e) => e.stopPropagation()}>
                      <input
                        type="checkbox"
                        checked={isChecked}
                        onChange={() => {}}
                        onClick={(e) => handleCheckboxClick(rowIdx, key, e.shiftKey)}
                        title="按住 Shift 点击可连选区间"
                      />
                    </td>,
                    <td
                      className="curator-title-cell"
                      title={item.originalTitle ? `${item.title} (${item.originalTitle})` : item.title}
                    >
                      <span className="heading-font" style={{ fontWeight: 700 }}>
                        {item.title}
                      </span>
                      {item.seriesName && (
                        <span
                          className="badge badge-accent"
                          style={{ marginLeft: 6 }}
                          title={`所属企划：${item.seriesName}`}
                        >
                          {item.seriesName}
                          {item.seriesRole ? ` · ${item.seriesRole}` : ''}
                        </span>
                      )}
                      {item.memo && (
                        <span
                          style={{ marginLeft: 6, color: 'var(--text-muted)', fontSize: '0.8462rem' }}
                          title={`私人备注：${item.memo}`}
                        >
                          [备注]
                        </span>
                      )}
                    </td>,
                    <td onClick={(e) => e.stopPropagation()} onDoubleClick={(e) => e.stopPropagation()}>
                      <StudioSelect
                        className="studio-select-inline"
                        value={item.status}
                        onChange={(val) =>
                          onUpdateCell({ kind: item.kind, id: item.id, status: val })
                        }
                        ariaLabel={`${item.title} 状态`}
                        minMenuWidth={112}
                        maxMenuWidth={160}
                        options={statusOptionsFor(item.kind, item.status, watchStatuses).map((st) => ({
                          value: st,
                          label: st,
                          dotColor:
                            item.kind === 'anime' || item.kind === 'book' || item.kind === 'live_action'
                              ? argbIntToHex(watchStatusColorMap.get(st)) ?? undefined
                              : undefined
                        }))}
                      />
                    </td>,
                    <td className="mono" onClick={(e) => e.stopPropagation()} onDoubleClick={(e) => e.stopPropagation()}>
                      <div className="inline-step">
                        <button
                          className="step-btn"
                          onClick={() => onStepProgressWithUndo(item, -1)}
                          onDoubleClick={(e) => e.stopPropagation()}
                          title="减少一步进度 ([)"
                        >
                          -
                        </button>
                        <span style={{ minWidth: 82, display: 'inline-block', textAlign: 'center' }}>
                          {formatProgressText(item)}
                        </span>
                        <button
                          className="step-btn"
                          onClick={() => onStepProgressWithUndo(item, 1)}
                          onDoubleClick={(e) => e.stopPropagation()}
                          title="推进进度 (]) · 支持撤销"
                        >
                          +
                        </button>
                      </div>
                    </td>,
                    <td>
                      <CarrierBadge item={item} />
                    </td>,
                    <td className="mono" style={{ fontWeight: 700 }}>
                      {item.personalScore != null ? item.personalScore.toFixed(1) : '—'}
                    </td>,
                    <td className="mono" style={{ color: 'var(--text-secondary)' }}>
                      {item.publicScore != null ? item.publicScore.toFixed(1) : '—'}
                    </td>,
                    <td className="mono">
                      {item.scoreDelta != null ? (
                        <span
                          style={{
                            color:
                              item.scoreDelta > 0
                                ? 'var(--positive)'
                                : item.scoreDelta < 0
                                  ? 'var(--danger)'
                                  : 'var(--text-secondary)',
                            fontWeight: 700
                          }}
                        >
                          {item.scoreDelta > 0 ? `+${item.scoreDelta.toFixed(1)}` : item.scoreDelta.toFixed(1)}
                        </span>
                      ) : (
                        <span style={{ color: 'var(--text-muted)' }}>—</span>
                      )}
                    </td>,
                    <td>
                      {item.localFileCount > 0 ? (
                        <span className="badge badge-vault mono">本机 {item.localFileCount}</span>
                      ) : (
                        <span style={{ color: 'var(--text-muted)', fontSize: '0.8846rem' }}>未绑定</span>
                      )}
                    </td>,
                    <td style={{ color: 'var(--text-secondary)' }} title={item.studioOrCircle}>
                      {item.studioOrCircle || '—'}
                    </td>,
                    <td className="mono" style={{ color: 'var(--text-secondary)' }}>
                      {item.releaseDate || '—'}
                    </td>,
                    <td className="mono" style={{ color: 'var(--text-muted)', fontSize: '0.8846rem' }}>
                      {formatArchiveCode(item)}
                    </td>
                    ],columnLayout)}
                  </tr>
                )
              })}
              {virtualWindow.bottomSpacer > 0 && (
                <tr className="curator-vspacer" aria-hidden="true">
                  <td colSpan={12} style={{ height: virtualWindow.bottomSpacer, padding: 0, border: 'none' }} />
                </tr>
              )}
            </tbody>
          </table>
        ) : subView === 'kanban' ? (
          <div
            ref={kanbanBoardRef}
            className="kanban-board"
            style={{
              gridTemplateColumns: `repeat(${Math.max(1, kanbanColumns.length)}, minmax(200px, 1fr))`
            }}
          >
            {kanbanColumns.map((col) => {
              const isDropHover = Boolean(kanbanDrag?.dragging) && kanbanHoverCol === col.key
              return (
                <div
                  key={col.key}
                  data-kanban-col={col.key}
                  className={`kanban-lane ${isDropHover ? 'is-drop-hover' : ''}`}
                >
                  <div className="kanban-lane-header" title={col.hint}>
                    <span
                      style={{
                        display: 'inline-flex',
                        alignItems: 'center',
                        gap: 6,
                        whiteSpace: 'nowrap',
                        overflow: 'hidden',
                        textOverflow: 'ellipsis'
                      }}
                    >
                      {col.dotColor && (
                        <span
                          className="studio-select-dot"
                          style={{ backgroundColor: col.dotColor }}
                          aria-hidden="true"
                        />
                      )}
                      <span style={{ overflow: 'hidden', textOverflow: 'ellipsis' }}>{col.title}</span>
                    </span>
                    <span className="badge mono">{col.list.length}</span>
                  </div>
                  <div className="kanban-lane-body">
                    {col.list.slice(0, cardDisplayLimit).map((it) => {
                      const key = rowKey(it)
                      const isDraggingThis =
                        Boolean(kanbanDrag?.dragging) &&
                        kanbanDrag?.item.kind === it.kind &&
                        kanbanDrag?.item.id === it.id
                      return (
                        <div
                          key={key}
                          data-flip-key={key}
                          onPointerDown={(e) => {
                            if (e.button !== 0) return
                            if ((e.target as HTMLElement).closest('button')) return
                            setKanbanDrag({
                              item: it,
                              startX: e.clientX,
                              startY: e.clientY,
                              curX: e.clientX,
                              curY: e.clientY,
                              dragging: false
                            })
                          }}
                          onClick={(e) => {
                            const rect = measureRect(e.currentTarget)
                            onSelectItem(it, rect ? { rect, kind: 'card' } : null)
                          }}
                          onDoubleClick={(e) => {
                            if ((e.target as HTMLElement)?.closest('button, input, select, textarea, a, [role="button"]')) return
                            onOpenReviewStudio(it)
                          }}
                          onContextMenu={(e) => openItemContextMenu(e, it)}
                          className={`kanban-card ${selectedKey === key ? 'is-selected' : ''}`}
                          style={{
                            opacity: isDraggingThis ? 0.35 : 1,
                            cursor: kanbanDrag?.dragging ? 'grabbing' : 'grab',
                            touchAction: 'none'
                          }}
                        >
                          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 6, gap: 6 }}>
                            <CarrierBadge item={it} />
                            <span
                              className="badge mono"
                              style={{
                                fontSize: '0.8077rem',
                                ...(buildColorPillStyle(
                                  it.kind === 'anime' || it.kind === 'book' || it.kind === 'live_action'
                                    ? watchStatusColorMap.get(it.status)
                                    : undefined
                                ) ?? {})
                              }}
                            >
                              {it.status} · {formatArchiveCode(it)}
                            </span>
                          </div>
                          <div className="heading-font" style={{ fontWeight: 700, fontSize: '1.0385rem', lineHeight: 1.35 }}>
                            {it.title}
                          </div>
                          <div
                            style={{
                              display: 'flex',
                              justifyContent: 'space-between',
                              alignItems: 'center',
                              marginTop: 9,
                              fontSize: '0.8846rem',
                              color: 'var(--text-secondary)'
                            }}
                          >
                            <span className="mono">{formatProgressText(it)}</span>
                            <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                              {it.personalScore != null && (
                                <span className="mono" style={{ fontWeight: 700, color: 'var(--accent)' }}>
                                  {it.personalScore.toFixed(1)}
                                </span>
                              )}
                              <button
                                className="step-btn"
                                onClick={(e) => {
                                  e.stopPropagation()
                                  onStepProgressWithUndo(it, 1)
                                }}
                                onDoubleClick={(e) => e.stopPropagation()}
                                title="进度 +1"
                              >
                                +
                              </button>
                            </div>
                          </div>
                        </div>
                      )
                    })}
                    {col.list.length > cardDisplayLimit && (
                      <button
                        className="btn"
                        onClick={loadMore}
                      >
                        展开更多（剩余 {col.list.length - cardDisplayLimit} 项）
                      </button>
                    )}
                  </div>
                </div>
              )
            })}
          </div>
        ) : (
          <div ref={shelfGridRef} className="shelf-grid">
            {sortedItems.slice(0, cardDisplayLimit).map((it) => {
              const key = rowKey(it)
              return (
                <ShelfCard
                  key={key}
                  item={it}
                  itemKey={key}
                  mediaBaseUrl={mediaBaseUrl}
                  isSelected={selectedKey === key}
                  statusColor={
                    it.kind === 'anime' || it.kind === 'book' || it.kind === 'live_action'
                      ? watchStatusColorMap.get(it.status)
                      : undefined
                  }
                  progressRatio={calcProgressRatio(it)}
                  progressText={formatProgressText(it)}
                  onSelectItem={onSelectItem}
                  onOpenReviewStudio={onOpenReviewStudio}
                  onWatchAnimeOnline={onWatchAnimeOnline}
                  onStepProgressWithUndo={onStepProgressWithUndo}
                  onContextMenu={openItemContextMenu}
                />
              )
            })}
            {sortedItems.length > cardDisplayLimit && (
              <div ref={shelfLoadMoreRef} style={{ gridColumn: '1 / -1', textAlign: 'center', padding: 14 }}>
                <button
                  className="btn btn-primary"
                  onClick={loadMore}
                >
                  展开更多画册卡片（已展示 {cardDisplayLimit} / 共 {sortedItems.length} 项）
                </button>
              </div>
            )}
          </div>
        )}
      </div>

      {kanbanDrag?.dragging && (
        <div
          className="drag-ghost-pill"
          style={{
            position: 'fixed',
            left: kanbanDrag.curX + 14,
            top: kanbanDrag.curY + 14,
            pointerEvents: 'none',
            zIndex: 9999
          }}
        >
          <span className="badge badge-accent">{formatItemCarrierLabel(kanbanDrag.item)}</span>
          <strong className="heading-font">{kanbanDrag.item.title}</strong>
        </div>
      )}

      {ctxMenu && (() => {
        const menuW = 240
        const menuEstH = 340
        const clampedX = Math.min(ctxMenu.x, Math.max(8, window.innerWidth - menuW - 8))
        const clampedY = Math.min(ctxMenu.y, Math.max(44, window.innerHeight - menuEstH - 8))
        const statuses = statusOptionsFor(ctxMenu.item.kind, ctxMenu.item.status, watchStatuses)
        return (
          <div
            className="card-box"
            onClick={(e) => e.stopPropagation()}
            style={{
              position: 'fixed',
              left: clampedX,
              top: clampedY,
              width: menuW,
              padding: 6,
              zIndex: 1050,
              border: '1px solid var(--border-strong)',
              boxShadow: '0 12px 32px rgba(0, 0, 0, 0.28)',
              display: 'flex',
              flexDirection: 'column',
              gap: 3
            }}
          >
            <div
              className="heading-font"
              style={{
                padding: '4px 6px 6px',
                fontSize: '0.8846rem',
                fontWeight: 700,
                borderBottom: '1px solid var(--border-subtle)',
                whiteSpace: 'nowrap',
                overflow: 'hidden',
                textOverflow: 'ellipsis'
              }}
              title={ctxMenu.item.title}
            >
              {ctxMenu.item.title}
            </div>

            {onOpenEditor && (
              <button
                className="btn btn-primary"
                style={{ justifyContent: 'flex-start', height: 28 }}
                onClick={() => {
                  const target = ctxMenu.item
                  setCtxMenu(null)
                  onOpenEditor(target)
                }}
              >
                编辑作品信息（独立窗口）
              </button>
            )}
            <button
              className="btn btn-ghost"
              style={{ justifyContent: 'flex-start' }}
              onClick={() => {
                onSelectItem(ctxMenu.item)
                setCtxMenu(null)
              }}
            >
              查看作品详情
            </button>

            <div
              style={{
                padding: '4px 6px',
                borderTop: '1px solid var(--border-subtle)',
                borderBottom: '1px solid var(--border-subtle)',
                display: 'flex',
                flexDirection: 'column',
                gap: 4
              }}
            >
              <span style={{ fontSize: '0.7692rem', color: 'var(--text-muted)' }}>快捷修改状态</span>
              <div style={{ display: 'flex', gap: 4, flexWrap: 'wrap' }}>
                {statuses.map((st) => {
                  const active = ctxMenu.item.status === st
                  const pillStyle =
                    !active && (ctxMenu.item.kind === 'anime' || ctxMenu.item.kind === 'book' || ctxMenu.item.kind === 'live_action')
                      ? buildColorPillStyle(watchStatusColorMap.get(st))
                      : undefined
                  return (
                    <button
                      key={st}
                      type="button"
                      className={`btn ${active ? 'btn-primary' : ''}`}
                      style={{ height: 22, padding: '0 7px', fontSize: '0.8077rem', ...(pillStyle ?? {}) }}
                      onClick={() => {
                        const target = ctxMenu.item
                        setCtxMenu(null)
                        if (!active) {
                          void onUpdateCell({ kind: target.kind, id: target.id, status: st })
                        }
                      }}
                    >
                      {st}
                    </button>
                  )
                })}
              </div>
            </div>

            <div style={{ display: 'flex', gap: 4 }}>
              <button
                className="btn btn-ghost"
                style={{ flex: 1, justifyContent: 'center' }}
                onClick={() => {
                  const target = ctxMenu.item
                  setCtxMenu(null)
                  void onStepProgressWithUndo(target, 1)
                }}
              >
                进度 +1
              </button>
              <button
                className="btn btn-ghost"
                style={{ flex: 1, justifyContent: 'center' }}
                onClick={() => {
                  const target = ctxMenu.item
                  setCtxMenu(null)
                  void onStepProgressWithUndo(target, -1)
                }}
              >
                进度 -1
              </button>
            </div>

            <button
              className="btn btn-ghost"
              style={{ justifyContent: 'flex-start' }}
              onClick={() => {
                onOpenReviewStudio(ctxMenu.item)
                setCtxMenu(null)
              }}
            >
              写长评与笔记
            </button>
            {(ctxMenu.item.kind === 'anime' || ctxMenu.item.kind === 'live_action') && onWatchAnimeOnline && (
              <button
                className="btn btn-ghost"
                style={{ justifyContent: 'flex-start' }}
                onClick={() => {
                  const target = ctxMenu.item
                  setCtxMenu(null)
                  onWatchAnimeOnline(target)
                }}
              >
                在线看番
              </button>
            )}
            {onFocusInCanvas && (
              <button
                className="btn btn-ghost"
                style={{ justifyContent: 'flex-start' }}
                onClick={() => {
                  const target = ctxMenu.item
                  setCtxMenu(null)
                  onFocusInCanvas(target)
                }}
              >
                在画布中查看关联图谱
              </button>
            )}
            <button
              className="btn btn-ghost"
              style={{
                justifyContent: 'flex-start',
                color: 'var(--danger)',
                borderTop: '1px solid var(--border-subtle)',
                marginTop: 2,
                paddingTop: 6
              }}
              onClick={() => {
                const target = ctxMenu.item
                setCtxMenu(null)
                void onSoftDeleteItem(target)
              }}
            >
              移入回收站
            </button>
          </div>
        )
      })()}
    </div>
  )
})
