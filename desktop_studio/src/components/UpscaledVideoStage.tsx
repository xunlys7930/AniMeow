import React, { useEffect, useRef, useState } from 'react'
import { PLAYER_RATES, formatPlaybackTime } from '../utils/playbackControls'
import { IconButton, PlayerIcon } from './PlayerIcon'
import { PlaybackSkipSettings, readPlaybackSkips } from './PlaybackSkipSettings'
import { PlaybackFrameSearch } from './PlaybackFrameSearch'
import { PlaybackPictureSettings, type PlaybackPicture } from './PlaybackPictureSettings'
import { useAssSubtitle } from '../hooks/useAssSubtitle'
import { usePlaybackLoop } from '../hooks/usePlaybackLoop'
import { VIDEO_UPSCALE_OPTIONS, VideoUpscaleMode, WebGlVideoUpscaler } from '../utils/videoUpscaler'

interface UpscaledVideoStageProps {
  videoRef: React.RefObject<HTMLVideoElement | null>
  canvasRef?: React.RefObject<HTMLCanvasElement | null>
  mode: VideoUpscaleMode
  active: boolean
  onStatusChange?: (status: string) => void
  mediaKey?: string
  skipWorkKey?: string
  playbackRate: number
  onPlaybackRateChange: (rate: number) => void
  onModeChange: (mode: VideoUpscaleMode) => void
  episodes?: { previous?: () => void; next?: () => void }
  onCapture?: () => void
  onEnded?: () => void
  onMiniWindow?: () => void
  assSubtitleUrl?: string
  onPlaybackTime?: (video: HTMLVideoElement) => void
  renderEnding?: (currentTime: number, remaining: number) => React.ReactNode
  onSubtitle?: () => void
  settings?: React.ReactNode
  overlay?: React.ReactNode
  children: React.ReactNode
  className?: string
  style?: React.CSSProperties
}

type Menu = 'quality' | 'speed' | 'settings'

export const UpscaledVideoStage: React.FC<UpscaledVideoStageProps> = ({
  videoRef,
  canvasRef: externalCanvasRef,
  mode,
  active,
  onStatusChange,
  mediaKey, skipWorkKey, playbackRate, onPlaybackRateChange, onModeChange,
  episodes, onCapture, onEnded, onMiniWindow, assSubtitleUrl, onPlaybackTime, renderEnding, onSubtitle, settings, overlay,
  children,
  className,
  style
}) => {
  const assSubtitle = useAssSubtitle(videoRef, assSubtitleUrl, mediaKey)
  const pictureRef = useRef<HTMLDivElement>(null)
  const [picture, setPicture] = useState<PlaybackPicture>({ ratio: 'original', mirrored: false, warmth: 0, split: false })
  const [splitPosition, setSplitPosition] = useState(50)
  const stageRef = useRef<HTMLDivElement | null>(null)
  const internalCanvasRef = useRef<HTMLCanvasElement | null>(null)
  const upscalerRef = useRef<WebGlVideoUpscaler | null>(null)
  const [renderActive, setRenderActive] = useState(false)
  const [enhancingActive, setEnhancingActive] = useState(false)
  const [fallbackActive, setFallbackActive] = useState(false)
  const [comparingOriginal, setComparingOriginal] = useState(false)
  const [statusLabel, setStatusLabel] = useState('')
  const [controlsVisible, setControlsVisible] = useState(true)
  const [transientNoticeVisible, setTransientNoticeVisible] = useState(false)
  const clickTimerRef = useRef<number | null>(null)
  const [hoveringControls, setHoveringControls] = useState(false)
  const hideTimerRef = useRef<number | null>(null)
  const transientTimerRef = useRef<number | null>(null)

  const [skipOverride, setSkipOverride] = useState<{ key: string; value: ReturnType<typeof readPlaybackSkips> } | null>(null)
  const savedSkips = React.useMemo(() => readPlaybackSkips(skipWorkKey), [skipWorkKey])
  const skips = skipOverride && skipOverride.key === skipWorkKey ? skipOverride.value : savedSkips
  const [paused, setPaused] = useState(true)
  const [currentTime, setCurrentTime] = useState(0)
  const [duration, setDuration] = useState(0)
  const [volume, setVolume] = useState(1)
  const [muted, setMuted] = useState(false)
  const [buffered, setBuffered] = useState(0)
  const [hoverTime, setHoverTime] = useState<number | null>(null)
  const [remaining, setRemaining] = useState(false)
  const [menu, setMenu] = useState<Menu | null>(null)
  const [subtitle, setSubtitle] = useState('')
  const [notice, setNotice] = useState('')
  const loop = usePlaybackLoop(videoRef, mediaKey ?? '', setNotice)
  const loopRef = useRef(loop)
  loopRef.current = loop
  const onPlaybackTimeRef = useRef(onPlaybackTime)
  onPlaybackTimeRef.current = onPlaybackTime
  const onEndedRef = useRef(onEnded)
  onEndedRef.current = onEnded
  const [isFullscreen, setIsFullscreen] = useState(false)

  const enhanced = active && mode !== 'off'

  const setCanvasNode = (node: HTMLCanvasElement | null) => {
    internalCanvasRef.current = node
    if (externalCanvasRef && 'current' in externalCanvasRef) {
      ;(externalCanvasRef as React.MutableRefObject<HTMLCanvasElement | null>).current = node
    }
  }

  // 同步全屏状态
  useEffect(() => {
    const onFsChange = () => {
      setIsFullscreen(document.fullscreenElement === stageRef.current)
    }
    document.addEventListener('fullscreenchange', onFsChange)
    return () => document.removeEventListener('fullscreenchange', onFsChange)
  }, [])

  useEffect(() => {
    const video = videoRef.current
    if (!video || !active) return

    const syncState = () => {
      onPlaybackTimeRef.current?.(video)
      loopRef.current.update(video)
      setPaused(video.paused)
      setCurrentTime(video.currentTime || 0)
      setDuration(Number.isFinite(video.duration) ? video.duration : 0)
      setVolume(video.volume)
      setMuted(video.muted || video.volume === 0)
      const ranges = video.buffered
      let bufferedEnd = 0
      for (let index = 0; index < ranges.length; index += 1) {
        if (ranges.start(index) <= video.currentTime && video.currentTime <= ranges.end(index)) {
          bufferedEnd = ranges.end(index)
          break
        }
      }
      setBuffered(bufferedEnd)
    }
    const finish = () => { if (!loopRef.current.onEnded(video)) onEndedRef.current?.() }
    video.addEventListener('ended', finish)
    syncState()
    const events = ['play', 'pause', 'ended', 'progress', 'emptied', 'timeupdate', 'durationchange', 'loadedmetadata', 'volumechange', 'seeking', 'seeked']
    events.forEach((ev) => video.addEventListener(ev, syncState))
    return () => {
      events.forEach((ev) => video.removeEventListener(ev, syncState))
      video.removeEventListener('ended', finish)
    }
  }, [videoRef, active, mediaKey])

  useEffect(() => {
    if (!onSubtitle || !videoRef.current) return
    const tracks = videoRef.current.textTracks
    const update = () => {
      const shown = Array.from(tracks).filter(track => track.mode === 'showing')
      setSubtitle(shown.flatMap(track => Array.from(track.activeCues ?? [])).map(cue =>
        cue instanceof VTTCue ? cue.getCueAsHTML().textContent ?? '' : ''
      ).join('\n'))
    }
    let subscribed: TextTrack[] = []
    const bind = () => {
      subscribed.forEach(track => track.removeEventListener('cuechange', update))
      subscribed = Array.from(tracks)
      subscribed.forEach(track => track.addEventListener('cuechange', update))
      update()
    }
    bind()
    tracks.addEventListener('addtrack', bind)
    tracks.addEventListener('removetrack', bind)
    tracks.addEventListener('change', update)
    return () => {
      subscribed.forEach(track => track.removeEventListener('cuechange', update))
      tracks.removeEventListener('addtrack', bind)
      tracks.removeEventListener('removetrack', bind)
      tracks.removeEventListener('change', update)
    }
  }, [videoRef, mediaKey, Boolean(onSubtitle)])

  // WebGL2 实时渲染循环（优先 requestVideoFrameCallback，按视频原生帧率渲染不浪费 GPU）
  useEffect(() => {
    if (!enhanced) {
      if (upscalerRef.current) {
        upscalerRef.current.dispose()
        upscalerRef.current = null
      }
      setRenderActive(false)
      setEnhancingActive(false)
      setFallbackActive(false)
      setComparingOriginal(false)
      setStatusLabel('')
      onStatusChange?.('')
      return
    }

    const canvas = internalCanvasRef.current
    const video = videoRef.current
    if (!canvas || !video) return

    let upscaler = upscalerRef.current
    if (!upscaler) {
      try {
        upscaler = new WebGlVideoUpscaler(canvas)
        upscalerRef.current = upscaler
      } catch (err) {
        const msg = err instanceof Error ? err.message : String(err)
        setRenderActive(false)
        setEnhancingActive(false)
        setFallbackActive(true)
        setStatusLabel(msg)
        onStatusChange?.(msg)
        return
      }
    }

    const initialStatus = upscaler.setMode(mode)
    setStatusLabel(initialStatus)
    onStatusChange?.(initialStatus)

    let cancelled = false
    let rafId: number | null = null
    let rvfcId: number | null = null
    let lastReported = initialStatus

    const drawOnce = () => {
      if (cancelled || !upscalerRef.current || !videoRef.current) return
      const res = upscalerRef.current.renderFrame(videoRef.current)
      if (res.status !== lastReported) {
        lastReported = res.status
        setStatusLabel(res.status)
        onStatusChange?.(res.status)
      }
      setRenderActive(res.rendered)
      setEnhancingActive(res.enhancing)
      setFallbackActive(res.fallback)
    }

    const anyVideo = video as HTMLVideoElement & {
      requestVideoFrameCallback?: (cb: () => void) => number
      cancelVideoFrameCallback?: (id: number) => void
    }

    const scheduleNext = () => {
      if (cancelled) return
      if (typeof anyVideo.requestVideoFrameCallback === 'function') {
        rvfcId = anyVideo.requestVideoFrameCallback(() => {
          drawOnce()
          scheduleNext()
        })
      } else {
        rafId = window.requestAnimationFrame(() => {
          if (!video.paused && !video.ended) {
            drawOnce()
          }
          scheduleNext()
        })
      }
    }

    // 暂停态切换超分档位或拖动进度条时立即刷新单帧，方便实时对比画质
    drawOnce()
    scheduleNext()

    const onFrameTrigger = () => drawOnce()
    video.addEventListener('loadeddata', onFrameTrigger)
    video.addEventListener('seeked', onFrameTrigger)
    video.addEventListener('play', onFrameTrigger)

    return () => {
      cancelled = true
      if (rafId != null) window.cancelAnimationFrame(rafId)
      if (rvfcId != null && typeof anyVideo.cancelVideoFrameCallback === 'function') {
        anyVideo.cancelVideoFrameCallback(rvfcId)
      }
      video.removeEventListener('loadeddata', onFrameTrigger)
      video.removeEventListener('seeked', onFrameTrigger)
      video.removeEventListener('play', onFrameTrigger)
    }
  }, [enhanced, mode, videoRef, onStatusChange, mediaKey])

  // 仅在开启或切换画质增强档位时短暂显示 2.5 秒提示，播放期间不常驻遮挡右上角画面
  useEffect(() => {
    if (transientTimerRef.current != null) {
      window.clearTimeout(transientTimerRef.current)
      transientTimerRef.current = null
    }
    if (!enhanced) {
      setTransientNoticeVisible(false)
      return
    }
    setTransientNoticeVisible(true)
    transientTimerRef.current = window.setTimeout(() => {
      setTransientNoticeVisible(false)
      transientTimerRef.current = null
    }, 2500)
    return () => {
      if (transientTimerRef.current != null) {
        window.clearTimeout(transientTimerRef.current)
        transientTimerRef.current = null
      }
    }
  }, [enhanced, mode])

  // 组件彻底卸载时释放 WebGL 资源
  useEffect(() => {
    return () => {
      if (upscalerRef.current) {
        upscalerRef.current.dispose()
        upscalerRef.current = null
      }
      if (clickTimerRef.current !== null) window.clearTimeout(clickTimerRef.current)
      if (hideTimerRef.current != null) {
        window.clearTimeout(hideTimerRef.current)
      }
      if (transientTimerRef.current != null) {
        window.clearTimeout(transientTimerRef.current)
      }
    }
  }, [])

  function revealControls() {
    setControlsVisible(true)
    if (hideTimerRef.current !== null) window.clearTimeout(hideTimerRef.current)
    hideTimerRef.current = window.setTimeout(() => setControlsVisible(false), 2500)
  }

  function togglePlay() {
    const video = videoRef.current
    if (!video) return
    setNotice('')
    if (video.paused) {
      void video.play().catch((error: unknown) => {
        if (error instanceof DOMException && error.name === 'AbortError') return
        setNotice('暂时无法播放，请重试')
      })
    } else video.pause()
  }

  function toggleFullscreen() {
    const stage = stageRef.current
    if (!stage) return
    setNotice('')
    const operation = document.fullscreenElement === stage ? document.exitFullscreen() : stage.requestFullscreen()
    void operation.catch(() => setNotice('暂时无法切换全屏，请重试'))
  }

  function seekTo(seconds: number) {
    const video = videoRef.current
    if (video && Number.isFinite(video.duration)) video.currentTime = Math.max(0, Math.min(video.duration, seconds))
  }

  function changeVolume(value: number) {
    const video = videoRef.current
    if (!video) return
    video.volume = Math.max(0, Math.min(1, value))
    video.muted = video.volume === 0
  }

  function toggleMute() {
    const video = videoRef.current
    if (!video) return
    if (!video.volume) changeVolume(0.5)
    else video.muted = !video.muted
  }

  function toggleMenu(next: Menu) {
    setMenu(menu === next ? null : next)
  }

  useEffect(() => {
    if (active && !paused && !menu) revealControls()
  }, [active, paused, menu, mediaKey])

  useEffect(() => {
    if (!active) return
    function onKeyDown(event: KeyboardEvent) {
      const video = videoRef.current
      const target = event.target
      if (!video || !stageRef.current?.getClientRects().length || event.defaultPrevented || event.isComposing || event.altKey || event.ctrlKey || event.metaKey ||
        (target instanceof HTMLElement && (target.isContentEditable || target.closest('input, textarea, select, button, [role="dialog"]')))) return
      switch (event.key.toLowerCase()) {
        case ' ': if (!event.repeat) togglePlay(); break
        case 'arrowleft': seekTo(video.currentTime - (event.shiftKey ? 30 : 5)); break
        case 'arrowright': seekTo(video.currentTime + (event.shiftKey ? 30 : 5)); break
        case 'arrowup': changeVolume((video.muted ? 0 : video.volume) + 0.05); break
        case 'arrowdown': changeVolume((video.muted ? 0 : video.volume) - 0.05); break
        case 'm': if (!event.repeat) toggleMute(); break
        case 'f': if (!event.repeat) toggleFullscreen(); break
        case '[': onPlaybackRateChange([...PLAYER_RATES].reverse().find(rate => rate < playbackRate) ?? PLAYER_RATES[0]); break
        case ']': onPlaybackRateChange(PLAYER_RATES.find(rate => rate > playbackRate) ?? PLAYER_RATES[PLAYER_RATES.length - 1]); break
        default: return
      }
      event.preventDefault()
      revealControls()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [active, videoRef, playbackRate, onPlaybackRateChange])

  function moveDivider(clientX: number) {
    const rect = pictureRef.current?.getBoundingClientRect()
    if (rect && rect.width > 0) setSplitPosition(Math.max(0, Math.min(100, (clientX - rect.left) / rect.width * 100)))
  }
  const splitVisible = picture.split && enhancingActive && renderActive && !comparingOriginal
  const visible = controlsVisible || hoveringControls || paused || !!menu
  const skipMarkers = (['intro', 'outro'] as const).flatMap(kind => {
    const segment = skips[kind]
    return segment && segment.start < duration ? [{ kind, segment }] : []
  })
  const activeSkip = skipMarkers.find(({ segment }) => segment.start <= currentTime && currentTime < segment.end)
  const canSkip = !!skipWorkKey && duration > 0 && currentTime < duration
  const showStatus = enhanced && !!statusLabel && (transientNoticeVisible || fallbackActive || comparingOriginal)

  return (
    <div ref={stageRef} className={['cinema-stage', !visible && 'is-idle', className].filter(Boolean).join(' ')}
      data-picture-ratio={picture.ratio} style={style} onPointerMove={revealControls}>
      <div className="cinema-picture" ref={pictureRef} data-ratio={picture.ratio}
        style={{ '--picture-warmth': picture.warmth / 400, '--picture-transform': picture.mirrored ? 'scaleX(-1)' : 'none' } as React.CSSProperties}>
        {children}
        {enhanced && <div className="cinema-picture-enhanced" style={{ clipPath: splitVisible ? 'inset(0 0 0 ' + splitPosition + '%)' : undefined }}>
          <canvas ref={setCanvasNode} className="cinema-stage-canvas" data-rendered={renderActive && !comparingOriginal}
            style={{ opacity: renderActive && !comparingOriginal ? 1 : 0, transition: comparingOriginal ? 'none' : undefined }} />
        </div>}
        {assSubtitle.canvas}
      </div>
      {active && <div className="cinema-stage-hit-area" onClick={event => {
          if (menu) { setMenu(null); return }
          if (event.detail !== 1) return
          clickTimerRef.current = window.setTimeout(togglePlay, 240)
        }}
        onDoubleClick={() => {
          if (clickTimerRef.current !== null) window.clearTimeout(clickTimerRef.current)
          toggleFullscreen()
        }} />}
      {splitVisible && <button type="button" className="cinema-picture-divider" role="slider"
        aria-label="原画与画质增强分界" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(splitPosition)}
        style={{ '--divider-fraction': splitPosition / 100 - 0.5 } as React.CSSProperties}
        onPointerDown={event => { event.currentTarget.setPointerCapture(event.pointerId); moveDivider(event.clientX) }}
        onPointerMove={event => { if (event.currentTarget.hasPointerCapture(event.pointerId)) moveDivider(event.clientX) }}
        onKeyDown={event => {
          let next: number
          switch (event.key) {
            case 'ArrowLeft': next = splitPosition - 2; break
            case 'ArrowRight': next = splitPosition + 2; break
            case 'Home': next = 0; break
            case 'End': next = 100; break
            default: return
          }
          event.preventDefault()
          setSplitPosition(Math.max(0, Math.min(100, next)))
        }}><span aria-hidden="true">↔</span></button>}
      {enhanced && renderActive && !comparingOriginal && subtitle &&
        <div className="cinema-stage-subtitle" aria-hidden="true"><span>{subtitle}</span></div>}
      {overlay}
      {duration > 0 && !loop.enabled && duration - currentTime <= Math.min(25, duration * 0.1) && renderEnding?.(currentTime, Math.max(0, duration - currentTime))}
      {(notice || showStatus) && <div className="cinema-stage-status" role="status">
        {notice || (comparingOriginal ? '原画对比中 · 松手恢复画质增强' :
          fallbackActive ? '画质增强暂不可用，正在播放原画' : statusLabel)}
      </div>}
      {active && <div className={visible ? 'cinema-stage-controls is-visible' : 'cinema-stage-controls'}
        onPointerEnter={() => setHoveringControls(true)} onPointerLeave={() => setHoveringControls(false)}
        onKeyDown={event => { if (event.key === 'Escape' && menu) setMenu(null) }}>
        <div className="cinema-stage-progress">
          {skipMarkers.map(({ kind, segment }) => <span key={kind} className="cinema-skip-marker" aria-hidden="true"
            style={{ left: `${segment.start / duration * 100}%`, width: `${(Math.min(duration, segment.end) - segment.start) / duration * 100}%` }} />)}

          {hoverTime !== null && <output style={{ left: `${hoverTime * 100}%` }}>{formatPlaybackTime(hoverTime * duration)}</output>}
          <input className="cinema-stage-seek" type="range" aria-label="播放进度" aria-valuetext={formatPlaybackTime(currentTime)}
            min={0} max={duration} step={0.1} disabled={duration <= 0} value={Math.min(currentTime, duration)}
            style={{ '--played': `${duration ? currentTime / duration * 100 : 0}%`,
              '--buffered': `${duration ? buffered / duration * 100 : 0}%` } as React.CSSProperties}
            onChange={event => seekTo(event.currentTarget.valueAsNumber)}
            onPointerMove={event => {
              const { left, width } = event.currentTarget.getBoundingClientRect()
              setHoverTime(Math.min(1, Math.max(0, (event.clientX - left) / width)))
            }}
            onPointerLeave={() => setHoverTime(null)} />
        </div>
        <div className="cinema-stage-row">
          <IconButton icon={paused ? 'play' : 'pause'} label={paused ? '播放' : '暂停'} onClick={togglePlay} />
          {episodes && <>
            <IconButton icon="previous" label="上一集" onClick={episodes.previous} disabled={!episodes.previous} />
            <IconButton icon="next" label="下一集" onClick={episodes.next} disabled={!episodes.next} />
          </>}
          <div className="cinema-stage-volume">
            <IconButton icon={muted ? 'muted' : 'volume'} label={muted ? '取消静音' : '静音'} onClick={toggleMute} />
            <input type="range" className="cinema-stage-volume-slider" aria-label="音量"
              min={0} max={1} step={0.05} value={muted ? 0 : volume} onChange={event => changeVolume(event.currentTarget.valueAsNumber)} />
          </div>
          <button type="button" className="cinema-stage-clock" title="切换已播与剩余时间" onClick={() => setRemaining(!remaining)}>
            {remaining ? `−${formatPlaybackTime(duration - currentTime)}` : formatPlaybackTime(currentTime)} / {formatPlaybackTime(duration)}
          </button>
          <div className="cinema-stage-actions">
            {canSkip && <button type="button" title="快进或跳过已记住的片段"
              onClick={() => seekTo(activeSkip?.segment.end ?? currentTime + skips.quickSeconds)}>
              {activeSkip ? (activeSkip.kind === 'intro' ? '跳过片头' : '跳过片尾') : '+' + skips.quickSeconds + ' 秒'}
            </button>}
            {onCapture && <IconButton icon="capture" label="截帧存至漫评" onClick={onCapture} />}
            {enhancingActive && <button type="button" title="按住对比原画" aria-label="按住对比原画"
              aria-pressed={comparingOriginal}
              onPointerDown={event => { event.currentTarget.setPointerCapture(event.pointerId); setComparingOriginal(true) }}
              onLostPointerCapture={() => setComparingOriginal(false)}
              onKeyDown={event => { if (event.key === ' ' || event.key === 'Enter') setComparingOriginal(true) }}
              onKeyUp={() => setComparingOriginal(false)} onBlur={() => setComparingOriginal(false)}>
              <PlayerIcon name="compare" />
            </button>}
            <button type="button" aria-label="画质增强" aria-expanded={menu === 'quality'} onClick={() => toggleMenu('quality')}>
              {VIDEO_UPSCALE_OPTIONS.find(option => option.value === mode)?.shortLabel ?? '原画'}
            </button>
            <button type="button" aria-label="播放倍速" aria-expanded={menu === 'speed'} onClick={() => toggleMenu('speed')}>{playbackRate}×</button>
            {onSubtitle && <IconButton icon="subtitles" label="加载外挂字幕" onClick={onSubtitle} />}
            <IconButton icon="settings" label="播放设置" aria-expanded={menu === 'settings'} onClick={() => toggleMenu('settings')} />
            <IconButton icon={isFullscreen ? 'shrink' : 'fullscreen'} label={isFullscreen ? '退出全屏' : '全屏'} onClick={toggleFullscreen} />
          </div>
        </div>
        {menu && <div className="cinema-stage-menu">
          {menu === 'quality' && VIDEO_UPSCALE_OPTIONS.map(option => <button type="button" key={option.value}
            aria-pressed={mode === option.value} onClick={() => { onModeChange(option.value); setMenu(null) }}>{option.label}</button>)}
          {menu === 'speed' && PLAYER_RATES.map(rate => <button type="button" key={rate} aria-pressed={rate === playbackRate}
            onClick={() => { onPlaybackRateChange(rate); setMenu(null) }}>{rate}×</button>)}
          {menu === 'settings' && <>
            {settings}
            {assSubtitle.controls}
            <PlaybackFrameSearch key={mediaKey} mediaKey={mediaKey} videoRef={videoRef} />
            {onMiniWindow && <button type="button" onClick={onMiniWindow}>置顶迷你放映窗</button>}
            <PlaybackPictureSettings picture={picture} onChange={setPicture} canCompare={enhancingActive} />
            {loop.controls}
            {skipWorkKey && <PlaybackSkipSettings key={skipWorkKey} workKey={skipWorkKey} value={skips} duration={duration}
              onChange={value => setSkipOverride({ key: skipWorkKey, value })} />}
            <details>
              <summary>快捷键速查</summary>
              <div>空格 播停 · 左右键 进退 5 秒</div>
              <div>Shift + 左右键 进退 30 秒</div>
              <div>上下键 音量 · M 静音 · F 全屏</div>
              <div>T 关灯 · [ / ] 调倍速</div>
            </details>
          </>}
        </div>}
      </div>}
    </div>
  )
}
