import { invoke } from '@tauri-apps/api/core'
import { useEffect, useState } from 'react'
import type { CuratorItem, WatchRecordRow } from '../types'
import { studioApi } from '../api'

type Round = {
  number: number
  lastId: string
  roundId: string
  dates: string[]
  total: number
  state: keyof typeof states
}
const states = { ACTIVE: '进行中', PAUSED: '已暂停', COMPLETED: '已完成', ENDED: '提前结束', CANCELLED: '已取消' }
const actions = {
  START: '开始重看',
  PAUSE: '暂停',
  RESUME: '继续',
  END: '提前结束',
  CANCEL: '取消本轮',
  MANUAL: '记录下一集',
  UNDO: '撤销上一集',
  PLAYBACK: '播放打卡'
}
type Action = keyof typeof actions
export const isVideo = (item?: CuratorItem | null) => item?.kind === 'anime' || item?.kind === 'live_action'
const changed = 'studio:rewatch'
function useRounds(item: CuratorItem | null | undefined) {
  const id = isVideo(item) ? item?.id : undefined
  const [data, set] = useState<{ id: number; rounds: Round[] }>()
  const [error, fail] = useState('')
  const [busy, wait] = useState(false)
  useEffect(() => {
    set(undefined)
    fail('')
    if (!id) return
    let version = 0
    const load = () => {
      const token = ++version
      invoke<Round[]>('rewatch_rounds', { animeId: id })
        .then((rounds) => {
          if (token === version) {
            set({ id, rounds })
            fail('')
          }
        })
        .catch((e) => {
          if (token === version) {
            set(undefined)
            fail(String(e))
          }
        })
    }
    load()
    window.addEventListener(changed, load)
    return () => {
      version++
      window.removeEventListener(changed, load)
    }
  }, [id])
  const rounds = data?.id === id ? data?.rounds : undefined
  const last = rounds?.at(-1)
  async function act(action: Action, episode?: number) {
    if (!rounds || busy || !id) throw Error('正在核对重看记录')
    wait(true)
    try {
      await invoke('rewatch_rounds', { animeId: id, lastId: last?.lastId ?? null, action, episode })
      window.dispatchEvent(new Event(changed))
    } finally {
      wait(false)
    }
  }
  return { rounds, last, act, busy, error }
}
export function useRoundPlayback(
  item: CuratorItem | null | undefined,
  normal: (id: number, n: number, automatic?: boolean) => Promise<void>
) {
  const { rounds, last, act, error } = useRounds(item)
  const active = last?.state === 'ACTIVE' || last?.state === 'PAUSED' ? last : null
  const target =
    !rounds || !item || active?.state === 'PAUSED'
      ? null
      : active
        ? { ...item, progressPrimary: active.dates.length, progressTotal: active.total }
        : item
  async function record(id: number, n: number, automatic?: boolean) {
    if (!target || target.id !== id) throw Error(error || '请核对重看轮次或继续已暂停的重看')
    if (active) await act('PLAYBACK', n)
    else if (n > target.progressPrimary) await normal(id, n, automatic)
    else throw Error('本集已记录，可在作品详情开始重看')
  }
  return { target, record, active, error }
}

export function Rewatch({ item }: { item: CuratorItem }) {
  const { rounds, last, act, busy, error } = useRounds(item)
  const [history, show] = useState<WatchRecordRow[]>()
  const [expanded, expand] = useState(false)
  useEffect(() => {
    let active = true
    show(undefined)
    if (expanded)
      studioApi
        .listWatchRecords(item.id)
        .then((rows) => {
          if (active) show(rows)
        })
        .catch((e) => {
          if (active) notice(String(e))
        })
    return () => {
      active = false
    }
  }, [item.id, item.progressPrimary, expanded])
  const [msg, notice] = useState('')
  const active = last?.state === 'ACTIVE',
    paused = last?.state === 'PAUSED'
  const buttons: Action[] = []
  if (active) buttons.push('MANUAL', 'PAUSE')
  if (paused) buttons.push('RESUME')
  if ((active || last?.state === 'COMPLETED') && last?.dates.length) buttons.push('UNDO')
  if (active || paused) buttons.push(last?.dates.length ? 'END' : 'CANCEL')
  else if (item.progressTotal > 0 && item.progressPrimary >= item.progressTotal) buttons.push('START')
  return (
    <section className="card-box round-card" style={{ padding: 12 }}>
      <strong>观看记录</strong>　首刷 {item.progressPrimary} / {item.progressTotal || '未知'}
      <details
        onToggle={(e) => {
          expand(e.currentTarget.open)
        }}
      >
        <summary>逐集打卡</summary>
        {history?.length === 0
          ? '没有明确的打卡时间'
          : history?.map((row) => (
              <div key={row.id}>
                第 {row.episode} 集 · {row.recordDate || '日期未知'}
              </div>
            ))}
      </details>
      {rounds
        ?.filter((r) => r.state !== 'CANCELLED')
        .map((r) => (
          <details key={r.roundId}>
            <summary>
              第 {r.number} 遍 · {r.dates.length} / {r.total} · {states[r.state]}
            </summary>
            {r.dates.map((date, i) => (
              <div key={i}>
                第 {i + 1} 集 · {new Date(date).toLocaleString()}
              </div>
            ))}
          </details>
        ))}
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 5, marginTop: 8 }}>
        {buttons.map((action) => (
          <button
            className="btn"
            key={action}
            disabled={!rounds || busy}
            onClick={() => {
              if (action === 'END' && !window.confirm('提前结束这轮重看？已打卡记录会保留。')) return
              notice('')
              act(action).catch((e) => notice(String(e)))
            }}
          >
            {actions[action]}
          </button>
        ))}
      </div>
      {(msg || error) && <small role="alert">{msg || error}</small>}
    </section>
  )
}
