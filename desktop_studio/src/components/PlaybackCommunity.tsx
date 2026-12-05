import { useEffect, useRef, useState, type RefObject } from 'react'
import { studioApi } from '../api'
import type { PlaybackDiscussionEntry, PlaybackDiscussionKind, PlaybackDiscussionPage } from '../types'

function paintComments(
  canvas: HTMLCanvasElement, video: HTMLVideoElement,
  entries: PlaybackDiscussionEntry[]
) {
  const width = canvas.clientWidth
  const height = canvas.clientHeight
  const scale = Math.min(2, window.devicePixelRatio || 1)
  if (canvas.width !== Math.round(width * scale) || canvas.height !== Math.round(height * scale)) {
    canvas.width = Math.round(width * scale)
    canvas.height = Math.round(height * scale)
  }
  const ctx = canvas.getContext('2d')
  if (!ctx || !width || !height) return
  ctx.setTransform(scale, 0, 0, scale, 0, 0)
  ctx.clearRect(0, 0, width, height)
  ctx.font = '600 17px "Microsoft YaHei", sans-serif'
  ctx.lineWidth = 3
  ctx.strokeStyle = '#121219'
  ctx.fillStyle = '#fff'
  const now = video.currentTime * 1000
  const lanes = Math.max(1, Math.min(7, Math.floor(height * 0.42 / 25)))
  const occupied = new Set<number>()
  for (const entry of entries) {
    if (entry.time_ms == null || entry.unavailable || entry.spoiler) continue
    const age = now - entry.time_ms
    if (age < 0 || age > 6500) continue
    const lane = entry.id % lanes
    if (occupied.has(lane)) continue
    occupied.add(lane)
    const text = entry.content.slice(0, 120)
    const x = width - (width + ctx.measureText(text).width) * age / 6500
    const y = 52 + lane * 25
    ctx.strokeText(text, x, y)
    ctx.fillText(text, x, y)
  }
}

interface Props {
  subjectId: number
  episodeId: number
  videoRef: RefObject<HTMLVideoElement | null>
}

export function PlaybackCommunity({ subjectId, episodeId, videoRef }: Props) {
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const [drawer, setDrawer] = useState(false)
  const [danmaku, setDanmaku] = useState(false)
  const [bucket, setBucket] = useState(0)
  const [comments, setComments] = useState<PlaybackDiscussionEntry[]>([])
  const [messages, setMessages] = useState<PlaybackDiscussionEntry[]>([])
  const [cursor, setCursor] = useState<number | null>(null)
  const [pending, setPending] = useState(false)
  const [draft, setDraft] = useState('')
  const [kind, setKind] = useState<PlaybackDiscussionKind>('comment')
  const [spoiler, setSpoiler] = useState(false)
  const [status, setStatus] = useState('')
  const [streamStatus, setStreamStatus] = useState('')
  const [retry, setRetry] = useState(0)
  const [refreshComments, setRefreshComments] = useState(0)
  const request = useRef<{ content: string; kind: PlaybackDiscussionKind; spoiler: boolean; id: string; at: number } | undefined>(undefined)
  const inFlight = useRef(false)

  useEffect(() => {
    const video = videoRef.current
    if (!danmaku || !video) return
    function sync() {
      setBucket(Math.min(86_400_000, Math.floor((video?.currentTime ?? 0) / 60) * 60_000))
    }
    sync()
    video.addEventListener('timeupdate', sync)
    return () => video.removeEventListener('timeupdate', sync)
  }, [danmaku, videoRef])

  useEffect(() => {
    if (!danmaku) return
    let cancelled = false
    const fromMs = Math.max(0, bucket - 60_000)
    const starts = fromMs === bucket ? [bucket] : [fromMs, bucket]
    void Promise.all(starts.map(async start => {
      const items: PlaybackDiscussionEntry[] = []
      let beforeId: number | undefined
      for (let page = 0; page < 3; page += 1) {
        const rows = await studioApi.playbackDiscussion<PlaybackDiscussionPage>({
          subjectId, episodeId, kind: 'danmaku', fromMs: start, beforeId
        })
        items.push(...rows.items)
        beforeId = rows.next_before_id ?? undefined
        if (!beforeId || cancelled) break
      }
      return items
    })).then(pages => {
      if (cancelled) return
      setMessages(pages.flat())
      setStreamStatus('')
    }).catch(error => {
      if (cancelled) return
      console.warn('读取播放弹幕失败', error)
      setMessages([])
      setStreamStatus('弹幕暂时无法读取')
    })
    return () => { cancelled = true }
  }, [bucket, subjectId, episodeId, danmaku, retry])

  useEffect(() => {
    const video = videoRef.current
    const canvas = canvasRef.current
    if (!danmaku || !video || !canvas) return
    let frame = 0
    function paint() {
      paintComments(canvas!, video!, messages)
      frame = window.requestAnimationFrame(paint)
    }
    paint()
    return () => window.cancelAnimationFrame(frame)
  }, [danmaku, videoRef, messages])

  useEffect(() => {
    if (!drawer) return
    let cancelled = false
    void studioApi.playbackDiscussion<PlaybackDiscussionPage>({ subjectId, episodeId, kind: 'comment' })
      .then(page => {
        if (cancelled) return
        setComments(page.items)
        setCursor(page.next_before_id)
        setStatus('')
      })
      .catch(error => {
        if (cancelled) return
        console.warn('读取单集讨论失败', error)
        setStatus('讨论暂时无法读取，可以重试。')
      })
    return () => { cancelled = true }
  }, [drawer, subjectId, episodeId, refreshComments])

  async function loadOlder() {
    if (cursor == null || inFlight.current) return
    inFlight.current = true
    setPending(true)
    try {
      const page = await studioApi.playbackDiscussion<PlaybackDiscussionPage>({
        subjectId, episodeId, kind: 'comment', beforeId: cursor
      })
      setComments(previous => [...previous, ...page.items])
      setCursor(page.next_before_id)
    } catch (error) {
      console.warn('读取较早的讨论失败', error)
      setStatus('暂时无法加载更多，可以重试。')
    } finally {
      setPending(false)
      inFlight.current = false
    }
  }

  async function post() {
    const content = draft.trim()
    if (!content || inFlight.current) return
    inFlight.current = true
    setPending(true)
    try {
      const old = request.current
      const submission = old?.content === content && old.kind === kind && old.spoiler === spoiler
        ? old : { content, kind, spoiler, id: crypto.randomUUID(), at: Math.round((videoRef.current?.currentTime ?? 0) * 1000) }
      request.current = submission
      const result = await studioApi.playbackDiscussion<PlaybackDiscussionEntry>({
        subjectId, episodeId, kind,
        post: { content, clientId: submission.id, timeMs: kind === 'danmaku' ? submission.at : undefined, spoiler }
      })
      request.current = undefined
      setDraft('')
      setStatus('已发送')
      if (kind === 'comment') setComments(previous => [result, ...previous.filter(row => row.id !== result.id)])
      else setMessages(previous => [result, ...previous.filter(row => row.id !== result.id)])
    } catch (error) {
      setStatus(typeof error === 'string' ? error : '发送失败，内容已保留，可以重试。')
    } finally {
      inFlight.current = false
      setPending(false)
    }
  }

  return (
    <>
      {danmaku && <canvas className="playback-danmaku" ref={canvasRef} aria-hidden="true" />}
      <div className="playback-community-actions">
        <button type="button" aria-pressed={danmaku} onClick={() => setDanmaku(value => !value)}>弹幕{danmaku ? '开' : '关'}</button>
        <button type="button" aria-expanded={drawer} onClick={() => setDrawer(value => !value)}>本集讨论</button>
        {danmaku && streamStatus && <button type="button" onClick={() => setRetry(value => value + 1)}>{streamStatus} · 重试</button>}
      </div>
      {drawer && <section className="playback-discussion" aria-label="本集讨论">
        <header>
          <strong>本集讨论</strong>
          <button type="button" onClick={() => setRefreshComments(value => value + 1)}>刷新</button>
          <button type="button" onClick={() => setDrawer(false)}>关闭</button>
        </header>
        <div className="playback-discussion-list">
          {comments.map(comment => <article key={comment.id}>
            <strong>{comment.author?.nickname || '番友'}</strong>
            {comment.unavailable ? <p>这条内容暂时不可见</p> : comment.spoiler
              ? <details><summary>含剧透，点击查看</summary><p>{comment.content}</p></details> : <p>{comment.content}</p>}
          </article>)}
          {cursor != null && <button type="button" disabled={pending} onClick={() => void loadOlder()}>查看更多</button>}
          {comments.length === 0 && <p>还没有看见讨论。</p>}
        </div>
        <form onSubmit={event => { event.preventDefault(); void post() }}>
          <select aria-label="发送类型" disabled={pending} value={kind}
            onChange={event => setKind(event.currentTarget.value as PlaybackDiscussionKind)}>
            <option value="comment">讨论</option><option value="danmaku">弹幕</option>
          </select>
          <input aria-label="本集互动内容" value={draft} disabled={pending}
            maxLength={kind === 'danmaku' ? 120 : 1000} onChange={event => setDraft(event.currentTarget.value)} />
          <label><input type="checkbox" checked={spoiler} disabled={pending}
            onChange={event => setSpoiler(event.currentTarget.checked)} />含剧透</label>
          <button type="submit" disabled={pending || !draft.trim()}>发送</button>
        </form>
        {status && <p role="status">{status}</p>}
      </section>}
    </>
  )
}
