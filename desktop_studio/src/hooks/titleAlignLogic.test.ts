import { describe, expect, it } from 'vitest'
import type { TitleAlignCandidate, TitleAlignPreviewRow } from '../types'
import {
  computeTitleAlignCounts,
  deriveTitleAlignTopbarBadge,
  getFailedTitleAlignCandidates,
  getRemainingTitleAlignCandidates,
  isSafeBackdropClick,
  mergeDefaultSelectedKeys,
  mergeTitleAlignPreviewBatch
} from './titleAlignLogic'

function makeCandidate(workId: number, kind = 'anime'): TitleAlignCandidate {
  return {
    kind,
    workId,
    bangumiId: 1000 + workId,
    currentTitle: `标题 ${workId}`,
    currentOriginalTitle: `Orig ${workId}`,
    titleIsUserEdited: false
  }
}

function makeRow(
  workId: number,
  overrides: Partial<TitleAlignPreviewRow> = {}
): TitleAlignPreviewRow {
  return {
    kind: 'anime',
    workId,
    bangumiId: 1000 + workId,
    currentTitle: `旧标题 ${workId}`,
    currentOriginalTitle: '',
    titleIsUserEdited: false,
    status: 'ok',
    diffKind: 'title_changed',
    remoteTitleCn: `新标题 ${workId}`,
    remoteOriginalTitle: `Orig ${workId}`,
    canFillOriginalTitle: true,
    errorMessage: null,
    ...overrides
  }
}

describe('titleAlignLogic', () => {
  it('merges incoming preview rows incrementally and replaces failed retries in place', () => {
    const initial = [
      makeRow(1),
      makeRow(2, { status: 'failed', diffKind: 'failed', remoteTitleCn: null, errorMessage: '超时' }),
      makeRow(3, { diffKind: 'same', remoteTitleCn: '旧标题 3' })
    ]
    const retried = [
      makeRow(2, { status: 'ok', diffKind: 'title_changed', remoteTitleCn: '修复后标题 2' }),
      makeRow(4)
    ]

    const merged = mergeTitleAlignPreviewBatch(initial, retried)
    expect(merged.map((r) => r.workId)).toEqual([1, 2, 3, 4])
    expect(merged[1].status).toBe('ok')
    expect(merged[1].remoteTitleCn).toBe('修复后标题 2')
  })

  it('returns remaining and failed candidates accurately', () => {
    const candidates = [makeCandidate(1), makeCandidate(2), makeCandidate(3), makeCandidate(4)]
    const previewRows = [
      makeRow(1),
      makeRow(3, { status: 'failed', diffKind: 'failed', remoteTitleCn: null })
    ]

    expect(getRemainingTitleAlignCandidates(candidates, previewRows).map((c) => c.workId)).toEqual([
      2, 4
    ])
    expect(getFailedTitleAlignCandidates(candidates, previewRows).map((c) => c.workId)).toEqual([3])
  })

  it('defaults newly fetched actionable rows to selected while preserving manual deselections', () => {
    const prev = { 'anime:1': false }
    const rows = [
      makeRow(1),
      makeRow(2),
      makeRow(3, { diffKind: 'same', remoteTitleCn: '旧标题 3' })
    ]

    const next = mergeDefaultSelectedKeys(prev, rows, false)
    expect(next).toEqual({
      'anime:1': false,
      'anime:2': true
    })
  })

  it('computes counts with fallbackToOriginal toggled on and off', () => {
    const rows = [
      makeRow(1, { diffKind: 'title_changed', remoteTitleCn: '译名 1' }),
      makeRow(2, { diffKind: 'punctuation_only', remoteTitleCn: '旧标题 2！' }),
      makeRow(3, { diffKind: 'missing_cn', remoteTitleCn: null, remoteOriginalTitle: 'Orig 3' }),
      makeRow(4, { diffKind: 'same', remoteTitleCn: '旧标题 4' }),
      makeRow(5, { status: 'failed', diffKind: 'failed', remoteTitleCn: null })
    ]

    expect(computeTitleAlignCounts(rows, false)).toEqual({
      actionable: 2,
      titleChanged: 1,
      punctOnly: 1,
      failed: 1,
      missingCn: 1,
      same: 1
    })

    expect(computeTitleAlignCounts(rows, true).actionable).toBe(3)
  })

  it('derives topbar badge across scanning, paused, completed, and active viewing states', () => {
    const base = {
      scanMode: 'full' as const,
      scanProgress: { done: 12, total: 50 },
      previewRowCount: 12,
      remainingCount: 38,
      actionableCount: 5,
      failedCount: 0,
      modalOpen: false,
      isViewingTitleAlign: false
    }

    expect(
      deriveTitleAlignTopbarBadge({ ...base, scanStatus: 'idle' })
    ).toBeNull()

    expect(
      deriveTitleAlignTopbarBadge({
        ...base,
        scanStatus: 'scanning',
        modalOpen: true,
        isViewingTitleAlign: true
      })
    ).toBeNull()

    expect(
      deriveTitleAlignTopbarBadge({ ...base, scanStatus: 'scanning' })
    ).toMatchObject({
      kind: 'scanning',
      label: '标题对齐 12/50'
    })

    expect(
      deriveTitleAlignTopbarBadge({
        ...base,
        scanStatus: 'scanning',
        scanMode: 'retry_failed',
        scanProgress: { done: 2, total: 4 }
      })
    ).toMatchObject({
      kind: 'scanning',
      label: '标题对齐重试 2/4'
    })

    expect(
      deriveTitleAlignTopbarBadge({ ...base, scanStatus: 'stopped' })
    ).toMatchObject({
      kind: 'paused',
      label: '标题对齐已暂停 12/50'
    })

    expect(
      deriveTitleAlignTopbarBadge({ ...base, scanStatus: 'completed', actionableCount: 7 })
    ).toMatchObject({
      kind: 'ready',
      label: '标题对齐 · 7 待确认'
    })

    expect(
      deriveTitleAlignTopbarBadge({
        ...base,
        scanStatus: 'completed',
        actionableCount: 0,
        failedCount: 3
      })
    ).toMatchObject({
      kind: 'failed_only',
      label: '标题对齐 · 3 项失败'
    })

    expect(
      deriveTitleAlignTopbarBadge({
        ...base,
        scanStatus: 'completed',
        actionableCount: 0,
        failedCount: 0
      })
    ).toBeNull()
  })

  it('prevents backdrop close when pointerdown started inside modal content', () => {
    expect(isSafeBackdropClick(true, true)).toBe(true)
    expect(isSafeBackdropClick(false, true)).toBe(false)
    expect(isSafeBackdropClick(true, false)).toBe(false)
  })
})
