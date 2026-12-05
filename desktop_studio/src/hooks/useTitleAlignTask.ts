import { useCallback, useMemo, useRef, useState } from 'react'
import { studioApi } from '../api'
import type {
  TitleAlignBatchSummary,
  TitleAlignCandidate,
  TitleAlignCandidateList,
  TitleAlignPreviewRow
} from '../types'
import {
  TITLE_ALIGN_FETCH_BATCH_SIZE,
  TITLE_ALIGN_PAGE_SIZE,
  computeTitleAlignCounts,
  getFailedTitleAlignCandidates,
  getRemainingTitleAlignCandidates,
  isTitleAlignRowActionable,
  mergeDefaultSelectedKeys,
  mergeTitleAlignPreviewBatch,
  resolveTitleAlignTargetTitle,
  titleAlignItemKey,
  type TitleAlignCounts,
  type TitleAlignDiffFilter,
  type TitleAlignKindFilter,
  type TitleAlignScanMode,
  type TitleAlignScanStatus
} from './titleAlignLogic'

export interface UseTitleAlignTaskOptions {
  onLibraryDataChanged: () => Promise<void>
  onScanFinished?: (summary: {
    total: number
    actionable: number
    failed: number
    stopped: boolean
    message: string
  }) => void
}

export interface TitleAlignStatusSnapshot {
  scanStatus: TitleAlignScanStatus
  scanMode: TitleAlignScanMode
  scanProgress: { done: number; total: number }
  previewCount: number
  actionableCount: number
  failedCount: number
}

export interface TitleAlignTaskController {
  kindFilter: TitleAlignKindFilter
  candidateList: TitleAlignCandidateList | null
  loadingCandidates: boolean
  batches: TitleAlignBatchSummary[]
  latestRevertibleBatch: TitleAlignBatchSummary | null
  previewRows: TitleAlignPreviewRow[]
  scanStatus: TitleAlignScanStatus
  scanMode: TitleAlignScanMode
  scanProgress: { done: number; total: number }
  pausePending: boolean
  fallbackToOriginal: boolean
  fillEmptyOriginal: boolean
  diffFilter: TitleAlignDiffFilter
  searchText: string
  selectedKeys: Record<string, boolean>
  visibleLimit: number
  applying: boolean
  reverting: boolean
  notice: string | null
  error: string | null
  counts: TitleAlignCounts
  remainingCount: number
  ensureLoaded: () => Promise<void>
  changeKindFilter: (nextKind: TitleAlignKindFilter) => Promise<void>
  startFullScan: () => Promise<void>
  resumeScan: () => Promise<void>
  retryFailed: () => Promise<void>
  pauseScan: () => void
  clearResults: () => void
  setFallbackToOriginal: (value: boolean) => void
  setFillEmptyOriginal: (value: boolean) => void
  setDiffFilter: (value: TitleAlignDiffFilter) => void
  setSearchText: (value: string) => void
  setVisibleLimit: React.Dispatch<React.SetStateAction<number>>
  toggleRow: (row: TitleAlignPreviewRow) => void
  selectRows: (rows: TitleAlignPreviewRow[], checked: boolean) => void
  skipUserEdited: () => void
  applySelected: () => Promise<boolean>
  revertBatch: (batchId: string) => Promise<boolean>
  clearNotice: () => void
  clearError: () => void
  getStatusSnapshot: () => TitleAlignStatusSnapshot
}

export function useTitleAlignTask(
  options: UseTitleAlignTaskOptions
): TitleAlignTaskController {
  const onLibraryDataChangedRef = useRef(options.onLibraryDataChanged)
  onLibraryDataChangedRef.current = options.onLibraryDataChanged
  const onScanFinishedRef = useRef(options.onScanFinished)
  onScanFinishedRef.current = options.onScanFinished

  const [kindFilter, setKindFilter] = useState<TitleAlignKindFilter>('anime')
  const [candidateList, setCandidateList] = useState<TitleAlignCandidateList | null>(null)
  const [loadingCandidates, setLoadingCandidates] = useState(false)
  const [batches, setBatches] = useState<TitleAlignBatchSummary[]>([])
  const [previewRows, setPreviewRows] = useState<TitleAlignPreviewRow[]>([])
  const [scanStatus, setScanStatus] = useState<TitleAlignScanStatus>('idle')
  const [scanMode, setScanMode] = useState<TitleAlignScanMode>(null)
  const [scanProgress, setScanProgress] = useState<{ done: number; total: number }>({
    done: 0,
    total: 0
  })
  const [pausePending, setPausePending] = useState(false)

  const [fallbackToOriginal, setFallbackToOriginalState] = useState(false)
  const [fillEmptyOriginal, setFillEmptyOriginal] = useState(false)
  const [diffFilter, setDiffFilter] = useState<TitleAlignDiffFilter>('actionable')
  const [searchText, setSearchText] = useState('')
  const [selectedKeys, setSelectedKeys] = useState<Record<string, boolean>>({})
  const [visibleLimit, setVisibleLimit] = useState(TITLE_ALIGN_PAGE_SIZE)
  const [applying, setApplying] = useState(false)
  const [reverting, setReverting] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)

  const kindFilterRef = useRef<TitleAlignKindFilter>('anime')
  const candidateListRef = useRef<TitleAlignCandidateList | null>(null)
  const previewRowsRef = useRef<TitleAlignPreviewRow[]>([])
  const scanStatusRef = useRef<TitleAlignScanStatus>('idle')
  const scanModeRef = useRef<TitleAlignScanMode>(null)
  const scanProgressRef = useRef<{ done: number; total: number }>({ done: 0, total: 0 })
  const fallbackToOriginalRef = useRef(false)
  const fillEmptyOriginalRef = useRef(false)
  const selectedKeysRef = useRef<Record<string, boolean>>({})
  const applyingRef = useRef(false)
  const revertingRef = useRef(false)

  kindFilterRef.current = kindFilter
  candidateListRef.current = candidateList
  previewRowsRef.current = previewRows
  scanStatusRef.current = scanStatus
  scanModeRef.current = scanMode
  scanProgressRef.current = scanProgress
  fallbackToOriginalRef.current = fallbackToOriginal
  fillEmptyOriginalRef.current = fillEmptyOriginal
  selectedKeysRef.current = selectedKeys
  applyingRef.current = applying
  revertingRef.current = reverting

  const runTokenRef = useRef(0)
  const candidateLoadTokenRef = useRef(0)
  const stopRequestedRef = useRef(false)

  const counts = useMemo(
    () => computeTitleAlignCounts(previewRows, fallbackToOriginal),
    [previewRows, fallbackToOriginal]
  )

  const remainingCount = useMemo(
    () =>
      getRemainingTitleAlignCandidates(candidateList?.candidates ?? [], previewRows).length,
    [candidateList, previewRows]
  )

  const latestRevertibleBatch = useMemo(
    () => batches.find((b) => b.canRevert) ?? null,
    [batches]
  )

  const loadCandidatesAndBatches = useCallback(async (targetKind: TitleAlignKindFilter) => {
    const loadToken = ++candidateLoadTokenRef.current
    setLoadingCandidates(true)
    setError(null)
    try {
      const [candRes, batchRes] = await Promise.all([
        studioApi.titleAlignListCandidates(targetKind),
        studioApi.titleAlignListBatches()
      ])
      if (candidateLoadTokenRef.current !== loadToken) return
      candidateListRef.current = candRes
      setCandidateList(candRes)
      setBatches(batchRes)
    } catch (err) {
      if (candidateLoadTokenRef.current !== loadToken) return
      setError(err instanceof Error ? err.message : String(err))
    } finally {
      if (candidateLoadTokenRef.current === loadToken) {
        setLoadingCandidates(false)
      }
    }
  }, [])

  const ensureLoaded = useCallback(async () => {
    if (scanStatusRef.current === 'scanning' || previewRowsRef.current.length > 0) {
      if (scanStatusRef.current !== 'scanning') {
        try {
          const batchRes = await studioApi.titleAlignListBatches()
          setBatches(batchRes)
        } catch (err) {
          setError(err instanceof Error ? err.message : String(err))
        }
      }
      return
    }
    await loadCandidatesAndBatches(kindFilterRef.current)
  }, [loadCandidatesAndBatches])

  const changeKindFilter = useCallback(
    async (nextKind: TitleAlignKindFilter) => {
      if (nextKind === kindFilterRef.current) return
      if (scanStatusRef.current === 'scanning' || applyingRef.current || revertingRef.current) {
        return
      }
      runTokenRef.current += 1
      stopRequestedRef.current = false
      kindFilterRef.current = nextKind
      setKindFilter(nextKind)
      previewRowsRef.current = []
      setPreviewRows([])
      selectedKeysRef.current = {}
      setSelectedKeys({})
      scanProgressRef.current = { done: 0, total: 0 }
      setScanProgress({ done: 0, total: 0 })
      scanStatusRef.current = 'idle'
      setScanStatus('idle')
      scanModeRef.current = null
      setScanMode(null)
      setPausePending(false)
      setVisibleLimit(TITLE_ALIGN_PAGE_SIZE)
      setNotice(null)
      setError(null)
      await loadCandidatesAndBatches(nextKind)
    },
    [loadCandidatesAndBatches]
  )

  const runFetchForCandidates = useCallback(
    async (
      targets: TitleAlignCandidate[],
      opts: {
        mode: Exclude<TitleAlignScanMode, null>
        replaceExisting: boolean
        baseDone: number
        total: number
      }
    ) => {
      if (targets.length === 0) return
      if (scanStatusRef.current === 'scanning' || applyingRef.current || revertingRef.current) {
        return
      }

      const myToken = ++runTokenRef.current
      stopRequestedRef.current = false
      setPausePending(false)
      setError(null)
      setNotice(null)
      scanStatusRef.current = 'scanning'
      setScanStatus('scanning')
      scanModeRef.current = opts.mode
      setScanMode(opts.mode)

      const initialProg = { done: opts.baseDone, total: opts.total }
      scanProgressRef.current = initialProg
      setScanProgress(initialProg)

      let accumulated = opts.replaceExisting ? [] : previewRowsRef.current
      if (opts.replaceExisting) {
        previewRowsRef.current = []
        setPreviewRows([])
        selectedKeysRef.current = {}
        setSelectedKeys({})
        setVisibleLimit(TITLE_ALIGN_PAGE_SIZE)
      }

      try {
        for (let i = 0; i < targets.length; i += TITLE_ALIGN_FETCH_BATCH_SIZE) {
          if (runTokenRef.current !== myToken) return
          if (stopRequestedRef.current) break
          const slice = targets.slice(i, i + TITLE_ALIGN_FETCH_BATCH_SIZE)
          const batchRows = await studioApi.titleAlignFetchBatch(slice)
          if (runTokenRef.current !== myToken) return

          accumulated = mergeTitleAlignPreviewBatch(accumulated, batchRows)
          previewRowsRef.current = accumulated
          setPreviewRows(accumulated)

          const prog = {
            done: Math.min(opts.baseDone + i + slice.length, opts.total),
            total: opts.total
          }
          scanProgressRef.current = prog
          setScanProgress(prog)
          setSelectedKeys((prev) =>
            mergeDefaultSelectedKeys(prev, batchRows, fallbackToOriginalRef.current)
          )
        }

        if (runTokenRef.current !== myToken) return

        const finalRows = previewRowsRef.current
        const actionable = finalRows.filter((r) =>
          isTitleAlignRowActionable(r, fallbackToOriginalRef.current)
        ).length
        const failed = finalRows.filter((r) => r.status === 'failed').length

        setPausePending(false)
        scanModeRef.current = null
        setScanMode(null)

        if (stopRequestedRef.current) {
          scanStatusRef.current = 'stopped'
          setScanStatus('stopped')
          const message = `已暂停扫描，已保留已对比的 ${finalRows.length} 部结果`
          setNotice(message)
          onScanFinishedRef.current?.({
            total: finalRows.length,
            actionable,
            failed,
            stopped: true,
            message
          })
        } else {
          scanStatusRef.current = 'completed'
          setScanStatus('completed')
          const message = `对比完成：共 ${finalRows.length} 部，发现 ${actionable} 部可更新标题${
            failed > 0 ? `，${failed} 部拉取失败可重试` : ''
          }`
          setNotice(message)
          onScanFinishedRef.current?.({
            total: finalRows.length,
            actionable,
            failed,
            stopped: false,
            message
          })
        }
      } catch (err) {
        if (runTokenRef.current !== myToken) return
        setPausePending(false)
        scanModeRef.current = null
        setScanMode(null)
        const nextStatus: TitleAlignScanStatus =
          previewRowsRef.current.length > 0 ? 'stopped' : 'idle'
        scanStatusRef.current = nextStatus
        setScanStatus(nextStatus)
        setError(err instanceof Error ? err.message : String(err))
      }
    },
    []
  )

  const startFullScan = useCallback(async () => {
    const list = candidateListRef.current?.candidates ?? []
    if (list.length === 0) {
      setNotice('当前范围内没有已绑定 Bangumi 的作品')
      return
    }
    await runFetchForCandidates(list, {
      mode: 'full',
      replaceExisting: true,
      baseDone: 0,
      total: list.length
    })
  }, [runFetchForCandidates])

  const resumeScan = useCallback(async () => {
    const allCandidates = candidateListRef.current?.candidates ?? []
    if (allCandidates.length === 0) {
      setNotice('当前范围内没有已绑定 Bangumi 的作品')
      return
    }
    const remaining = getRemainingTitleAlignCandidates(
      allCandidates,
      previewRowsRef.current
    )
    if (remaining.length === 0) {
      scanStatusRef.current = 'completed'
      setScanStatus('completed')
      scanModeRef.current = null
      setScanMode(null)
      scanProgressRef.current = { done: allCandidates.length, total: allCandidates.length }
      setScanProgress({ done: allCandidates.length, total: allCandidates.length })
      return
    }
    await runFetchForCandidates(remaining, {
      mode: 'resume',
      replaceExisting: false,
      baseDone: allCandidates.length - remaining.length,
      total: allCandidates.length
    })
  }, [runFetchForCandidates])

  const retryFailed = useCallback(async () => {
    const allCandidates = candidateListRef.current?.candidates ?? []
    const targets = getFailedTitleAlignCandidates(allCandidates, previewRowsRef.current)
    if (targets.length === 0) return
    await runFetchForCandidates(targets, {
      mode: 'retry_failed',
      replaceExisting: false,
      baseDone: 0,
      total: targets.length
    })
  }, [runFetchForCandidates])

  const pauseScan = useCallback(() => {
    if (scanStatusRef.current !== 'scanning') return
    stopRequestedRef.current = true
    setPausePending(true)
  }, [])

  const clearResults = useCallback(() => {
    if (scanStatusRef.current === 'scanning' || applyingRef.current || revertingRef.current) {
      return
    }
    runTokenRef.current += 1
    stopRequestedRef.current = false
    previewRowsRef.current = []
    setPreviewRows([])
    selectedKeysRef.current = {}
    setSelectedKeys({})
    scanProgressRef.current = { done: 0, total: 0 }
    setScanProgress({ done: 0, total: 0 })
    scanStatusRef.current = 'idle'
    setScanStatus('idle')
    scanModeRef.current = null
    setScanMode(null)
    setPausePending(false)
    setVisibleLimit(TITLE_ALIGN_PAGE_SIZE)
    setNotice(null)
    setError(null)
  }, [])

  const setFallbackToOriginal = useCallback((value: boolean) => {
    fallbackToOriginalRef.current = value
    setFallbackToOriginalState(value)
  }, [])

  const toggleRow = useCallback((row: TitleAlignPreviewRow) => {
    const k = titleAlignItemKey(row.kind, row.workId)
    setSelectedKeys((prev) => ({ ...prev, [k]: !prev[k] }))
  }, [])

  const selectRows = useCallback((rows: TitleAlignPreviewRow[], checked: boolean) => {
    setSelectedKeys((prev) => {
      const next = { ...prev }
      for (const r of rows) {
        if (isTitleAlignRowActionable(r, fallbackToOriginalRef.current)) {
          next[titleAlignItemKey(r.kind, r.workId)] = checked
        }
      }
      return next
    })
  }, [])

  const skipUserEdited = useCallback(() => {
    setSelectedKeys((prev) => {
      const next = { ...prev }
      for (const r of previewRowsRef.current) {
        if (r.titleIsUserEdited) {
          next[titleAlignItemKey(r.kind, r.workId)] = false
        }
      }
      return next
    })
    setNotice('已取消勾选曾经手动修改过标题的作品')
  }, [])

  const applySelected = useCallback(async (): Promise<boolean> => {
    const targets = previewRowsRef.current.filter(
      (r) =>
        isTitleAlignRowActionable(r, fallbackToOriginalRef.current) &&
        Boolean(selectedKeysRef.current[titleAlignItemKey(r.kind, r.workId)])
    )
    if (targets.length === 0) return false

    applyingRef.current = true
    setApplying(true)
    setError(null)
    try {
      const items = targets.map((r) => {
        const targetTitle =
          resolveTitleAlignTargetTitle(r, fallbackToOriginalRef.current) ?? r.currentTitle
        return {
          kind: r.kind,
          workId: r.workId,
          expectedCurrentTitle: r.currentTitle,
          newTitle: targetTitle,
          newOriginalTitle:
            fillEmptyOriginalRef.current && r.canFillOriginalTitle
              ? r.remoteOriginalTitle ?? null
              : null
        }
      })
      const batch = await studioApi.titleAlignApply({
        kindFilter: kindFilterRef.current,
        items
      })
      const updatedMap = new Map(
        items.map((it) => [titleAlignItemKey(it.kind, it.workId), it])
      )
      setPreviewRows((prev) =>
        prev.map((row) => {
          const applied = updatedMap.get(titleAlignItemKey(row.kind, row.workId))
          if (!applied) return row
          return {
            ...row,
            currentTitle: applied.newTitle,
            currentOriginalTitle:
              applied.newOriginalTitle && !row.currentOriginalTitle.trim()
                ? applied.newOriginalTitle
                : row.currentOriginalTitle,
            diffKind:
              row.remoteTitleCn?.trim() === applied.newTitle ? 'same' : row.diffKind,
            canFillOriginalTitle: false
          }
        })
      )
      setSelectedKeys({})
      await onLibraryDataChangedRef.current()
      await loadCandidatesAndBatches(kindFilterRef.current)
      setNotice(`已完成 ${batch.appliedCount} 部作品标题对齐（支持随时一键撤销）`)
      return true
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err))
      return false
    } finally {
      applyingRef.current = false
      setApplying(false)
    }
  }, [loadCandidatesAndBatches])

  const revertBatch = useCallback(
    async (batchId: string): Promise<boolean> => {
      revertingRef.current = true
      setReverting(true)
      setError(null)
      try {
        const res = await studioApi.titleAlignRevert(batchId)
        await onLibraryDataChangedRef.current()
        await loadCandidatesAndBatches(kindFilterRef.current)
        previewRowsRef.current = []
        setPreviewRows([])
        selectedKeysRef.current = {}
        setSelectedKeys({})
        scanProgressRef.current = { done: 0, total: 0 }
        setScanProgress({ done: 0, total: 0 })
        scanStatusRef.current = 'idle'
        setScanStatus('idle')
        setNotice(`已完整撤销 ${res.revertedCount} 部作品的标题改动`)
        return true
      } catch (err) {
        setError(err instanceof Error ? err.message : String(err))
        return false
      } finally {
        revertingRef.current = false
        setReverting(false)
      }
    },
    [loadCandidatesAndBatches]
  )

  const clearNotice = useCallback(() => setNotice(null), [])
  const clearError = useCallback(() => setError(null), [])

  const getStatusSnapshot = useCallback((): TitleAlignStatusSnapshot => {
    const rows = previewRowsRef.current
    const fb = fallbackToOriginalRef.current
    return {
      scanStatus: scanStatusRef.current,
      scanMode: scanModeRef.current,
      scanProgress: scanProgressRef.current,
      previewCount: rows.length,
      actionableCount: rows.filter((r) => isTitleAlignRowActionable(r, fb)).length,
      failedCount: rows.filter((r) => r.status === 'failed').length
    }
  }, [])

  return {
    kindFilter,
    candidateList,
    loadingCandidates,
    batches,
    latestRevertibleBatch,
    previewRows,
    scanStatus,
    scanMode,
    scanProgress,
    pausePending,
    fallbackToOriginal,
    fillEmptyOriginal,
    diffFilter,
    searchText,
    selectedKeys,
    visibleLimit,
    applying,
    reverting,
    notice,
    error,
    counts,
    remainingCount,
    ensureLoaded,
    changeKindFilter,
    startFullScan,
    resumeScan,
    retryFailed,
    pauseScan,
    clearResults,
    setFallbackToOriginal,
    setFillEmptyOriginal,
    setDiffFilter,
    setSearchText,
    setVisibleLimit,
    toggleRow,
    selectRows,
    skipUserEdited,
    applySelected,
    revertBatch,
    clearNotice,
    clearError,
    getStatusSnapshot
  }
}
