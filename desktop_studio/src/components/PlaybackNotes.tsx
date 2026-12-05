import { useRef, useState } from 'react'
import { studioApi } from '../api'
import type { CellPatch, CuratorItem } from '../types'
import { formatPlaybackTime } from '../utils/playbackControls'

interface DraftLine { seconds: number; text: string }

export function PlaybackNotes({
  work, episode, keySuffix, getTime
}: { work: CuratorItem; episode?: number | null; keySuffix: string; getTime: () => number }) {
  const key = `animeow_studio_playback_notes_v1:${work.kind}:${work.id}:${keySuffix}`
  const [lines, setLines] = useState<DraftLine[]>(() => {
    try {
      const saved = JSON.parse(localStorage.getItem(key) ?? '[]')
      return Array.isArray(saved) ? saved.filter(line => line && Number.isFinite(line.seconds) && typeof line.text === 'string') : []
    } catch (error) {
      console.warn('读取审片笔记失败', error)
      return []
    }
  })
  const [text, setText] = useState('')
  const [saving, setSaving] = useState(false)
  const inFlight = useRef(false)
  const [message, setMessage] = useState('')

  function addLine() {
    const next = [...lines, { seconds: getTime(), text: text.trim() || '画面标记' }]
    try {
      localStorage.setItem(key, JSON.stringify(next))
      setLines(next)
      setText('')
      setMessage('')
    } catch (error) {
      console.warn('保存审片草稿失败', error)
      setMessage('草稿暂时未保存，请重试')
    }
  }

  async function send() {
    if (inFlight.current || !lines.length) return
    inFlight.current = true
    setSaving(true)
    setMessage('')
    try {
      await studioApi.saveCapture({
        workKind: work.kind, workId: work.id, workTitle: work.title, episodeHint: episode ?? null,
        note: lines.map(line => `[${formatPlaybackTime(line.seconds)}] ${line.text}`).join('\n'),
        appendToMemo: false
      })
      setLines([])
      setMessage('本集笔记已存入漫评')
      try {
        localStorage.removeItem(key)
      } catch (error) {
        console.warn('清理已发送的审片草稿失败', error)
        setMessage('笔记已存入漫评，本地草稿清理失败')
      }
    } catch (error) {
      console.warn('存入漫评失败', error)
      setMessage('存入漫评失败，草稿已保留')
    } finally {
      inFlight.current = false
      setSaving(false)
    }
  }

  return (
    <details className="playback-notes">
      <summary>审片笔记{lines.length ? `（${lines.length} 条）` : ''}</summary>
      <textarea aria-label="当前时间点笔记" placeholder="记下此处的画面或台词"
        maxLength={500} value={text} onChange={event => setText(event.currentTarget.value)} disabled={saving} />
      <button type="button" onClick={addLine} disabled={saving}>记录当前时间点</button>
      {!!lines.length && <>
        <ol>{lines.map((line, index) => <li key={index}><time>{formatPlaybackTime(line.seconds)}</time> {line.text}</li>)}</ol>
        <button type="button" onClick={() => void send()} disabled={saving}>存入漫评</button>
      </>}
      {message && <div role="status">{message}</div>}
    </details>
  )
}

interface FinishCardProps {
  work: CuratorItem | null
  episode?: number | null
  remaining: number
  clock: number
  autoNext?: boolean
  nextTitle?: string
  onNext?: () => void
  onCheckIn?: () => Promise<void>
  onUpdateCell: (patch: CellPatch) => Promise<void>
}

export function PlaybackFinishCard({
  work, episode, remaining, clock, autoNext, nextTitle, onNext, onCheckIn, onUpdateCell
}: FinishCardProps) {
  const [dismissed, setDismissed] = useState(false)
  const [review, setReview] = useState('')
  const [rating, setRating] = useState(work?.rawRating == null ? '' : String(work.rawRating))
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const pending = useRef(false)
  async function perform(operation: () => Promise<void>, success: string) {
    if (pending.current) return
    pending.current = true
    setBusy(true)
    setMessage('')
    try {
      await operation()
      setMessage(success)
    } catch (error) {
      console.warn('保存放映记录失败', error)
      setMessage('暂时无法保存，请重试')
    } finally {
      pending.current = false
      setBusy(false)
    }
  }
  if (dismissed) return null
  const secs = Math.max(0, Math.ceil(remaining))
  return (
    <aside className="playback-finish-card">
      <div className="playback-finish-header">
        <strong>{nextTitle ? `下一集 · ${nextTitle}` : (secs ? '本集即将结束' : '本集已结束')}</strong>
        <button type="button" aria-label="关闭片尾收尾台" onClick={() => setDismissed(true)}>关闭</button>
      </div>
      {onNext && <button type="button" onClick={onNext}>
        {autoNext && secs ? `${secs} 秒后自动连播 · 现在播放` : '播放下一集'}
      </button>}
      {onCheckIn && <button type="button" disabled={busy}
        onClick={() => void perform(onCheckIn, '已记录本集进度')}>记录本集进度</button>}
      {work && onCheckIn === undefined && episode != null && episode <= work.progressPrimary && <span>已记录本集进度</span>}
      {work && <details>
        <summary>写短评或改评分</summary>
        <textarea aria-label="本集短评" value={review} maxLength={500} placeholder="写下这集的感想"
          onChange={event => setReview(event.currentTarget.value)} />
        <button type="button" disabled={busy || !review.trim()} onClick={() => void perform(async () => {
          await studioApi.saveCapture({
            workKind: work.kind, workId: work.id, workTitle: work.title, episodeHint: episode ?? null,
            note: `本集短评 [${formatPlaybackTime(clock)}] ${review.trim()}`, appendToMemo: false
          })
          setReview('')
        }, '短评已存入漫评')}>保存短评</button>
        <form onSubmit={event => {
          event.preventDefault()
          if (rating === '') return
          const score = Number(rating)
          if (!Number.isFinite(score) || score < 0 || score > 100) return
          void perform(() => onUpdateCell({ kind: work.kind, id: work.id, rawRating: score }), '已更新评分')
        }}>
          <label>作品评分（0–100） <input type="number" min={0} max={100} required value={rating}
            onChange={event => setRating(event.currentTarget.value)} /></label>
          <button type="submit" disabled={busy}>保存评分</button>
        </form>
      </details>}
      {message && <div role="status">{message}</div>}
    </aside>
  )
}
