import { useEffect, useState, type CSSProperties } from 'react'
import { invoke } from '@tauri-apps/api/core'
import type { MediaCarrier, TagManageItem, WatchStatusItem } from '../types'

export const PRESET_SWATCH_COLORS: string[] = [
  '#2f6fed',
  '#2f8f5b',
  '#e07a24',
  '#d64545',
  '#7c4dff',
  '#0f8b8d',
  '#d94f8b',
  '#c58a18',
  '#52796f',
  '#4c5fd5'
]

export const TAXONOMY_CHANGED_EVENT = 'animeow:taxonomy-changed'

export function notifyTaxonomyChanged(): void {
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent(TAXONOMY_CHANGED_EVENT))
  }
}

export function argbIntToHex(argb: number | null | undefined): string | null {
  if (argb == null || !Number.isFinite(argb)) return null
  const unsigned = (Math.trunc(argb) >>> 0) & 0xffffff
  return `#${unsigned.toString(16).padStart(6, '0')}`
}

export function hexToArgbInt(hex: string): number | null {
  const clean = hex.trim().replace(/^#/, '')
  if (!/^[0-9a-fA-F]{6}$/.test(clean)) return null
  const rgb = Number.parseInt(clean, 16)
  return (0xff000000 | rgb) >>> 0
}

export function buildColorPillStyle(argb: number | null | undefined): CSSProperties | undefined {
  const hex = argbIntToHex(argb)
  if (!hex) return undefined
  return {
    background: `color-mix(in srgb, ${hex} 16%, transparent)`,
    borderColor: `color-mix(in srgb, ${hex} 46%, transparent)`,
    color: `color-mix(in srgb, ${hex} 72%, var(--text-primary))`
  }
}

export type StatusLane = 'active' | 'done' | 'planned' | 'hold' | 'custom'

const ACTIVE_STATUS_SET = new Set([
  '在看',
  '在读',
  '在玩',
  '在听',
  '追番',
  '追更',
  '观看中',
  '游玩中',
  '收听中',
  '进行中'
])
const DONE_STATUS_SET = new Set([
  '看完',
  '已看',
  '读完',
  '已读',
  '已玩',
  '已听',
  '通关',
  '已完成',
  '完结'
])
const PLANNED_STATUS_SET = new Set([
  '想看',
  '想读',
  '未看',
  '未读',
  '待看',
  '想玩',
  '想听',
  '计划',
  '计划看',
  '愿单'
])
const HOLD_STATUS_SET = new Set(['搁置', '暂搁', '暂停', '弃坑', '抛弃', '已弃'])

export function classifyStatusLane(rawStatus: string | null | undefined): StatusLane {
  const s = (rawStatus ?? '').trim()
  if (!s) return 'planned'
  if (ACTIVE_STATUS_SET.has(s)) return 'active'
  if (DONE_STATUS_SET.has(s)) return 'done'
  if (PLANNED_STATUS_SET.has(s)) return 'planned'
  if (HOLD_STATUS_SET.has(s)) return 'hold'
  return 'custom'
}

const DEFAULT_ANIME_BOOK_STATUSES = ['在看', '看完', '想看', '搁置', '弃坑']

export function statusOptionsFor(
  kind: MediaCarrier,
  currentStatus?: string,
  watchStatuses?: WatchStatusItem[]
): string[] {
  let base: string[]
  switch (kind) {
    case 'anime':
    case 'live_action':
    case 'book': {
      if (watchStatuses && watchStatuses.length > 0) {
        const seen = new Set<string>()
        const merged: string[] = []
        for (const ws of watchStatuses) {
          const name = ws.name.trim()
          if (name && !seen.has(name)) {
            seen.add(name)
            merged.push(name)
          }
        }
        for (const fallback of DEFAULT_ANIME_BOOK_STATUSES) {
          if (!seen.has(fallback)) {
            seen.add(fallback)
            merged.push(fallback)
          }
        }
        base = merged
      } else {
        base = [...DEFAULT_ANIME_BOOK_STATUSES]
      }
      break
    }
    case 'game':
      base = ['想玩', '在玩', '已玩', '搁置', '弃坑']
      break
    case 'audio':
      base = ['想听', '在听', '已听', '搁置', '弃坑']
      break
  }
  const cur = currentStatus?.trim()
  if (cur && !base.includes(cur)) {
    return [cur, ...base]
  }
  return base
}

export function computeAutoProgressStatus(
  kind: MediaCarrier,
  currentStatus: string,
  reachedEnd: boolean
): string {
  const cur = currentStatus.trim()
  if (kind === 'anime' || kind === 'book' || kind === 'live_action') {
    if (reachedEnd && (cur === '想看' || cur === '未看' || cur === '在看')) {
      return '看完'
    }
    if (!reachedEnd && (cur === '想看' || cur === '未看')) {
      return '在看'
    }
    return currentStatus
  }
  if (kind === 'game') {
    if (cur === '想玩' || cur === '未玩') {
      return '在玩'
    }
    return currentStatus
  }
  if (kind === 'audio') {
    if (reachedEnd && (cur === '想听' || cur === '未听' || cur === '在听')) {
      return '已听'
    }
    if (!reachedEnd && (cur === '想听' || cur === '未听')) {
      return '在听'
    }
    return currentStatus
  }
  return currentStatus
}

export function sortAvailableStatuses(
  entries: [string, number][],
  watchStatuses: WatchStatusItem[]
): [string, number][] {
  const orderMap = new Map<string, number>()
  watchStatuses.forEach((ws, idx) => {
    const name = ws.name.trim()
    if (name && !orderMap.has(name)) {
      orderMap.set(name, idx)
    }
  })
  return [...entries].sort((a, b) => {
    const oa = orderMap.get(a[0])
    const ob = orderMap.get(b[0])
    if (oa != null && ob != null) return oa - ob
    if (oa != null) return -1
    if (ob != null) return 1
    return b[1] !== a[1] ? b[1] - a[1] : a[0].localeCompare(b[0], 'zh-CN')
  })
}

export function sortAvailableTags(
  entries: [string, number][],
  tagMetaMap: Map<string, TagManageItem>
): [string, number][] {
  return [...entries].sort((a, b) => {
    const sa = tagMetaMap.get(a[0])?.sortOrder
    const sb = tagMetaMap.get(b[0])?.sortOrder
    if (sa != null && sb != null && sa !== sb) return sa - sb
    if (sa != null && sb == null) return -1
    if (sa == null && sb != null) return 1
    return b[1] !== a[1] ? b[1] - a[1] : a[0].localeCompare(b[0], 'zh-CN')
  })
}

export function useWatchStatuses(external?: WatchStatusItem[]): WatchStatusItem[] {
  const [localList, setLocalList] = useState<WatchStatusItem[]>([])

  useEffect(() => {
    if (external !== undefined) return
    let active = true
    const load = () => {
      invoke<WatchStatusItem[]>('watch_statuses_list')
        .then((rows) => {
          if (active) setLocalList(rows)
        })
        .catch((err) => {
          console.warn('[taxonomy] 加载自定义状态列表失败:', err)
        })
    }
    load()
    window.addEventListener(TAXONOMY_CHANGED_EVENT, load)
    return () => {
      active = false
      window.removeEventListener(TAXONOMY_CHANGED_EVENT, load)
    }
  }, [external])

  return external ?? localList
}
