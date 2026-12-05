import { useEffect, useRef, useState, type RefObject } from 'react'
import { emitTo, listen } from '@tauri-apps/api/event'
import { getCurrentWindow } from '@tauri-apps/api/window'
import Hls from 'hls.js'
import { studioApi } from '../api'
import { startNativeWindowDragFromEvent, type MiniPlaybackSource } from '../utils/popout'
import { type VideoUpscaleMode } from '../utils/videoUpscaler'
import { IconButton } from './PlayerIcon'
import { UpscaledVideoStage } from './UpscaledVideoStage'

const label = 'popout-mini-playback'
const returnEvent = 'studio://mini-playback-return'

interface ReturnPoint {
  session: string
  time: number
  paused: boolean
}

export function useOpenMiniPlayback(
  videoRef: RefObject<HTMLVideoElement | null>, source: MiniPlaybackSource | undefined,
  onError: (message: string) => void
) {
  const latest = useRef(source)
  latest.current = source
  const opening = useRef(false)
  const cleanup = useRef<(() => void) | undefined>(undefined)

  useEffect(() => () => cleanup.current?.(), [])
  if (!source) return undefined

  return async function open() {
    const video = videoRef.current
    if (!video || !video.videoWidth || opening.current) return
    opening.current = true
    let listenReturn: (() => void) | undefined
    try {
      if (await studioApi.focusPopoutIfOpen(label)) {
        onError('迷你放映窗已打开，可先返回该窗口')
        return
      }
      const session = crypto.randomUUID()
      const query = new URLSearchParams({
        popout: 'mini-playback', session, src: source.src, name: source.title,
        hls: source.hls ? '1' : '0', seek: String(video.currentTime), playing: video.paused ? '0' : '1',
        rate: String(video.playbackRate), subtitle: source.subtitle ?? '', subtitleFormat: source.subtitleFormat ?? ''
      }).toString()
      cleanup.current?.()
      listenReturn = await listen<ReturnPoint>(returnEvent, ({ payload }) => {
        if (payload.session !== session) return
        listenReturn?.()
        const mainVideo = videoRef.current
        if (!mainVideo || latest.current?.src !== source.src) return
        if (Number.isFinite(payload.time) && payload.time >= 0) {
          mainVideo.currentTime = Number.isFinite(mainVideo.duration) ? Math.min(mainVideo.duration, payload.time) : payload.time
        }
        if (!payload.paused) void mainVideo.play().catch(() => onError('点播放即可从迷你放映窗的位置继续'))
      })
      cleanup.current = listenReturn
      await studioApi.openPopoutWindow({ label, title: source.title, query, width: 480, height: 330 })
      if (videoRef.current === video && latest.current?.src === source.src) video.pause()
      if (document.fullscreenElement) await document.exitFullscreen()
    } catch (error) {
      listenReturn?.()
      console.warn('打开迷你放映窗失败', error)
      onError('暂时无法打开迷你放映窗')
    } finally {
      opening.current = false
    }
  }
}

export function MiniPlaybackWindow({
  source, session, seek, startPlaying, initialRate
}: {
  source: MiniPlaybackSource; session: string; seek: number; startPlaying: boolean; initialRate: number
}) {
  const videoRef = useRef<HTMLVideoElement>(null)
  const [mode, setMode] = useState<VideoUpscaleMode>('off')
  const [rate, setRate] = useState(initialRate)
  const [message, setMessage] = useState('')
  const closing = useRef(false)

  async function close() {
    if (closing.current) return
    closing.current = true
    const video = videoRef.current
    try {
      await emitTo('main', returnEvent, { session, time: video?.currentTime ?? seek, paused: video?.paused ?? true })
      await getCurrentWindow().destroy()
    } catch (error) {
      closing.current = false
      console.warn('返回主放映厅失败', error)
      setMessage('暂时无法返回主窗口')
    }
  }

  useEffect(() => {
    let cleanup: (() => void) | undefined
    let disposed = false
    void getCurrentWindow().onCloseRequested(event => {
      event.preventDefault()
      void close()
    }).then(unlisten => {
      if (disposed) unlisten()
      else cleanup = unlisten
    }).catch(error => console.warn('无法监听迷你放映窗关闭', error))
    return () => { disposed = true; cleanup?.() }
  }, [session, seek])

  useEffect(() => {
    const video = videoRef.current
    if (!video) return
    function restore() {
      if (!video) return
      if (seek > 0) video.currentTime = Number.isFinite(video.duration) ? Math.min(video.duration, seek) : seek
      if (startPlaying) void video.play().catch(() => setMessage('点播放即可续看'))
    }
    video.addEventListener('loadedmetadata', restore, { once: true })
    const hls = source.hls && Hls.isSupported() ? new Hls() : null
    if (hls) {
      hls.attachMedia(video)
      hls.loadSource(source.src)
      hls.on(Hls.Events.ERROR, (_, data) => { if (data.fatal) setMessage('这一集暂时播不了') })
    } else {
      video.src = source.src
    }
    return () => {
      video.removeEventListener('loadedmetadata', restore)
      hls?.destroy()
    }
  }, [seek, source.src, source.hls, startPlaying])
  useEffect(() => { if (videoRef.current) videoRef.current.playbackRate = rate }, [rate])

  return (
    <main className="mini-playback-window">
      <header onMouseDown={startNativeWindowDragFromEvent}>
        <span title={source.title}>{source.title}</span>
        <IconButton icon="close" label="返回主放映厅" onClick={() => void close()} />
      </header>
      <div className="mini-playback-body">
        <UpscaledVideoStage videoRef={videoRef} mode={mode} onModeChange={setMode} active mediaKey={session}
          playbackRate={rate} onPlaybackRateChange={setRate}
          assSubtitleUrl={source.subtitleFormat === 'ass' ? source.subtitle ?? undefined : undefined}
          overlay={message && <div className="screening-capture-toast" role="status">{message}</div>}>
          <video ref={videoRef} crossOrigin="anonymous" onError={() => setMessage('这一集暂时播不了')}>
            {source.subtitle && source.subtitleFormat !== 'ass' && <track kind="subtitles" src={source.subtitle} srcLang="zh" label="外挂字幕" default />}
          </video>
        </UpscaledVideoStage>
      </div>
    </main>
  )
}
