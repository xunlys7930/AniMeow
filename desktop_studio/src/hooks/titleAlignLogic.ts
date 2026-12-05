import type { TitleAlignCandidate, TitleAlignPreviewRow } from '../types'

export const TITLE_ALIGN_FETCH_BATCH_SIZE = 12
export const TITLE_ALIGN_PAGE_SIZE = 50

export type TitleAlignKindFilter = 'anime' | 'book' | 'game' | 'all'

export type TitleAlignDiffFilter =
  | 'actionable'
  | 'title_changed'
  | 'punctuation_only'
  | 'failed'
  | 'missing_cn'
  | 'same'

export type TitleAlignScanStatus = 'idle' | 'scanning' | 'stopped' | 'completed'

export type TitleAlignScanMode = 'full' | 'resume' | 'retry_failed' | null

export interface TitleAlignCounts {
  actionable: number
  titleChanged: number
  punctOnly: number
  failed: number
  missingCn: number
  same: number
}

export type TitleAlignTopbarBadge = {
  kind: 'scanning' | 'paused' | 'ready' | 'failed_only'
  label: string
  title: string
} | null

export function titleAlignItemKey(kind: string, workId: number): string {
  return `${kind}:${workId}`
}

export function resolveTitleAlignTargetTitle(
  row: TitleAlignPreviewRow,
  fallbackToOriginal: boolean
): string | null {
  const cn = row.remoteTitleCn?.trim()
  if (cn) return cn
  if (fallbackToOriginal) {
    const orig = row.remoteOriginalTitle?.trim()
    if (orig) return orig
  }
  return null
}

export function isTitleAlignRowActionable(
  row: TitleAlignPreviewRow,
  fallbackToOriginal: boolean
): boolean {
  if (row.status !== 'ok') return false
  const target = resolveTitleAlignTargetTitle(row, fallbackToOriginal)
  if (!target) return false
  return target !== row.currentTitle.trim()
}

export function getRemainingTitleAlignCandidates(
  candidates: TitleAlignCandidate[],
  previewRows: TitleAlignPreviewRow[]
): TitleAlignCandidate[] {
  const doneKeys = new Set(previewRows.map((r) => titleAlignItemKey(r.kind, r.workId)))
  return candidates.filter((c) => !doneKeys.has(titleAlignItemKey(c.kind, c.workId)))
}

export function getFailedTitleAlignCandidates(
  candidates: TitleAlignCandidate[],
  previewRows: TitleAlignPreviewRow[]
): TitleAlignCandidate[] {
  const failedKeys = new Set(
    previewRows
      .filter((r) => r.status === 'failed')
      .map((r) => titleAlignItemKey(r.kind, r.workId))
  )
  return candidates.filter((c) => failedKeys.has(titleAlignItemKey(c.kind, c.workId)))
}

export function mergeTitleAlignPreviewBatch(
  existingRows: TitleAlignPreviewRow[],
  incomingRows: TitleAlignPreviewRow[]
): TitleAlignPreviewRow[] {
  const indexByKey = new Map<string, number>()
  const next = existingRows.slice()
  for (let i = 0; i < next.length; i++) {
    indexByKey.set(titleAlignItemKey(next[i].kind, next[i].workId), i)
  }
  for (const row of incomingRows) {
    const key = titleAlignItemKey(row.kind, row.workId)
    const idx = indexByKey.get(key)
    if (idx !== undefined) {
      next[idx] = row
    } else {
      indexByKey.set(key, next.length)
      next.push(row)
    }
  }
  return next
}

export function mergeDefaultSelectedKeys(
  prevSelected: Record<string, boolean>,
  rows: TitleAlignPreviewRow[],
  fallbackToOriginal: boolean
): Record<string, boolean> {
  let changed = false
  const next = { ...prevSelected }
  for (const row of rows) {
    const key = titleAlignItemKey(row.kind, row.workId)
    if (next[key] === undefined && isTitleAlignRowActionable(row, fallbackToOriginal)) {
      next[key] = true
      changed = true
    }
  }
  return changed ? next : prevSelected
}

export function computeTitleAlignCounts(
  previewRows: TitleAlignPreviewRow[],
  fallbackToOriginal: boolean
): TitleAlignCounts {
  let actionable = 0
  let titleChanged = 0
  let punctOnly = 0
  let failed = 0
  let missingCn = 0
  let same = 0
  for (const r of previewRows) {
    if (isTitleAlignRowActionable(r, fallbackToOriginal)) actionable += 1
    if (r.status === 'failed') {
      failed += 1
    } else if (r.diffKind === 'title_changed') {
      titleChanged += 1
    } else if (r.diffKind === 'punctuation_only') {
      punctOnly += 1
    } else if (r.diffKind === 'missing_cn') {
      missingCn += 1
    } else if (r.diffKind === 'same') {
      same += 1
    }
  }
  return { actionable, titleChanged, punctOnly, failed, missingCn, same }
}

export function deriveTitleAlignTopbarBadge(input: {
  scanStatus: TitleAlignScanStatus
  scanMode: TitleAlignScanMode
  scanProgress: { done: number; total: number }
  previewRowCount: number
  remainingCount: number
  actionableCount: number
  failedCount: number
  modalOpen: boolean
  isViewingTitleAlign: boolean
}): TitleAlignTopbarBadge {
  const {
    scanStatus,
    scanMode,
    scanProgress,
    previewRowCount,
    actionableCount,
    failedCount,
    modalOpen,
    isViewingTitleAlign
  } = input

  if (modalOpen && isViewingTitleAlign) {
    return null
  }

  const { done, total } = scanProgress

  if (scanStatus === 'scanning') {
    return {
      kind: 'scanning',
      label: scanMode === 'retry_failed' ? `标题对齐重试 ${done}/${total}` : `标题对齐 ${done}/${total}`,
      title: '标题对齐正在后台拉取对比，点击回到标题对齐面板'
    }
  }

  if (scanStatus === 'stopped' && previewRowCount > 0) {
    return {
      kind: 'paused',
      label: `标题对齐已暂停 ${done}/${total}`,
      title: '标题对齐已暂停并保留进度，点击继续拉取或查看已对比结果'
    }
  }

  if (scanStatus === 'completed') {
    if (actionableCount > 0) {
      return {
        kind: 'ready',
        label: `标题对齐 · ${actionableCount} 待确认`,
        title: '标题对齐对比已完成，点击查看并确认更新'
      }
    }
    if (failedCount > 0) {
      return {
        kind: 'failed_only',
        label: `标题对齐 · ${failedCount} 项失败`,
        title: '标题对齐对比已完成但存在拉取失败项，点击重试'
      }
    }
  }

  return null
}

export function isSafeBackdropClick(
  pointerDownOnBackdrop: boolean,
  targetIsCurrentTarget: boolean
): boolean {
  return pointerDownOnBackdrop && targetIsCurrentTarget
}
