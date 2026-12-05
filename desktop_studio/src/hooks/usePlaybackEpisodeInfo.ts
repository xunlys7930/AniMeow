import { useEffect, useState } from 'react'
import type { CuratorItem } from '../types'

interface EpisodeInfo {
  id: number
  number: number
  name: string
  description: string
}

interface BangumiEpisode {
  id?: number
  ep?: number
  sort?: number
  name_cn?: string
  name?: string
  desc?: string
}

export function playbackBangumiId(item: CuratorItem | null): string | undefined {
  if (!item) return undefined
  const primary = item.externalSource === 'bangumi' ? item.externalId : undefined
  const fromSyncKey = /^bangumi:(\d+)$/i.exec(item.syncKey ?? '')?.[1]
  return [primary, fromSyncKey, item.secondaryBangumiId].find(id => typeof id === 'string' && /^[1-9]\d*$/.test(id)) ?? undefined
}

async function fetchEpisodes(subjectId: string, signal: AbortSignal): Promise<Map<number, EpisodeInfo>> {
  const result = new Map<number, EpisodeInfo>()
  for (let offset = 0; ; offset += 100) {
    const endpoint = new URL('https://api.bgm.tv/v0/episodes')
    endpoint.search = new URLSearchParams({ subject_id: subjectId, type: '0', limit: '100', offset: String(offset) }).toString()
    const response = await fetch(endpoint, { signal, credentials: 'omit' })
    if (!response.ok) throw new Error('Bangumi HTTP ' + response.status)
    const page: { data: BangumiEpisode[]; total: number } = await response.json()
    if (!Array.isArray(page.data) || !Number.isSafeInteger(page.total)) throw new Error('分集响应格式异常')
    for (const row of page.data) {
      const number = row.ep ?? row.sort
      if (typeof number !== 'number' || number <= 0 || !Number.isFinite(number)) continue
      const name = row.name_cn?.trim() || row.name?.trim() || ''
      result.set(number, { id: typeof row.id === 'number' && Number.isSafeInteger(row.id) && row.id > 0 ? row.id : 0, number, name, description: row.desc?.trim() ?? '' })
    }
    if (offset + page.data.length >= page.total || page.data.length === 0) return result
  }
}

export function usePlaybackEpisodeInfo(item: CuratorItem | null) {
  const subjectId = playbackBangumiId(item)
  const [retry, setRetry] = useState(0)
  const [outcome, setOutcome] = useState<{
    subjectId: string
    retry: number
    episodes?: Map<number, EpisodeInfo>
    failed?: boolean
  }>()
  useEffect(() => {
    if (!subjectId) return
    const controller = new AbortController()
    let cancelled = false
    const timer = window.setTimeout(() => controller.abort(), 12_000)
    void fetchEpisodes(subjectId, controller.signal).then(episodes => {
      if (!cancelled) setOutcome({ subjectId, retry, episodes })
    }).catch(error => {
      if (cancelled) return
      console.warn('读取分集资料失败', error)
      setOutcome({ subjectId, retry, failed: true })
    }).finally(() => window.clearTimeout(timer))
    return () => {
      cancelled = true
      window.clearTimeout(timer)
      controller.abort()
    }
  }, [subjectId, retry])
  const current = outcome?.subjectId === subjectId && outcome?.retry === retry ? outcome : undefined
  return {
    subjectId,
    episodes: current?.episodes,
    failed: current?.failed,
    loading: !!subjectId && !current,
    retry: () => setRetry(value => value + 1)
  }
}
