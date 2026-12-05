import { type ReactNode, type RefObject, useState } from 'react'
import { CoverImage } from './CoverImage'
import { IconButton, PlayerIcon } from './PlayerIcon'
import { PLAYER_RATES, formatPlaybackTime } from '../utils/playbackControls'
import { usePlaybackLoop } from '../hooks/usePlaybackLoop'

interface AudioListeningStageProps {
  mediaRef: RefObject<HTMLVideoElement | HTMLAudioElement | null>
  src: string
  title: string
  workTitle?: string
  coverUrl?: string
  currentTime: number
  rate: number
  onRateChange: (rate: number) => void
  onTimeChange: (seconds: number) => void
  onOpenExternal: () => void
  onAttachScript: () => void
  onError: (message: string) => void
  extraControls?: ReactNode
}

export function AudioListeningStage({
  mediaRef, src, title, workTitle, coverUrl, currentTime, rate, onRateChange,
  onTimeChange, onOpenExternal, onAttachScript, onError, extraControls
}: AudioListeningStageProps) {
  const [playing, setPlaying] = useState(false)
  const [duration, setDuration] = useState(0)
  const loop = usePlaybackLoop(mediaRef, src, onError)

  function seek(seconds: number) {
    const audio = mediaRef.current
    if (audio && duration > 0) audio.currentTime = Math.min(duration, Math.max(0, seconds))
  }

  function togglePlay() {
    const audio = mediaRef.current
    if (!audio) return
    if (!audio.paused) {
      audio.pause()
      return
    }
    void audio.play().catch((error: unknown) => {
      if (error instanceof DOMException && error.name === 'AbortError') return
      onError('暂时无法播放音声，请重试')
    })
  }

  return (
    <section className="listening-stage" aria-label="本地音声">
      <audio ref={element => { mediaRef.current = element }} src={src} autoPlay
        onTimeUpdate={event => {
          loop.update(event.currentTarget)
          onTimeChange(event.currentTarget.currentTime)
        }}
        onDurationChange={event => setDuration(Number.isFinite(event.currentTarget.duration) ? event.currentTarget.duration : 0)}
        onPlaying={() => setPlaying(true)} onPause={() => setPlaying(false)}
        onEnded={event => { if (!loop.onEnded(event.currentTarget)) setPlaying(false) }} onWaiting={() => setPlaying(false)}
        onError={() => onError('这个音声文件暂时播不了，可尝试用外部播放器打开')} />
      <div className={playing ? 'listening-record is-playing' : 'listening-record'} aria-hidden="true">
        <CoverImage coverUrl={coverUrl ?? ''} alt="" className="listening-record-cover"
          fallback={<div className="listening-record-cover"><PlayerIcon name="disc" /></div>} />
      </div>
      <div className="listening-metadata">
        <strong title={title}>{title}</strong>
        {workTitle && <span title={workTitle}>{workTitle}</span>}
      </div>
      <div className="listening-progress">
        <input type="range" min={0} max={duration} step={0.1} disabled={duration <= 0}
          aria-label="音声播放进度" aria-valuetext={formatPlaybackTime(currentTime)}
          value={Math.min(currentTime, duration)} onChange={event => seek(event.currentTarget.valueAsNumber)} />
        <div>
          <span>{formatPlaybackTime(currentTime)}</span>
          <span>{formatPlaybackTime(duration)}</span>
        </div>
      </div>
      <div className="listening-controls">
        <IconButton icon="rewind" label="后退 5 秒" onClick={() => seek(currentTime - 5)} />
        <IconButton icon={playing ? 'pause' : 'play'} label={playing ? '暂停' : '播放'} onClick={togglePlay} />
        <IconButton icon="forward" label="前进 5 秒" onClick={() => seek(currentTime + 5)} />
        <select className="btn" aria-label="音声播放倍速" value={rate} onChange={event => onRateChange(Number(event.currentTarget.value))}>
          {PLAYER_RATES.map(value => <option key={value} value={value}>{value}×</option>)}
        </select>
        <button type="button" className="btn" onClick={onOpenExternal}>外部打开</button>
        <button type="button" className="btn" onClick={onAttachScript}>挂载台本</button>
        <details><summary>循环片段</summary>{loop.controls}</details>
        {extraControls}
      </div>
    </section>
  )
}
