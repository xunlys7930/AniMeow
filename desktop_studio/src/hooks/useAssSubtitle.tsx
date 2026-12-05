import { useEffect, useRef, useState, type RefObject } from 'react'
import type JASSUB from 'jassub'

export function useAssSubtitle(videoRef: RefObject<HTMLVideoElement | null>, url: string | undefined, mediaKey?: string) {
  const [offset, setOffset] = useState(0)
  const [opacity, setOpacity] = useState(100)
  const [enabled, setEnabled] = useState(true)
  const [message, setMessage] = useState('')
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const renderer = useRef<JASSUB | null>(null)

  useEffect(() => {
    if (!url || !enabled) return
    const video = videoRef.current
    const canvas = canvasRef.current
    if (!video || !canvas) return
    let disposed = false
    let instance: JASSUB | undefined
    setMessage('正在加载特效字幕…')
    void import('jassub').then(async ({ default: AssRenderer }) => {
      if (disposed) return
      instance = new AssRenderer({
        video, canvas, subUrl: url, queryFonts: 'local',
        libassMemoryLimit: 96, libassGlyphLimit: 20000
      })
      renderer.current = instance
      await instance.ready
      if (!disposed) setMessage('')
    }).catch(error => {
      if (disposed) return
      console.warn('加载特效字幕失败', error)
      setMessage('特效字幕暂时无法显示，可尝试重新加载或用外部播放器打开。')
    })
    return () => {
      disposed = true
      renderer.current = null
      if (instance) void instance.destroy().catch(error => console.warn('关闭字幕绘制失败', error))
    }
  }, [videoRef, url, enabled, mediaKey])

  useEffect(() => {
    const instance = renderer.current
    if (!instance) return
    instance.timeOffset = -offset
    void instance.resize(true).catch(error => console.warn('调整字幕时间失败', error))
  }, [offset, message])

  const canvas = url && enabled && <canvas key={url} ref={canvasRef} className="cinema-ass-subtitles"
    style={{ opacity: opacity / 100 }} aria-hidden="true" />
  const controls = url && <details className="playback-ass-settings">
    <summary>特效字幕</summary>
    <label><input type="checkbox" checked={enabled} onChange={event => setEnabled(event.currentTarget.checked)} />显示字幕</label>
    <label>延后秒数 <input type="number" min={-10} max={10} step={0.1} value={offset}
      onChange={event => setOffset(Math.max(-10, Math.min(10, Number(event.currentTarget.value))))} /></label>
    <label>字幕透明度 <input type="range" min={25} max={100} value={opacity} step={5}
      onChange={event => setOpacity(event.currentTarget.valueAsNumber)} /></label>
    {enabled && message && <div role="status">{message}</div>}
  </details>
  return { canvas, controls }
}
