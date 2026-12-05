import { useEffect, useRef, useState, type RefObject } from 'react'
import { formatPlaybackTime } from '../utils/playbackControls'

interface Match {
  anilist: number | { title: { native?: string; english?: string; romaji?: string } }
  filename: string
  similarity: number
  episode: number | string | null
  from: number
}

export function PlaybackFrameSearch({ videoRef, mediaKey }: {
  videoRef: RefObject<HTMLVideoElement | null>
  mediaKey?: string
}) {
  const [pending, setPending] = useState(false)
  const [results, setResults] = useState<Match[]>([])
  const [message, setMessage] = useState('')
  const request = useRef<AbortController | null>(null)
  useEffect(() => () => request.current?.abort(), [mediaKey])

  async function recognize() {
    const video = videoRef.current
    if (!video?.videoWidth || request.current) return
    const controller = new AbortController()
    request.current = controller
    const timer = window.setTimeout(() => controller.abort('timeout'), 15_000)
    setPending(true)
    setResults([])
    setMessage('')
    try {
      video.pause()
      const ratio = Math.min(1, 960 / video.videoWidth)
      const frame = document.createElement('canvas')
      frame.width = Math.max(1, Math.round(video.videoWidth * ratio))
      frame.height = Math.max(1, Math.round(video.videoHeight * ratio))
      const context = frame.getContext('2d')
      if (!context) throw new Error('读取不到当前画面')
      context.drawImage(video, 0, 0, frame.width, frame.height)
      const jpeg = await new Promise<Blob>((resolve, reject) => {
        frame.toBlob(blob => blob ? resolve(blob) : reject(new Error('无法生成画面')), 'image/jpeg', 0.82)
      })
      const form = new FormData()
      form.set('image', jpeg, 'frame.jpg')
      const response = await fetch('https://api.trace.moe/search?cutBorders&anilistInfo', {
        method: 'POST', body: form, credentials: 'omit', signal: controller.signal
      })
      if (!response.ok) throw new Error('识图服务响应 ' + response.status)
      const data = await response.json() as { result?: Match[] }
      const matches = data.result?.slice(0, 3) ?? []
      if (controller.signal.aborted) return
      setResults(matches)
      if (!matches.length) setMessage('暂时没有找到相似画面')
    } catch (error) {
      if (!controller.signal.aborted || controller.signal.reason === 'timeout') {
        console.warn('画面识图失败', error)
        setMessage('暂时无法识别，可以重试')
      }
    } finally {
      window.clearTimeout(timer)
      request.current = null
      setPending(false)
    }
  }

  return (
    <details className="playback-frame-search">
      <summary>画面识图</summary>
      <p>点击后会暂停播放并把当前一帧发送给 trace.moe 查询。</p>
      <button type="button" disabled={pending} onClick={() => void recognize()}>{pending ? '正在识别…' : '发送当前画面并识图'}</button>
      {message && <p role="status">{message}</p>}
      {!!results.length && <ol>{results.map((match, index) => {
        const title = typeof match.anilist === 'object' ? match.anilist.title : undefined
        const name = title?.native || title?.english || title?.romaji || match.filename
        return <li key={index}>{name} · {match.episode != null && `第 ${match.episode} 集 · `}{formatPlaybackTime(match.from)} · 相似度 {Math.round(match.similarity * 100)}%</li>
      })}</ol>}
    </details>
  )
}
