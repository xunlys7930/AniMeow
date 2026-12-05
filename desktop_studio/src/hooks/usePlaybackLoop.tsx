import { useState, type RefObject } from 'react'
import { formatPlaybackTime } from '../utils/playbackControls'

type Point = { mediaKey: string; a: number; b?: number }

export function usePlaybackLoop(
  mediaRef: RefObject<HTMLMediaElement | null>,
  mediaKey: string,
  onError: (message: string) => void
) {
  const [selection, setSelection] = useState<Point>()
  const point = selection?.mediaKey === mediaKey ? selection : undefined
  const enabled = point?.b !== undefined

  function setA() {
    const media = mediaRef.current
    if (!media || !Number.isFinite(media.duration)) return
    setSelection({ mediaKey, a: media.currentTime })
  }

  function setB() {
    const media = mediaRef.current
    if (!media || !point || !Number.isFinite(media.duration)) return
    if (media.currentTime - point.a < 0.1) {
      onError('B 点需要在 A 点之后')
      return
    }
    setSelection({ ...point, b: media.currentTime })
    media.currentTime = point.a
  }

  function update(media: HTMLMediaElement) {
    if (point?.b !== undefined && media.currentTime >= point.b) media.currentTime = point.a
  }

  function onEnded(media: HTMLMediaElement): boolean {
    if (point?.b === undefined || point.b > media.duration) return false
    media.currentTime = point.a
    void media.play().catch(error => {
      console.warn('继续片段循环失败', error)
      onError('片段暂时无法继续循环')
    })
    return true
  }

  const controls = (
    <fieldset className="playback-loop-settings">
      <legend>A–B 片段循环</legend>
      <button type="button" onClick={setA}>设 A 点{point ? ' ' + formatPlaybackTime(point.a) : ''}</button>
      <button type="button" onClick={setB} disabled={!point}>设 B 点{point?.b !== undefined ? ' ' + formatPlaybackTime(point.b) : ''}</button>
      {point && <button type="button" onClick={() => setSelection(undefined)}>清除片段</button>}
    </fieldset>
  )
  return { enabled, update, onEnded, controls }
}
