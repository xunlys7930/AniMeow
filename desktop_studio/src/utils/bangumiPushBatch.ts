import type { BangumiDiffRow } from '../types'

export type BangumiPushRow = Pick<BangumiDiffRow, 'subjectId' | 'localAnimeId' | 'title'>
export type BangumiPushMode = 'running' | 'paused' | 'stopped'
export type BangumiPushIssue = { row: BangumiPushRow; message: string; skipped?: boolean }

export interface BangumiPushProgress {
  current: BangumiPushRow | null
  active?: BangumiPushRow[]
  completed?: Set<number>
  succeeded: number
  issues: BangumiPushIssue[]
}

export interface BangumiPushResult {
  succeeded: number
  issues: BangumiPushIssue[]
  ended: 'completed' | 'stopped' | 'blocked'
}

export function createBangumiPushControl() {
  let mode: BangumiPushMode = 'running'
  let wake: (() => void) | undefined

  return {
    get mode() { return mode },
    setMode(next: BangumiPushMode) {
      if (mode === 'stopped') return
      mode = next
      if (mode !== 'paused') wake?.()
    },
    async waitWhilePaused() {
      while (mode === 'paused') {
        await new Promise<void>(resolve => { wake = resolve })
        wake = undefined
      }
    }
  }
}

export function bangumiPushErrorMessage(error: unknown) {
  return error instanceof Error ? error.message : String(error)
}

export async function pushBangumiRows(
  rows: readonly BangumiPushRow[],
  push: (row: BangumiPushRow) => Promise<void>,
  control = createBangumiPushControl(),
  onProgress?: (progress: BangumiPushProgress) => void,
  concurrency = 4
): Promise<BangumiPushResult> {
  let succeeded = 0
  let ended: BangumiPushResult['ended'] = 'completed'
  const issues: BangumiPushIssue[] = []

  const pending = [...rows]
  const active = new Map<number, BangumiPushRow>()
  const completed = new Set<number>()
  const running = new Set<Promise<void>>()
  const report = () => onProgress?.({
    current: active.values().next().value ?? null, active: [...active.values()],
    completed: new Set(completed), succeeded, issues: [...issues]
  })
  async function submit(row: BangumiPushRow) {
    active.set(row.subjectId, row)
    report()
    try {
      await push(row)
      completed.add(row.subjectId)
      succeeded++
    } catch (error) {
      const message = bangumiPushErrorMessage(error)
      issues.push({ row, message })
      if (/HTTP (429|503)|授权已过期|账号已变化|尚未绑定|登录会话已失效|请先登录/.test(message)) ended = 'blocked'
    } finally {
      active.delete(row.subjectId)
      report()
    }
  }

  const limit = Math.max(1, Math.min(4, Math.floor(concurrency) || 1))
  while (pending.length && ended === 'completed') {
    if (control.mode === 'stopped') { ended = 'stopped'; break }
    const index = pending.findIndex(row => !active.has(row.subjectId))
    if (running.size >= limit || index < 0 || control.mode === 'paused') {
      // 暂停时先收齐在途结果，授权失效也能结束批次。
      if (running.size) await Promise.race(running)
      else await control.waitWhilePaused()
      continue
    }
    const job = submit(pending.splice(index, 1)[0]).finally(() => running.delete(job))
    running.add(job)
  }
  await Promise.all(running)
  issues.push(...pending.map(row => ({ row, message: '本次尚未提交', skipped: true })))
  return { succeeded, issues, ended }
}
