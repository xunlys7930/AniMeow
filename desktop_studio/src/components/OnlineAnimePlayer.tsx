import { useRoundPlayback } from './Rewatch'
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { capturePlaybackFrame, formatPlaybackTime } from '../utils/playbackControls'
import Hls from 'hls.js'
import { studioApi } from '../api'
import { LoadingSpinner, SkeletonRows } from './LoadingIndicator'
import { StudioSelect } from './StudioSelect'
import { IconButton, PlayerIcon } from './PlayerIcon'
import { CoverImage } from './CoverImage'
import { usePlaybackEpisodeInfo } from '../hooks/usePlaybackEpisodeInfo'
import { useAutoMarkEpisode } from '../hooks/useAutoMarkEpisode'
import { useOpenMiniPlayback } from './MiniPlaybackWindow'
import { PlaybackFinishCard, PlaybackNotes } from './PlaybackNotes'
import { PlaybackCommunity } from './PlaybackCommunity'
import { PlaybackCharacterCards } from './PlaybackCharacterCards'
import { UpscaledVideoStage } from './UpscaledVideoStage'
import {
  DESKTOP_SETTINGS_EVENT,
  loadLocalDesktopSettings,
  persistLocalDesktopSettings
} from '../utils/desktopSettings'
import {
  VideoUpscaleMode
} from '../utils/videoUpscaler'
import type {
  CellPatch,
  CuratorItem,
  PlaybackEpisode,
  PlaybackLine,
  PlaybackSource,
  PlaybackWork,
  PortablePlaybackRow,
  RemoteStreamTicket
} from '../types'

interface OnlineAnimePlayerProps {
  modeTabs: React.ReactNode
  theaterToggle: React.ReactNode
  theaterMode: boolean
  autoMark: boolean
  onAutoMarkChange: (enabled: boolean) => void
  targetAnime: CuratorItem | null
  animeItems: CuratorItem[]
  initialSearchTitle?: string | null
  onSelectTargetAnime: (item: CuratorItem | null) => void
  onUpdateCell: (patch: CellPatch) => Promise<void>
  onSyncAnimeEpisodeWithUndo: (animeId: number, nextEpisode: number, automatic?: boolean) => Promise<void>
}

interface SourceSearchGroup {
  source: PlaybackSource
  loading: boolean
  results: PlaybackWork[]
  error: string | null
}

interface ResumeCheckpoint {
  sourceId: string
  sourceName: string
  work: PlaybackWork
  lineId: string
  episode: PlaybackEpisode
  currentTime: number
  duration?: number
  updatedAt: number
}

const RESUME_STORAGE_KEY = 'animeow_studio_online_resume_v1'

function loadResumeMap(): Record<string, ResumeCheckpoint> {
  try {
    const raw = localStorage.getItem(RESUME_STORAGE_KEY)
    if (!raw) return {}
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch {
    return {}
  }
}

function saveResumeEntry(key: string, cp: ResumeCheckpoint): void {
  try {
    const map = loadResumeMap()
    map[key] = cp
    // 最多保留最近 80 条追番续播记录
    const entries = Object.entries(map).sort((a, b) => b[1].updatedAt - a[1].updatedAt).slice(0, 80)
    localStorage.setItem(RESUME_STORAGE_KEY, JSON.stringify(Object.fromEntries(entries)))
  } catch {
    // 忽略存储空间受限
  }
}

export const OnlineAnimePlayer: React.FC<OnlineAnimePlayerProps> = ({
  modeTabs,
  theaterToggle,
  theaterMode,
  autoMark, onAutoMarkChange,
  targetAnime,
  animeItems,
  initialSearchTitle,
  onSelectTargetAnime,
  onUpdateCell,
  onSyncAnimeEpisodeWithUndo
}) => {
  const videoRef = useRef<HTMLVideoElement | null>(null)
  const hlsRef = useRef<Hls | null>(null)
  const searchSerialRef = useRef(0)
  const epLoadSerialRef = useRef(0)
  const resolveSerialRef = useRef(0)
  const pendingSeekSecRef = useRef<number | null>(null)
  const lastAutoSearchKeyRef = useRef<string>('')
  const lastSavedClockRef = useRef(0)
  const activePlaybackRef = useRef<{ key: string; checkpoint: ResumeCheckpoint; target: CuratorItem | null; token: string } | null>(null)
  const lastPortableSaveRef = useRef(0)
  const readyPlaybackTokenRef = useRef<string | null>(null)

  const [sources, setSources] = useState<PlaybackSource[]>([])
  const [loadingSources, setLoadingSources] = useState(false)
  const [sourcesError, setSourcesError] = useState<string | null>(null)

  const episodeInfo = usePlaybackEpisodeInfo(targetAnime)
  const [detailedEpisodes, setDetailedEpisodes] = useState(false)
  const [panelOpen, setPanelOpen] = useState(true)
  useEffect(() => { if (theaterMode) setPanelOpen(false) }, [theaterMode])
  const [query, setQuery] = useState<string>(
    targetAnime?.title ?? initialSearchTitle ?? ''
  )
  const [matchesExpanded, setMatchesExpanded] = useState(false)
  const [captureStamp, setCaptureStamp] = useState(0)
  const [searchGroups, setSearchGroups] = useState<SourceSearchGroup[]>([])
  const [activeSourceFilter, setActiveSourceFilter] = useState<string>('ALL')

  const [selectedSourceId, setSelectedSourceId] = useState<string>('')
  const [selectedWork, setSelectedWork] = useState<PlaybackWork | null>(null)
  const [lines, setLines] = useState<PlaybackLine[]>([])
  const [loadingLines, setLoadingLines] = useState(false)
  const [selectedLineId, setSelectedLineId] = useState<string>('')

  const [activeEpisode, setActiveEpisode] = useState<PlaybackEpisode | null>(null)
  const [resolving, setResolving] = useState(false)
  const [resolvingHint, setResolvingHint] = useState<string>('')
  const initialDesktopPrefs = useMemo(() => loadLocalDesktopSettings(), [])
  const [streamTicket, setStreamTicket] = useState<RemoteStreamTicket | null>(null)
  const [playbackRate, setPlaybackRate] = useState<number>(initialDesktopPrefs.defaultPlaybackRate)
  const [upscaleMode, setUpscaleMode] = useState<VideoUpscaleMode>(initialDesktopPrefs.upscaleMode)
  const [autoFallbackLine, setAutoFallbackLine] = useState<boolean>(initialDesktopPrefs.autoFallbackLine)
  const [autoNextEpisode, setAutoNextEpisode] = useState<boolean>(initialDesktopPrefs.autoNextEpisode)
  const [statusMsg, setStatusMsg] = useState<string | null>(null)
  const [errorMsg, setErrorMsg] = useState<string | null>(null)
  const [resumeMap, setResumeMap] = useState(loadResumeMap)
  const [portableHistory, setPortableHistory] = useState<PortablePlaybackRow[]>([])
  const upscaleCanvasRef = useRef<HTMLCanvasElement | null>(null)

  useEffect(() => {
    const onSettingsChanged = (e: Event) => {
      const detail = (e as CustomEvent).detail
      if (!detail || typeof detail !== 'object') return
      if (detail.upscaleMode) setUpscaleMode(detail.upscaleMode)
      if (typeof detail.defaultPlaybackRate === 'number') setPlaybackRate(detail.defaultPlaybackRate)
      if (typeof detail.autoNextEpisode === 'boolean') setAutoNextEpisode(detail.autoNextEpisode)
      if (typeof detail.autoFallbackLine === 'boolean') setAutoFallbackLine(detail.autoFallbackLine)
    }
    window.addEventListener(DESKTOP_SETTINGS_EVENT, onSettingsChanged)
    return () => window.removeEventListener(DESKTOP_SETTINGS_EVENT, onSettingsChanged)
  }, [])

  const resumeKey = useMemo(() => {
    if (targetAnime) return `anime:${targetAnime.id}`
    if (selectedWork) return `work:${selectedSourceId}:${selectedWork.id}`
    return ''
  }, [targetAnime, selectedSourceId, selectedWork])

  const resumeBanner = useMemo(() => {
    const rows = Object.entries(resumeMap).map(([key, checkpoint]) => ({ key, checkpoint }))
    for (const row of portableHistory) {
      const item = animeItems.find(anime => anime.id === row.animeId)
      const point = row.checkpoint
      if (!item || point.position <= 0) continue
      const key = 'anime:' + row.animeId
      if ((resumeMap[key]?.updatedAt ?? 0) >= row.updatedAt) continue
      rows.push({ key, checkpoint: {
        sourceId: point.source,
        sourceName: sources.find(source => source.id === point.source)?.name ?? '上次使用的来源',
        work: { id: point.workId, title: item.title, coverUrl: item.coverUrl },
        lineId: '',
        episode: { id: point.episodeId, label: row.episode, number: null },
        currentTime: point.position / 1000,
        duration: point.duration / 1000,
        updatedAt: row.updatedAt
      } })
    }
    const candidates = targetAnime ? rows.filter(row => row.key === 'anime:' + targetAnime.id) : rows
    return candidates.filter(row => row.checkpoint.currentTime > 0)
      .sort((left, right) => right.checkpoint.updatedAt - left.checkpoint.updatedAt)[0]?.checkpoint
  }, [targetAnime, resumeMap, portableHistory, animeItems, sources])

  useEffect(() => {
    if (streamTicket) return
    setResumeMap(loadResumeMap())
    let cancelled = false
    void studioApi.playbackPortableHistory().then(rows => {
      if (!cancelled && Array.isArray(rows)) setPortableHistory(rows)
    }).catch(error => console.warn('读取跨设备续播记录失败', error))
    return () => { cancelled = true }
  }, [streamTicket, targetAnime?.id])

  useEffect(() => {
    if (!captureStamp) return
    const timer = window.setTimeout(() => setCaptureStamp(0), 2200)
    return () => window.clearTimeout(timer)
  }, [captureStamp])

  const loadSources = useCallback(async () => {
    setLoadingSources(true)
    setSourcesError(null)
    try {
      const list = await studioApi.playbackSources()
      setSources([...list].sort((a,b)=>Number(/量子|liangzi/i.test(a.name))-Number(/量子|liangzi/i.test(b.name))))
      if (list.length === 0) {
        setSourcesError('播放源列表为空，请稍后重试')
      }
    } catch (err) {
      setSourcesError(err instanceof Error ? err.message : String(err))
    } finally {
      setLoadingSources(false)
    }
  }, [])

  useEffect(() => {
    void loadSources()
  }, [loadSources])

  const loadEpisodesForWork = useCallback(
    async (sourceId: string, work: PlaybackWork, preferredLineId?: string) => {
      const serial = ++epLoadSerialRef.current
      setSelectedSourceId(sourceId)
      setSelectedWork(work)
      setLoadingLines(true)
      setErrorMsg(null)
      setLines([])
      setSelectedLineId('')
      try {
        const fetched = await studioApi.playbackEpisodes(sourceId, work.id)
        if (serial !== epLoadSerialRef.current) return null
        setLines(fetched)
        if (fetched.length > 0) {
          const picked =
            preferredLineId && fetched.some((l) => l.id === preferredLineId)
              ? preferredLineId
              : fetched[0].id
          setSelectedLineId(picked)
        } else {
          setErrorMsg('该来源此作品暂无可用线路/集数，请直接点击上方其他来源切换')
        }
        if (fetched.length > 0) setMatchesExpanded(false)
        return fetched
      } catch (err) {
        if (serial !== epLoadSerialRef.current) return null
        setErrorMsg(
          `读取线路失败（${err instanceof Error ? err.message : String(err)}），可直接点击其他来源切换`
        )
        return null
      } finally {
        if (serial === epLoadSerialRef.current) {
          setLoadingLines(false)
        }
      }
    },
    []
  )

  // 全源并发检索（与 Android PlaybackViewModel 对齐）：同时搜索所有来源，逐个回填结果
  const runMultiSourceSearch = useCallback(
    async (keyword: string, onlySourceId?: string) => {
      const clean = keyword.trim()
      if (!clean || sources.length === 0) return

      const serial = ++searchSerialRef.current
      setErrorMsg(null)
      const targets = onlySourceId
        ? sources.filter((s) => s.id === onlySourceId)
        : sources

      setSearchGroups((prev) =>
        sources.map((src) => {
          if (targets.some((t) => t.id === src.id)) {
            return { source: src, loading: true, results: [], error: null }
          }
          const existing = prev.find((g) => g.source.id === src.id)
          return existing ?? { source: src, loading: false, results: [], error: null }
        })
      )
      if (!onlySourceId) {
        setActiveSourceFilter('ALL')
      }

      let autoPicked = Boolean(onlySourceId)

      await Promise.allSettled(
        targets.map(async (src) => {
          try {
            const hits = await studioApi.playbackSearch(src.id, clean)
            if (serial !== searchSerialRef.current) return
            setSearchGroups((prev) =>
              prev.map((g) =>
                g.source.id === src.id
                  ? { source: src, loading: false, results: hits, error: null }
                  : g
              )
            )
            // 首个返回有效匹配的来源自动展开其线路和集数
            if (!autoPicked && hits.length > 0) {
              const exact = hits.find(
                (w) => w.title.trim().toLowerCase() === clean.toLowerCase()
              )
              if(exact||targetAnime?.kind!=='live_action'){
                autoPicked=true
                void loadEpisodesForWork(src.id,exact??hits[0])
              }
            }
          } catch (err) {
            if (serial !== searchSerialRef.current) return
            const msg = err instanceof Error ? err.message : String(err)
            setSearchGroups((prev) =>
              prev.map((g) =>
                g.source.id === src.id
                  ? {
                      source: src,
                      loading: false,
                      results: [],
                      error: msg || '来源暂时无法读取'
                    }
                  : g
              )
            )
          }
        })
      )
    },
    [sources, loadEpisodesForWork,targetAnime?.kind]
  )

  // 从画册/检视器/新番放送点击「看番/试看」进入时自动全源并发检索
  useEffect(() => {
    const autoTitle = targetAnime?.title ?? initialSearchTitle?.trim() ?? ''
    if (!autoTitle) return
    setQuery(autoTitle)
    if (sources.length === 0) return
    const key = `${targetAnime?.id ?? 'raw'}:${autoTitle}:${sources.length}`
    if (lastAutoSearchKeyRef.current === key) return
    lastAutoSearchKeyRef.current = key
    void runMultiSourceSearch(autoTitle)
  }, [targetAnime, initialSearchTitle, sources.length, runMultiSourceSearch])

  const currentLine = useMemo(
    () => lines.find((l) => l.id === selectedLineId) ?? lines[0] ?? null,
    [lines, selectedLineId]
  )

  const selectedSourceName = useMemo(
    () => sources.find((s) => s.id === selectedSourceId)?.name ?? selectedSourceId,
    [sources, selectedSourceId]
  )

  const cancelResolve = useCallback(() => {
    resolveSerialRef.current += 1
    setResolving(false)
    setResolvingHint('')
    setStatusMsg('已取消解析，请直接点击其他集数、线路或来源')
  }, [])

  const saveActivePlayback = useCallback((force: boolean) => {
    const video = videoRef.current
    const activePlayback = activePlaybackRef.current
    if (!video || !activePlayback || readyPlaybackTokenRef.current !== activePlayback.token || video.readyState < 1 || !Number.isFinite(video.currentTime)) return
    const currentTime = video.currentTime
    if (force ? currentTime <= 3 : Math.abs(currentTime - lastSavedClockRef.current) < 5) return
    lastSavedClockRef.current = currentTime
    const updatedAt = Date.now()
    saveResumeEntry(activePlayback.key, {
      ...activePlayback.checkpoint,
      currentTime,
      duration: Number.isFinite(video.duration) ? video.duration : undefined,
      updatedAt
    })
    const target = activePlayback.target
    if (!target || (!force && updatedAt - lastPortableSaveRef.current < 20_000)) return
    lastPortableSaveRef.current = updatedAt
    const point = activePlayback.checkpoint
    const ranges: [number, number][] = []
    for (let index = 0; index < Math.min(video.played.length, 256); index += 1) {
      ranges.push([Math.round(video.played.start(index) * 1000), Math.round(video.played.end(index) * 1000)])
    }
    void studioApi.savePortablePlayback({ animeId: target.id, title: target.title, episode: point.episode.label,
      checkpoint: { source: point.sourceId, workId: point.work.id, episodeId: point.episode.id,
        position: Math.round(currentTime * 1000), duration: Number.isFinite(video.duration) ? Math.round(video.duration * 1000) : 0,
        savedAt: updatedAt, ranges }
    }).catch(error => console.warn('保存跨设备续播记录失败', error))
  }, [])

  const handleExitPlayback = useCallback(() => {
    saveActivePlayback(true)
    activePlaybackRef.current = null
    readyPlaybackTokenRef.current = null
    const video = videoRef.current
    resolveSerialRef.current += 1
    if (hlsRef.current) {
      hlsRef.current.destroy()
      hlsRef.current = null
    }
    if (video) {
      try {
        video.pause()
        video.removeAttribute('src')
        video.load()
      } catch {
        // 忽略释放流时的非致命异常
      }
    }
    pendingSeekSecRef.current = null
    setResolving(false)
    setResolvingHint('')
    setStreamTicket(null)
    setActiveEpisode(null)
    setErrorMsg(null)
    setStatusMsg('已退出当前播放')
  }, [saveActivePlayback])

  // 非阻塞解析：点击任意集数或线路立刻作废上一次解析请求；可选自动顺延尝试同作品其他线路
  const playEpisodeInternal = useCallback(
    async (
      sourceId: string,
      work: PlaybackWork,
      allLines: PlaybackLine[],
      lineId: string,
      ep: PlaybackEpisode,
      allowFallback: boolean,
      seekSeconds?: number
    ) => {
      const serial = ++resolveSerialRef.current
      const lineObj = allLines.find((l) => l.id === lineId) ?? allLines[0]
      const srcName = sources.find((s) => s.id === sourceId)?.name ?? sourceId

      setSelectedSourceId(sourceId)
      setSelectedWork(work)
      if (lineObj) setSelectedLineId(lineObj.id)
      setActiveEpisode(ep)
      setResolving(true)
      setErrorMsg(null)

      // 构造待尝试队列：当前线路优先，若开启自动切线则顺延同作品其他线路中同集号/同位置的集
      const candidates: Array<{ line: PlaybackLine; episode: PlaybackEpisode }> = []
      if (lineObj) {
        candidates.push({ line: lineObj, episode: ep })
      }
      if (allowFallback && allLines.length > 1 && lineObj) {
        const epIdx = lineObj.episodes.findIndex((e) => e.id === ep.id)
        for (const other of allLines) {
          if (other.id === lineObj.id || other.episodes.length === 0) continue
          const matched =
            (ep.number != null
              ? other.episodes.find((e) => e.number === ep.number)
              : undefined) ??
            other.episodes.find((e) => e.label === ep.label) ??
            (epIdx >= 0 && epIdx < other.episodes.length ? other.episodes[epIdx] : other.episodes[0])
          if (matched) {
            candidates.push({ line: other, episode: matched })
          }
        }
      }

      let lastErr = '来源暂时无法读取'
      for (let i = 0; i < candidates.length; i += 1) {
        if (serial !== resolveSerialRef.current) return
        const cand = candidates[i]
        setResolvingHint(
          i === 0
            ? `正在从 [${srcName} · ${cand.line.name}] 解析「${cand.episode.label}」...`
            : `主线路不可用，自动尝试 [${srcName} · ${cand.line.name}]「${cand.episode.label}」...`
        )
        try {
          const ticket = await studioApi.playbackResolve(sourceId, work.id, cand.episode.id)
          if (serial !== resolveSerialRef.current) return
          if (seekSeconds && seekSeconds > 3) {
            pendingSeekSecRef.current = seekSeconds
          } else {
            pendingSeekSecRef.current = null
          }
          saveActivePlayback(true)
          const key = targetAnime ? 'anime:' + targetAnime.id : 'work:' + sourceId + ':' + work.id
          const checkpoint = {
            sourceId, sourceName: srcName, work, lineId: cand.line.id, episode: cand.episode,
            currentTime: seekSeconds ?? 0, updatedAt: Date.now()
          }
          readyPlaybackTokenRef.current = null
          activePlaybackRef.current = { key, checkpoint, target: targetAnime, token: ticket.token }
          lastPortableSaveRef.current = 0
          lastSavedClockRef.current = checkpoint.currentTime
          setSelectedLineId(cand.line.id)
          setActiveEpisode(cand.episode)
          setStreamTicket(ticket)
          setResolving(false)
          setResolvingHint('')
          setErrorMsg(null)
          setStatusMsg(null)
          return
        } catch (err) {
          lastErr = err instanceof Error ? err.message : String(err)
        }
      }

      if (serial !== resolveSerialRef.current) return
      setResolving(false)
      setResolvingHint('')
      setErrorMsg(
        `解析失败（${lastErr}）。可点击下方「切换下一来源」或直接点右侧其他来源/线路，无需等待。`
      )
    },
    [sources, targetAnime, saveActivePlayback]
  )

  const handlePlayEpisode = useCallback(
    (ep: PlaybackEpisode) => {
      if (!selectedSourceId || !selectedWork) return
      void playEpisodeInternal(
        selectedSourceId,
        selectedWork,
        lines,
        selectedLineId || lines[0]?.id || '',
        ep,
        autoFallbackLine
      )
    },
    [selectedSourceId, selectedWork, lines, selectedLineId, autoFallbackLine, playEpisodeInternal]
  )

  // 一键尝试同作品下一条线路，若线路已用完则跳到下一个有结果的来源
  const handleTryNextLineOrSource = useCallback(async () => {
    if (lines.length > 1 && currentLine) {
      const idx = lines.findIndex((l) => l.id === currentLine.id)
      const nextLine = lines[(idx + 1) % lines.length]
      if (nextLine && nextLine.id !== currentLine.id && nextLine.episodes.length > 0) {
        const epIdx = activeEpisode
          ? currentLine.episodes.findIndex((e) => e.id === activeEpisode.id)
          : 0
        const targetEp =
          (activeEpisode?.number != null
            ? nextLine.episodes.find((e) => e.number === activeEpisode.number)
            : undefined) ??
          nextLine.episodes[Math.max(0, Math.min(epIdx, nextLine.episodes.length - 1))] ??
          nextLine.episodes[0]
        if (targetEp && selectedWork) {
          void playEpisodeInternal(
            selectedSourceId,
            selectedWork,
            lines,
            nextLine.id,
            targetEp,
            false
          )
          return
        }
      }
    }

    // 尝试切换到下一个有匹配结果的来源
    const workingGroups = searchGroups.filter((g) => g.results.length > 0)
    if (workingGroups.length === 0) return
    const curGroupIdx = workingGroups.findIndex((g) => g.source.id === selectedSourceId)
    const nextGroup = workingGroups[(curGroupIdx + 1) % workingGroups.length]
    if (!nextGroup) return
    const nextWork = nextGroup.results[0]
    const fetched = await loadEpisodesForWork(nextGroup.source.id, nextWork)
    if (fetched && fetched.length > 0 && fetched[0].episodes.length > 0) {
      const targetEp =
        (activeEpisode?.number != null
          ? fetched[0].episodes.find((e) => e.number === activeEpisode.number)
          : undefined) ?? fetched[0].episodes[0]
      void playEpisodeInternal(
        nextGroup.source.id,
        nextWork,
        fetched,
        fetched[0].id,
        targetEp,
        autoFallbackLine
      )
    }
  }, [
    lines,
    currentLine,
    activeEpisode,
    selectedSourceId,
    selectedWork,
    searchGroups,
    autoFallbackLine,
    playEpisodeInternal,
    loadEpisodesForWork
  ])

  const handleResumeSaved = useCallback(async () => {
    if (!resumeBanner) return
    const fetched = await loadEpisodesForWork(
      resumeBanner.sourceId,
      resumeBanner.work,
      resumeBanner.lineId
    )
    if (fetched && fetched.length > 0) {
      const targetLine = fetched.find(line => line.id === resumeBanner.lineId &&
        line.episodes.some(episode => episode.id === resumeBanner.episode.id))
        ?? fetched.find(line => line.episodes.some(episode => episode.id === resumeBanner.episode.id))
        ?? fetched.find(line => line.id === resumeBanner.lineId)
        ?? fetched[0]
      const targetEp =
        targetLine.episodes.find((e) => e.id === resumeBanner.episode.id) ??
        (resumeBanner.episode.number != null
          ? targetLine.episodes.find((e) => e.number === resumeBanner.episode.number)
          : undefined) ??
        resumeBanner.episode
      void playEpisodeInternal(
        resumeBanner.sourceId,
        resumeBanner.work,
        fetched,
        targetLine.id,
        targetEp,
        autoFallbackLine,
        resumeBanner.currentTime
      )
    }
  }, [resumeBanner, loadEpisodesForWork, playEpisodeInternal, autoFallbackLine])

  // 挂载 hls.js 或原生 <video>
  useEffect(() => {
    const video = videoRef.current
    if (hlsRef.current) {
      hlsRef.current.destroy()
      hlsRef.current = null
    }
    if (!video || !streamTicket) return

    const url = streamTicket.proxyUrl
    const isHls =
      streamTicket.mimeType.toLowerCase().includes('mpegurl') ||
      streamTicket.rawUrl.toLowerCase().includes('.m3u8')

    const seekAndPlay = () => {
      if (activePlaybackRef.current?.token !== streamTicket.token) return
      readyPlaybackTokenRef.current = streamTicket.token
      video.playbackRate = playbackRate
      if (pendingSeekSecRef.current && pendingSeekSecRef.current > 3) {
        try {
          video.currentTime = pendingSeekSecRef.current
        } catch {
          // 忽略不支持立即 seek 的流
        }
        pendingSeekSecRef.current = null
      }
      video.play().catch(() => {})
    }

    if (isHls && Hls.isSupported()) {
      const hls = new Hls({
        enableWorker: true,
        lowLatencyMode: false,
        maxBufferLength: 30,
        fragLoadingTimeOut: 20000,
        manifestLoadingTimeOut: 15000
      })
      hlsRef.current = hls
      hls.loadSource(url)
      hls.attachMedia(video)
      hls.on(Hls.Events.MANIFEST_PARSED, seekAndPlay)
      hls.on(Hls.Events.ERROR, (_ev, data) => {
        if (data.fatal) {
          setErrorMsg(
            `HLS 流加载失败（${data.details}），请点击「切换下一线路/来源」重试`
          )
        }
      })
    } else {
      video.src = url
      const onMeta = () => {
        seekAndPlay()
      }
      video.addEventListener('loadedmetadata', onMeta, { once: true })
      video.load()
      return () => {
        video.removeEventListener('loadedmetadata', onMeta)
      }
    }

    return () => {
      if (hlsRef.current) {
        hlsRef.current.destroy()
        hlsRef.current = null
      }
    }
  }, [streamTicket])

  useEffect(() => {
    if (videoRef.current) {
      videoRef.current.playbackRate = playbackRate
    }
  }, [playbackRate])

  const playingCheckpoint = activePlaybackRef.current?.checkpoint
  const playingEpisode = playingCheckpoint?.episode
  const round = useRoundPlayback(targetAnime,onSyncAnimeEpisodeWithUndo)
  const observeEpisode = useAutoMarkEpisode({
    mediaKey: streamTicket?.token,
    target: activePlaybackRef.current?.key === 'anime:' + targetAnime?.id ? round.target : null,
    episode: playingEpisode?.number, enabled: autoMark, record: round.record
  })
  const activeEpIndex = currentLine && playingCheckpoint?.lineId === currentLine.id &&
    playingCheckpoint.sourceId === selectedSourceId && playingCheckpoint.work.id === selectedWork?.id
    ? currentLine.episodes.findIndex(episode => episode.id === playingEpisode?.id)
    : -1
  const openMiniWindow = useOpenMiniPlayback(videoRef, streamTicket ? {
    src: streamTicket.proxyUrl, title: playingCheckpoint?.work.title ?? '在线放映',
    hls: streamTicket.mimeType.toLowerCase().includes('mpegurl') || streamTicket.rawUrl.toLowerCase().includes('.m3u8')
  } : undefined, setErrorMsg)
  const previousEpisode = currentLine && activeEpIndex > 0 ? currentLine.episodes[activeEpIndex - 1] : undefined
  const nextEpisode = currentLine && activeEpIndex >= 0 ? currentLine.episodes[activeEpIndex + 1] : undefined
  const getTime = () => videoRef.current?.currentTime ?? 0

  const handleSyncWatched = async () => {
    if (!targetAnime || !round.target) return
    if (activePlaybackRef.current && activePlaybackRef.current.key!=='anime:'+targetAnime.id){setErrorMsg('播放内容和当前关联已变化，请重新选择剧集');return}
    const episodeNumber = activePlaybackRef.current?.checkpoint.episode.number
    const nextEp =
      episodeNumber != null && episodeNumber > 0
        ? episodeNumber
        : round.target.progressPrimary + 1
    try {await round.record(targetAnime.id, nextEp)} catch(e) {setErrorMsg(String(e));return}
    setStatusMsg(`已同步《${targetAnime.title}》进度至第 ${nextEp} 集`)
  }

  const handleCaptureFrame = async () => {
    const video = videoRef.current
    if (!video || video.videoWidth === 0 || video.videoHeight === 0) {
      setErrorMsg('当前画面尚未就绪，请等待视频开始播放后再截帧')
      return
    }
    if (!targetAnime) {
      setErrorMsg('请先在顶部关联一部动画，再将截帧存入漫评')
      return
    }
    try {
      const dataUrl = capturePlaybackFrame(video, upscaleCanvasRef.current)
      const stamp = formatPlaybackTime(video.currentTime)
      await studioApi.saveCapture({
        workKind: targetAnime.kind,
        workId: targetAnime.id,
        workTitle: targetAnime.title,
        note: `${playingCheckpoint?.work.title ?? targetAnime.title} ${playingEpisode?.label ?? ''} (${stamp})`.trim(),
        episodeHint: playingEpisode?.number ?? null,
        imageBase64: dataUrl,
        appendToMemo: false
      })
      setCaptureStamp(performance.now())
      setStatusMsg('已截取当前画面并存入分镜截帧夹，可在漫评室左栏一键引用')
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : String(err))
    }
  }

  // 汇总搜索结果列表（支持按全部或单源筛选）
  const flattenedMatches = useMemo(() => {
    const out: Array<{ source: PlaybackSource; work: PlaybackWork }> = []
    for (const grp of searchGroups) {
      if (activeSourceFilter !== 'ALL' && grp.source.id !== activeSourceFilter) continue
      for (const w of grp.results) {
        out.push({ source: grp.source, work: w })
      }
    }
    return out
  }, [searchGroups, activeSourceFilter])

  const anySearching = useMemo(
    () => searchGroups.some((g) => g.loading),
    [searchGroups]
  )
  const totalHitCount = useMemo(
    () => searchGroups.reduce((acc, g) => acc + g.results.length, 0),
    [searchGroups]
  )

  const headerEpisode = activePlaybackRef.current?.checkpoint.episode ?? activeEpisode
  const discussionSubject = Number(episodeInfo.subjectId)
  const discussionEpisode = playingEpisode?.number != null ? episodeInfo.episodes?.get(playingEpisode.number)?.id : undefined
  const headerEpisodeInfo = headerEpisode?.number != null ? episodeInfo.episodes?.get(headerEpisode.number) : undefined
  const watchedItems = animeItems.filter(item => item.status === '在看')
  const resolvingBar = resolving && (
    <div className="screening-playback-notice" role="status">
      <LoadingSpinner size="sm" inline />
      <span>{resolvingHint || '正在准备播放…'}</span>
      <button className="btn" onClick={() => void handleTryNextLineOrSource()}>换下一线路</button>
      <button className="btn" onClick={cancelResolve}>取消</button>
    </div>
  )
  const errorBar = errorMsg && (
    <div className="screening-playback-notice is-error" role="alert">
      <span>{errorMsg}</span>
      {activeEpisode && <button className="btn" onClick={() => handlePlayEpisode(activeEpisode)}>重试本集</button>}
      {(selectedWork || totalHitCount > 0) && <button className="btn"
        onClick={() => void handleTryNextLineOrSource()}>切换下一线路或来源</button>}
    </div>
  )

  return (
    <>
    <header className="screening-header">
      {modeTabs}
      <span className="screening-title" title={headerEpisodeInfo?.description || selectedWork?.title}>
        {selectedWork ? [selectedWork.title, headerEpisode?.label, headerEpisodeInfo?.name].filter(Boolean).join(' · ') : '私人放映厅'}
      </span>
      <details className="screening-popover">
        <summary title={targetAnime?.title}>{targetAnime?.title ?? '关联藏品'}</summary>
        <div>
            <StudioSelect
              className="studio-select-inline"
              value={targetAnime?.id != null ? String(targetAnime.id) : ''}
              onChange={(val) => {
                const nextId = val ? Number(val) : null
                const picked = nextId != null ? animeItems.find((a) => a.id === nextId) ?? null : null
                onSelectTargetAnime(picked)
              }}
              ariaLabel="关联藏品动画"
              minMenuWidth={220}
              maxMenuWidth={320}
              options={[
                { value: '', label: '不关联' },
                ...animeItems.map((a) => ({
                  value: String(a.id),
                  label: a.title,
                  sublabel: `进度 ${a.progressPrimary}/${a.progressTotal || '?'}`
                }))
              ]}
            />

            {targetAnime && (
              <button className="btn btn-primary" disabled={!round.target} onClick={handleSyncWatched}>
                {round.active && (round.active.state === "PAUSED" ? "重看暂停 · " : "第 "+round.active.number+" 遍 · ")}
                {activeEpisode?.number
                  ? `标记看到第 ${activeEpisode.number} 集`
                  : `看完本集 · 进度 +1`}
              </button>
            )}

        </div>
      </details>
      <div className="screening-actions">
        <IconButton icon="sidebar" label={panelOpen ? '收起选集与来源' : '展开选集与来源'}
          aria-expanded={panelOpen} onClick={() => setPanelOpen(value => !value)} />
        {theaterToggle}
        {(streamTicket || resolving) && <IconButton icon="close" label="退出播放" onClick={handleExitPlayback} />}
      </div>
    </header>
    {statusMsg && <div className="screening-feedback" role="status">{statusMsg}</div>}
    <div className={panelOpen ? 'online-player-layout' : 'online-player-layout is-panel-closed'}>

      {/* 左侧：视频主舞台 + 控制栏 */}
      <div className="online-player-stage">
        {streamTicket ? (
          <div className="online-video-frame">
            <UpscaledVideoStage
              videoRef={videoRef}
              onMiniWindow={openMiniWindow}
              canvasRef={upscaleCanvasRef}
              mode={upscaleMode}
              active
              mediaKey={streamTicket.token}
              onPlaybackTime={video => { if (readyPlaybackTokenRef.current === streamTicket.token) observeEpisode(video) }}
              skipWorkKey={activePlaybackRef.current?.key}
              playbackRate={playbackRate}
              onPlaybackRateChange={setPlaybackRate}
              onModeChange={(mode) => {
                setUpscaleMode(mode)
                const updated = { ...loadLocalDesktopSettings(), upscaleMode: mode }
                persistLocalDesktopSettings(updated)
                void studioApi.saveDesktopSettings(updated as unknown as Record<string, unknown>)
                  .catch(error => console.warn('保存播放画质失败', error))
              }}
              episodes={{
                previous: previousEpisode ? () => handlePlayEpisode(previousEpisode) : undefined,
                next: nextEpisode ? () => handlePlayEpisode(nextEpisode) : undefined
              }}
              onEnded={() => { if (autoNextEpisode && nextEpisode) handlePlayEpisode(nextEpisode) }}
              renderEnding={(clock, remaining) => (
                <PlaybackFinishCard key={streamTicket.token} work={targetAnime} episode={playingEpisode?.number}
                  clock={clock} remaining={remaining} autoNext={autoNextEpisode}
                  nextTitle={nextEpisode ? (
                    (nextEpisode.number != null && episodeInfo.episodes?.get(nextEpisode.number)?.name) || nextEpisode.label
                  ) : undefined}
                  onNext={nextEpisode ? () => handlePlayEpisode(nextEpisode) : undefined}
                  onCheckIn={targetAnime && playingEpisode?.number != null && round.target && playingEpisode.number > round.target.progressPrimary
                    ? handleSyncWatched : undefined} onUpdateCell={onUpdateCell} />
              )}
              onCapture={() => void handleCaptureFrame()}
              overlay={<>
                {discussionSubject > 0 && discussionEpisode && <PlaybackCommunity
                  key={discussionSubject + ':' + discussionEpisode}
                  subjectId={discussionSubject} episodeId={discussionEpisode} videoRef={videoRef} />}
                <div className="screening-stage-notices">{resolvingBar}{errorBar}</div>
                {captureStamp > 0 && <>
                  <div key={captureStamp} className="screening-capture-flash" aria-hidden="true" />
                  <div className="screening-capture-toast" role="status">已存入漫评</div>
                </>}
              </>}
              settings={<>
                <label><input type="checkbox" checked={autoMark} onChange={event => onAutoMarkChange(event.target.checked)} />播放达到 90% 自动记集</label>
                {targetAnime && <>
                  <PlaybackCharacterCards key={targetAnime.id} animeId={targetAnime.id} />
                  {playingEpisode && <PlaybackNotes key={targetAnime.id + ':' + playingEpisode.id}
                    work={targetAnime} episode={playingEpisode.number}
                    keySuffix={playingEpisode.number != null ? String(playingEpisode.number) : playingEpisode.id} getTime={getTime} />}
                </>}
                <button type="button" onClick={() => void handleTryNextLineOrSource()}>切换下一线路或来源</button>
                <label><input type="checkbox" checked={autoFallbackLine} onChange={event => setAutoFallbackLine(event.target.checked)} />失败自动换线</label>
                <label><input type="checkbox" checked={autoNextEpisode} onChange={event => setAutoNextEpisode(event.target.checked)} />自动连播</label>
              </>}
              style={{ width: '100%', height: '100%', borderRadius: 8 }}
            >
              <video
                ref={videoRef}
                crossOrigin="anonymous"
                style={{ width: '100%', height: '100%', background: '#000', borderRadius: 8 }}
                onTimeUpdate={() => saveActivePlayback(false)}
                onError={() => {
                  setErrorMsg(
                    '这条线路暂时播不了，请重试本集或换一条线路'
                  )
                }}
              />
            </UpscaledVideoStage>
          </div>
        ) : (
          <section className="screening-lobby">
            {resolvingBar}
            {errorBar}
            {resumeBanner && (
              <article className="screening-resume card-box">
                <CoverImage coverUrl={resumeBanner.work.coverUrl ?? ''} alt="" className="screening-resume-cover"
                  fallback={<div className="screening-resume-cover screening-cover-placeholder" aria-hidden="true"><PlayerIcon name="play" /></div>} />
                <div className="screening-resume-body">
                  <span>继续上次放映</span>
                  <strong>{resumeBanner.work.title}</strong>
                  <span>{resumeBanner.episode.label} · 上次看到 {formatPlaybackTime(resumeBanner.currentTime)}</span>
                  {!!resumeBanner.duration && <progress value={resumeBanner.currentTime} max={resumeBanner.duration} aria-label="上次放映进度" />}
                </div>
                <button className="btn btn-primary" disabled={resolving || loadingLines}
                  onClick={() => void handleResumeSaved()}>立即续播</button>
              </article>
            )}
            <h2>本库正在追的动画</h2>
            {!watchedItems.length && <p>把动画标记为「在看」后，就能在这里快速找片。</p>}
            <div className="screening-posters">
              {watchedItems.map(item => (
                <button type="button" className="screening-poster" key={item.id} title={item.title}
                  onClick={() => {
                    setPanelOpen(true)
                    setQuery(item.title)
                    if (targetAnime?.id === item.id) void runMultiSourceSearch(item.title)
                    else onSelectTargetAnime(item)
                  }}>
                  <CoverImage coverUrl={item.coverUrl} alt="" className="screening-poster-cover"
                    fallback={<span className="screening-poster-cover screening-cover-placeholder" aria-hidden="true">{item.title}</span>} />
                  <strong>{item.title}</strong>
                </button>
              ))}
            </div>
          </section>
        )}
      </div>

      {/* 右侧：全源并发检索 + 多来源结果切换 + 线路分集抽屉 */}
      <aside className="online-player-panel card-box" hidden={!panelOpen}>
        <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
          <input
            className="inline-input"
            style={{ flex: 1, minWidth: 0 }}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                void runMultiSourceSearch(query)
              }
            }}
            placeholder="输入番剧名，并发搜索全部来源..."
          />
          <button
            className="btn btn-primary"
            disabled={loadingSources || sources.length === 0 || !query.trim()}
            onClick={() => void runMultiSourceSearch(query)}
          >
            {anySearching ? '搜索中' : '全源搜索'}
          </button>
        </div>

        {(sourcesError || (!loadingSources && sources.length === 0)) && (
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8, padding: '8px 10px', borderRadius: 6, background: 'var(--bg-muted)', fontSize: '0.9231rem', color: 'var(--danger)' }}>
            <span>{sourcesError || '播放源列表加载失败或为空'}</span>
            <button className="btn" style={{ padding: '3px 8px', fontSize: '0.8846rem' }} onClick={() => void loadSources()}>
              重试加载
            </button>
          </div>
        )}

        {/* 多源状态胶囊栏：一目了然哪些源搜到了、哪些源失败可单源重试 */}
        {searchGroups.length > 0 && (
          <div style={{ display: 'flex', gap: 5, flexWrap: 'wrap' }}>
            <button
              className={`btn ${activeSourceFilter === 'ALL' ? 'btn-primary' : ''}`}
              style={{ padding: '3px 8px', fontSize: '0.8462rem' }}
              onClick={() => setActiveSourceFilter('ALL')}
            >
              全部 ({totalHitCount})
            </button>
            {searchGroups.map((g) => {
              const isAct = activeSourceFilter === g.source.id
              const failed = Boolean(g.error)
              return (
                <button
                  key={g.source.id}
                  className={`btn ${isAct ? 'btn-primary' : ''}`}
                  style={{
                    padding: '3px 8px',
                    fontSize: '0.8462rem',
                    borderColor: failed ? 'var(--danger)' : undefined,
                    color: !isAct && failed ? 'var(--danger)' : undefined
                  }}
                  title={
                    failed
                      ? `${g.source.name} 读取失败：${g.error}（点击单源重试）`
                      : `仅看 ${g.source.name} 的搜索结果`
                  }
                  onClick={() => {
                    if (failed) {
                      void runMultiSourceSearch(query, g.source.id)
                    } else {
                      setActiveSourceFilter(g.source.id)
                    }
                  }}
                >
                  {g.source.name}{' '}
                  {g.loading ? <LoadingSpinner size="sm" inline /> : failed ? '重试' : `(${g.results.length})`}
                </button>
              )
            })}
          </div>
        )}

        {/* 聚合匹配结果（带来源徽标，点一下立即切换来源与线路） */}
        {selectedWork && !matchesExpanded && lines.length > 0 && flattenedMatches.length > 0 && (
          <div className="screening-match-summary">
            <span title={selectedWork.title}>{selectedSourceName} · {selectedWork.title}</span>
            <button className="btn" onClick={() => setMatchesExpanded(true)}>换匹配</button>
          </div>
        )}
        {flattenedMatches.length > 0 && (matchesExpanded || !lines.length) && (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 5 }}>
            <div style={{ fontSize: '0.8846rem', color: 'var(--text-muted)', fontWeight: 600 }}>
              多源搜索匹配（{flattenedMatches.length}）
            </div>
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4, maxHeight: 150, overflowY: 'auto' }}>
              {flattenedMatches.map(({ source, work }) => {
                const isSel = selectedSourceId === source.id && selectedWork?.id === work.id
                return (
                  <button
                    key={`${source.id}:${work.id}`}
                    className={`online-work-row ${isSel ? 'active' : ''}`}
                    onClick={() => void loadEpisodesForWork(source.id, work)}
                  >
                    {work.coverUrl && (
                      <img
                        src={work.coverUrl}
                        alt={work.title}
                        className="online-work-thumb"
                        referrerPolicy="no-referrer"
                        onError={(e) => {
                          e.currentTarget.style.display = 'none'
                        }}
                      />
                    )}
                    <div style={{ minWidth: 0, flex: 1 }}>
                      <div style={{ fontSize: '0.9231rem', fontWeight: 600, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                        {work.title}
                      </div>
                      <div style={{ fontSize: '0.8077rem', color: 'var(--text-muted)' }}>
                        来源：{source.name}
                      </div>
                    </div>
                  </button>
                )
              })}
            </div>
          </div>
        )}

        {/* 线路切换 + 集数网格（解析期间绝不禁用，随时可秒切） */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8, flex: 1, minHeight: 0 }}>
          {loadingLines ? (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 10, padding: '8px 0' }}>
              <LoadingSpinner size="sm" inline label={`正在拉取 [${selectedSourceName}] 线路与分集...`} />
              <SkeletonRows count={3} />
            </div>
          ) : lines.length > 0 ? (
            <>
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 6 }}>
                <span style={{ fontSize: '0.8846rem', color: 'var(--text-muted)', fontWeight: 600 }}>
                  {selectedSourceName} · 可用线路（{lines.length}）
                </span>
              </div>
              <div style={{ display: 'flex', gap: 5, flexWrap: 'wrap' }}>
                {lines.map((line) => (
                  <button
                    key={line.id}
                    className={`btn ${currentLine?.id === line.id ? 'btn-primary' : ''}`}
                    style={{ padding: '4px 9px', fontSize: '0.8846rem' }}
                    onClick={() => {
                      setSelectedLineId(line.id)
                      // 如果当前正在播/解析某集，切线路后顺手自动按同集号切换
                      if (activeEpisode && selectedWork && line.id !== currentLine?.id && line.episodes.length > 0) {
                        const matched =
                          (activeEpisode.number != null
                            ? line.episodes.find((e) => e.number === activeEpisode.number)
                            : undefined) ??
                          line.episodes.find((e) => e.label === activeEpisode.label) ??
                          line.episodes[0]
                        if (matched) {
                          void playEpisodeInternal(
                            selectedSourceId,
                            selectedWork,
                            lines,
                            line.id,
                            matched,
                            false
                          )
                        }
                      }
                    }}
                  >
                    {line.name} ({line.episodes.length})
                  </button>
                ))}
              </div>
              <div className="playback-episode-view">
                <span>选集</span>
                {episodeInfo.loading && <LoadingSpinner size="sm" inline label="正在读取分集资料" />}
                {episodeInfo.failed && <button className="btn" onClick={episodeInfo.retry}>重试分集资料</button>}
                <button className="btn" aria-pressed={detailedEpisodes}
                  onClick={() => setDetailedEpisodes(value => !value)}>{detailedEpisodes ? '切到网格' : '查看分集详情'}</button>
              </div>
              <div className={detailedEpisodes ? 'online-episode-grid is-detailed' : 'online-episode-grid'}>
                {(currentLine?.episodes ?? []).map((ep) => {
                  const isPlaying =
                    activeEpisode?.id === ep.id &&
                    selectedLineId === (currentLine?.id ?? '')
                  const info = ep.number != null ? episodeInfo.episodes?.get(ep.number) : undefined
                  const isWatched = targetAnime && ep.number != null && ep.number <= (round.target?.progressPrimary ?? 0)
                  const checkpoint = resumeKey ? resumeMap[resumeKey] : undefined
                  const hasResume = checkpoint && checkpoint.sourceId === selectedSourceId && checkpoint.lineId === currentLine?.id &&
                    checkpoint.episode.id === ep.id && checkpoint.currentTime > 0
                  return (
                    <button
                      key={`${currentLine?.id}:${ep.id}`}
                      className={['online-ep-btn', isPlaying && 'is-playing', isWatched && 'is-watched'].filter(Boolean).join(' ')}
                      aria-current={isPlaying ? 'true' : undefined}
                      onClick={() => handlePlayEpisode(ep)}
                      title={info?.name ? ep.label + ' · ' + info.name : ep.label}
                    >
                      {ep.label || `第 ${ep.number ?? '?'} 集`}
                      {detailedEpisodes && info?.name && <strong>{info.name}</strong>}
                      {detailedEpisodes && info?.description && <span className="playback-episode-description">{info.description}</span>}
                      {hasResume && <span className="online-ep-resume" aria-hidden="true"
                        style={{ width: checkpoint.duration ? `${Math.min(100, checkpoint.currentTime / checkpoint.duration * 100)}%` : '100%' }} />}
                    </button>
                  )
                })}
              </div>
            </>
          ) : (
            <div style={{ fontSize: '0.9231rem', color: 'var(--text-muted)', padding: '16px 4px', lineHeight: 1.6 }}>
              {anySearching
                ? '正在并发检索全部播放源，结果将逐个显示...'
                : '输入番剧名点击「全源搜索」后，所有可用来源、线路与分集将在此展示。'}
            </div>
          )}
        </div>
      </aside>
    </div>
    </>
  )
}
