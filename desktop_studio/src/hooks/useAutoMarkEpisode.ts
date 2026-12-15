import { useRef } from 'react'
import type { CuratorItem } from '../types'

export function reachedWatchThreshold(played: TimeRanges, duration: number): boolean {
  if (!Number.isFinite(duration) || duration < 30) return false
  let watched = 0
  for (let index = 0; index < played.length; index += 1) {
    watched += Math.max(0, Math.min(duration, played.end(index)) - Math.max(0, played.start(index)))
  }
  return watched >= duration * 0.9
}

export function useAutoMarkEpisode({
  mediaKey, target, episode, enabled, record
}: {
  mediaKey: string | undefined
  target: CuratorItem | null
  episode: number | null | undefined
  enabled: boolean
  record: (id: number, episode: number, automatic?: boolean) => Promise<void>
}) {
  const attempted = useRef('')
  return (media: HTMLVideoElement) => {
    if (!enabled || !mediaKey || !target || (target.kind !== 'anime' && target.kind !== 'live_action') ||
      episode == null || !Number.isSafeInteger(episode) || episode !== target.progressPrimary + 1 ||
      (target.progressTotal > 0 && episode > target.progressTotal)) return
    const identity = mediaKey + ':' + target.id + ':' + episode
    if (attempted.current === identity || !reachedWatchThreshold(media.played, media.duration)) return
    attempted.current = identity
    void record(target.id, episode, true).catch(error => console.warn('自动记集失败，仍可手动记录', error))
  }
}
