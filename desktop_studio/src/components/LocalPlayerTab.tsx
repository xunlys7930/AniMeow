import { useRoundPlayback } from './Rewatch'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { open } from '@tauri-apps/plugin-dialog'
import { studioApi } from '../api'
import { OnlineAnimePlayer } from './OnlineAnimePlayer'
import { useLocalCastControl } from './LocalCastControl'
import { AudioListeningStage } from './AudioListeningStage'
import { useAutoMarkEpisode } from '../hooks/useAutoMarkEpisode'
import { useOpenMiniPlayback } from './MiniPlaybackWindow'
import { PlaybackCommunity } from './PlaybackCommunity'
import { usePlaybackEpisodeInfo } from '../hooks/usePlaybackEpisodeInfo'
import { PlaybackFinishCard, PlaybackNotes } from './PlaybackNotes'
import { PlaybackCharacterCards } from './PlaybackCharacterCards'
import { capturePlaybackFrame, formatPlaybackTime } from '../utils/playbackControls'
import { IconButton } from './PlayerIcon'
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
  LocalPlaybackTicket,
  VaultFileRow,
  VaultRootRow
} from '../types'

interface LocalPlayerTabProps {
  ticket: LocalPlaybackTicket | null
  boundItem: CuratorItem | null
  items: CuratorItem[]
  animeItems: CuratorItem[]
  vaultRoots: VaultRootRow[]
  vaultRevision: number
  onlineTargetAnime: CuratorItem | null
  onlineSearchTitle?: string | null
  preferredMode: 'online' | 'local'
  onSelectOnlineAnime: (item: CuratorItem | null) => void
  onTicketChange: (ticket: LocalPlaybackTicket | null, item: CuratorItem | null) => void
  onPlayVaultFile: (file: VaultFileRow, item: CuratorItem | null) => Promise<void>
  onVaultChanged: () => Promise<void>
  onUpdateCell: (patch: CellPatch) => Promise<void>
  onSyncAnimeEpisodeWithUndo: (animeId: number, targetEpisode: number, automatic?: boolean) => Promise<void>
}

interface ParsedLyricLine {
  timeSec: number | null
  text: string
}

function parseLrcOrScript(raw: string | null): ParsedLyricLine[] {
  if (!raw) return []
  const lines = raw.replace(/\r\n/g, '\n').split('\n')
  const re = /^\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\](.*)$/
  return lines
    .map((line) => {
      const m = line.trim().match(re)
      if (!m) {
        return { timeSec: null, text: line }
      }
      const mins = Number.parseInt(m[1], 10)
      const secs = Number.parseInt(m[2], 10)
      const ms = m[3] ? Number.parseInt(m[3].padEnd(3, '0'), 10) : 0
      return {
        timeSec: mins * 60 + secs + ms / 1000,
        text: m[4].trim() || '...'
      }
    })
    .filter((item) => item.text.trim().length > 0)
}

export function LocalPlayerTab({
  ticket,
  boundItem,
  items,
  animeItems,
  vaultRoots,
  vaultRevision,
  onlineTargetAnime,
  onlineSearchTitle,
  preferredMode,
  onSelectOnlineAnime,
  onTicketChange,
  onPlayVaultFile,
  onVaultChanged,
  onUpdateCell,
  onSyncAnimeEpisodeWithUndo
}: LocalPlayerTabProps) {
  const initialDesktopPrefs = useMemo(() => loadLocalDesktopSettings(), [])
  const mediaRef = useRef<HTMLVideoElement | HTMLAudioElement | null>(null)
  const activeLyricRef = useRef<HTMLButtonElement>(null)
  const videoOnlyRef = useRef<HTMLVideoElement | null>(null)
  const canvasRef = useRef<HTMLCanvasElement | null>(null)
  const playerRef = useRef<HTMLDivElement>(null)
  const [theaterMode, setTheaterMode] = useState(false)
  const [autoMark, setAutoMark] = useState(() => localStorage.getItem('animeow_auto_mark_episode_v1') !== 'off')
  function changeAutoMark(enabled: boolean) {
    setAutoMark(enabled)
    try {
      localStorage.setItem('animeow_auto_mark_episode_v1', enabled ? 'on' : 'off')
    } catch (error) {
      console.warn('保存自动记集设置失败', error)
    }
  }
  const [playerMode, setPlayerMode] = useState<'online' | 'local'>(preferredMode)
  const [playbackRate, setPlaybackRate] = useState<number>(initialDesktopPrefs.defaultPlaybackRate)
  const [upscaleMode, setUpscaleMode] = useState<VideoUpscaleMode>(initialDesktopPrefs.upscaleMode)

  useEffect(() => {
    const onSettingsChanged = (e: Event) => {
      const detail = (e as CustomEvent).detail
      if (!detail || typeof detail !== 'object') return
      if (detail.upscaleMode) setUpscaleMode(detail.upscaleMode)
      if (typeof detail.defaultPlaybackRate === 'number') setPlaybackRate(detail.defaultPlaybackRate)
    }
    window.addEventListener(DESKTOP_SETTINGS_EVENT, onSettingsChanged)
    return () => window.removeEventListener(DESKTOP_SETTINGS_EVENT, onSettingsChanged)
  }, [])
  const [currentTime, setCurrentTime] = useState<number>(0)
  const [syncNotice, setSyncNotice] = useState<string | null>(null)
  const [errorMsg, setErrorMsg] = useState<string | null>(null)
  const [vaultFiles, setVaultFiles] = useState<VaultFileRow[]>([])
  const [vaultFilter, setVaultFilter] = useState<string>('')
  const [scanningFolder, setScanningFolder] = useState<boolean>(false)
  const [showVaultDrawer, setShowVaultDrawer] = useState<boolean>(false)

  useEffect(() => {
    function handleTheaterShortcut(event: KeyboardEvent) {
      const target = event.target
      if (event.key.toLowerCase() !== 't' || event.repeat || event.isComposing || event.defaultPrevented ||
        event.altKey || event.ctrlKey || event.metaKey || !playerRef.current?.getClientRects().length ||
        (target instanceof HTMLElement && (target.isContentEditable || target.closest('input, textarea, select, [role="dialog"]')))) return
      event.preventDefault()
      setTheaterMode(value => !value)
    }
    window.addEventListener('keydown', handleTheaterShortcut)
    return () => window.removeEventListener('keydown', handleTheaterShortcut)
  }, [])

  const refreshLocalVaultFiles = useCallback(async () => {
    try {
      const rows = await studioApi.listVaultFiles()
      setVaultFiles(rows)
    } catch {
      setVaultFiles([])
    }
  }, [])

  useEffect(() => {
    void refreshLocalVaultFiles()
  }, [refreshLocalVaultFiles, vaultRevision, vaultRoots.length])

  const filteredVaultFiles = useMemo(() => {
    const q = vaultFilter.trim().toLowerCase()
    if (!q) return vaultFiles
    return vaultFiles.filter((f) =>
      `${f.fileName} ${f.parsedTitle ?? ''} ${f.parsedRjCode ?? ''}`.toLowerCase().includes(q)
    )
  }, [vaultFiles, vaultFilter])

  const itemByKey = useMemo(
    () => new Map(items.map((it) => [`${it.kind}:${it.id}`, it])),
    [items]
  )

  const handleAddMediaFolder = async () => {
    setErrorMsg(null)
    try {
      const dir = await open({
        directory: true,
        multiple: false,
        title: '选择本机番剧或音声媒体文件夹'
      })
      if (typeof dir !== 'string') return
      setScanningFolder(true)
      const root = await studioApi.mountScanVault(dir, 'mixed')
      await onVaultChanged()
      await refreshLocalVaultFiles()
      setSyncNotice(`已扫描「${root.label}」，共索引 ${root.fileCount} 个本机媒体文件`)
      window.setTimeout(() => setSyncNotice(null), 3200)
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : String(err))
    } finally {
      setScanningFolder(false)
    }
  }

  useEffect(() => {
    setPlayerMode(preferredMode)
  }, [preferredMode, onlineTargetAnime?.id, ticket?.token])

  useEffect(() => {
    setUpscaleMode(loadLocalDesktopSettings().upscaleMode)
  }, [playerMode])

  const sourceFile = ticket ? vaultFiles.find(file => file.filePath === ticket.filePath) : undefined
  const localEpisode = sourceFile?.parsedEpisode
  const round = useRoundPlayback(boundItem,onSyncAnimeEpisodeWithUndo)
  const nextFile = round.target && localEpisode != null
    ? vaultFiles.find(file => file.boundKind === round.target?.kind && file.boundWorkId === round.target?.id && file.parsedEpisode === localEpisode + 1)
    : undefined
  const observeEpisode = useAutoMarkEpisode({
    mediaKey: ticket?.token, target: round.target, episode: localEpisode, enabled: autoMark,
    record: round.record
  })
  const isAudio = ticket?.mimeType.startsWith('audio/') ?? false
  const castControls = useLocalCastControl(ticket && !isAudio ? ticket.token : undefined, () => videoOnlyRef.current?.pause())
  const localEpisodeInfo = usePlaybackEpisodeInfo(ticket && !isAudio && (boundItem?.kind === 'anime'||boundItem?.kind==='live_action') ? boundItem : null)
  const localSubject = Number(localEpisodeInfo.subjectId)
  const localDiscussion = localEpisode != null ? localEpisodeInfo.episodes?.get(localEpisode)?.id : undefined
  const openMiniWindow = useOpenMiniPlayback(videoOnlyRef, ticket && !isAudio ? {
    src: ticket.streamUrl, title: ticket.fileName, subtitle: ticket.subtitleUrl, subtitleFormat: ticket.subtitleFormat, hls: false
  } : undefined, setErrorMsg)
  const parsedScript = useMemo(() => parseLrcOrScript(ticket?.scriptText ?? null), [ticket?.scriptText])

  const activeLyricIndex = useMemo(() => {
    let idx = -1
    for (let i = 0; i < parsedScript.length; i++) {
      const t = parsedScript[i].timeSec
      if (t != null && t <= currentTime + 0.15) {
        idx = i
      }
    }
    return idx
  }, [parsedScript, currentTime])

  useEffect(() => {
    if (mediaRef.current) {
      mediaRef.current.playbackRate = playbackRate
    }
  }, [playbackRate, ticket?.token])

  useEffect(() => {
    setCurrentTime(0)
  }, [ticket?.token])

  useEffect(() => {
    const line = activeLyricRef.current
    const list = line?.parentElement
    if (!line || !list) return
    const target = list.scrollTop + line.getBoundingClientRect().top - list.getBoundingClientRect().top -
      (list.clientHeight - line.clientHeight) / 2
    list.scrollTo({ top: target, behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth' })
  }, [activeLyricIndex])

  const handlePickDiskMedia = async () => {
    setErrorMsg(null)
    try {
      const mediaFile = await open({
        multiple: false,
        title: '选择本机视频或音声文件',
        filters: [
          {
            name: '本地媒体文件',
            extensions: ['mp4', 'mkv', 'webm', 'm4v', 'mp3', 'flac', 'wav', 'ogg', 'm4a']
          }
        ]
      })
      if (typeof mediaFile !== 'string') return

      const nextTicket = await studioApi.openLocalPlayer(mediaFile, null, null)
      onTicketChange(nextTicket, null)
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : String(err))
    }
  }

  const handleAttachSubtitleOrScript = async (kind: 'subtitle' | 'script') => {
    if (!ticket) return
    setErrorMsg(null)
    try {
      const picked = await open({
        multiple: false,
        title: kind === 'subtitle' ? '挂载外挂字幕 (.srt / .vtt / .ass / .ssa)' : '挂载音声台本或歌词 (.lrc / .txt)',
        filters:
          kind === 'subtitle'
            ? [{ name: '字幕文件', extensions: ['srt', 'vtt', 'ass', 'ssa'] }]
            : [{ name: '台本/LRC', extensions: ['lrc', 'txt'] }]
      })
      if (typeof picked !== 'string') return
      const nextTicket = await studioApi.openLocalPlayer(
        ticket.filePath,
        kind === 'subtitle' ? picked : null,
        kind === 'script' ? picked : null
      )
      onTicketChange(nextTicket, boundItem)
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : String(err))
    }
  }

  const handleSyncProgress = async () => {
    if (!boundItem) return
    if (boundItem.kind === 'anime'||boundItem.kind === 'live_action') {
      if(!round.target){setErrorMsg(round.error||'请先继续重看或等待进度加载');return}
      const nextEp=localEpisode??round.target.progressPrimary+1
      await round.record(boundItem.id,nextEp)
      setSyncNotice(`已将《${boundItem.title}》进度更新至第 ${nextEp} 集`)
    } else if (boundItem.kind === 'audio') {
      const addSecs = Math.max(60, Math.round(currentTime))
      const nextSecs = boundItem.progressPrimary + addSecs
      await onUpdateCell({ kind: 'audio', id: boundItem.id, progressPrimary: nextSecs })
      setSyncNotice(`已为《${boundItem.title}》累加收听进度 ${Math.round(addSecs / 60)} 分钟`)
    }
    window.setTimeout(() => setSyncNotice(null), 2600)
  }

  async function saveLocalFrame() {
    const video = videoOnlyRef.current
    if (!video || !boundItem) return
    try {
      const imageBase64 = capturePlaybackFrame(video, canvasRef.current)
      await studioApi.saveCapture({
        workKind: boundItem.kind, workId: boundItem.id, workTitle: boundItem.title,
        episodeHint: localEpisode ?? null, note: '[' + formatPlaybackTime(video.currentTime) + '] 截帧',
        imageBase64, appendToMemo: false
      })
      setSyncNotice('截帧已存入漫评')
      window.setTimeout(() => setSyncNotice(null), 2600)
    } catch (error) {
      console.warn('保存本地截帧失败', error)
      setErrorMsg('暂时无法截帧，请重试')
    }
  }

  const handleExitPlayback = () => {
    const el = mediaRef.current
    if (el) {
      try {
        el.pause()
        el.removeAttribute('src')
        el.load()
      } catch {
        // 忽略释放媒体元素时的非致命异常
      }
    }
    mediaRef.current = null
    videoOnlyRef.current = null
    setCurrentTime(0)
    setErrorMsg(null)
    setSyncNotice(null)
    onTicketChange(null, null)
  }

  const modeTabs = (
    <div className="segmented-group" aria-label="放映方式">
      <button type="button" className={`segmented-btn ${playerMode === 'online' ? 'active' : ''}`}
        aria-pressed={playerMode === 'online'} onClick={() => setPlayerMode('online')}>在线放映</button>
      <button type="button" className={`segmented-btn ${playerMode === 'local' ? 'active' : ''}`}
        aria-pressed={playerMode === 'local'} onClick={() => setPlayerMode('local')}>本地媒体</button>
    </div>
  )
  const theaterToggle = (
    <IconButton icon={theaterMode ? 'light' : 'theater'} label={theaterMode ? '开灯 (T)' : '关灯 (T)'}
      aria-pressed={theaterMode} onClick={() => setTheaterMode(value => !value)} />
  )

  async function openExternal(locate: boolean) {
    if (!ticket) return
    try {
      await studioApi.openExternalPlayer(ticket.filePath, locate)
    } catch (error) {
      console.warn('打开本地文件失败', error)
      setErrorMsg(locate ? '暂时无法定位文件' : '暂时无法打开外部播放器')
    }
  }

  return (
    <div ref={playerRef} className={theaterMode ? 'screening-room is-theater' : 'screening-room'}>
      <div
        className={`workspace-pane ${playerMode === 'online' ? 'is-active' : 'is-hidden'}`}
      >
        <OnlineAnimePlayer
          modeTabs={modeTabs}
          theaterToggle={theaterToggle}
          theaterMode={theaterMode}
          autoMark={autoMark}
          onAutoMarkChange={changeAutoMark}
          targetAnime={onlineTargetAnime}
          animeItems={animeItems}
          initialSearchTitle={onlineSearchTitle}
          onSelectTargetAnime={onSelectOnlineAnime}
          onUpdateCell={onUpdateCell}
          onSyncAnimeEpisodeWithUndo={onSyncAnimeEpisodeWithUndo}
        />
      </div>

      <div
        className={`workspace-pane ${playerMode === 'local' ? 'is-active' : 'is-hidden'}`}
      >
      <header className="screening-header">
        {modeTabs}
        <span className="screening-title" title={ticket?.fileName}>{ticket?.fileName ?? '本地媒体库'}</span>
        {boundItem && (
          <details className="screening-popover">
            <summary title={boundItem.title}>{boundItem.title}</summary>
            <div>
              <span>当前进度 {boundItem.progressPrimary}{boundItem.progressTotal > 0 ? ` / ${boundItem.progressTotal}` : ''}</span>
              {(boundItem.kind === 'anime' || boundItem.kind === 'live_action' || boundItem.kind === 'audio') &&
                <button className="btn" onClick={() => void handleSyncProgress().catch(error => {
                  console.warn('同步藏品进度失败', error)
                  setErrorMsg('暂时无法同步藏品进度，请重试')
                })}>{boundItem.kind !== 'audio' ? '看完本集 · 进度 +1' : '同步收听时长'}</button>}
            </div>
          </details>
        )}
        <div className="screening-actions">
          <details className="screening-popover">
            <summary>文件</summary>
            <div>
              <button className="btn" onClick={() => void handlePickDiskMedia()}>打开文件</button>
              <button className="btn" disabled={scanningFolder} onClick={() => void handleAddMediaFolder()}>
                {scanningFolder ? '正在扫描…' : '添加媒体文件夹'}
              </button>
              {ticket && isAudio && <>
                <button className="btn" onClick={() => void openExternal(true)}>定位文件</button>
              </>}
            </div>
          </details>
          {ticket && vaultFiles.length > 0 && <IconButton icon="sidebar" label={showVaultDrawer && !theaterMode ? '收起媒体库' : '展开媒体库'}
            aria-expanded={showVaultDrawer && !theaterMode} onClick={() => {
              if (theaterMode) { setTheaterMode(false); setShowVaultDrawer(true) }
              else setShowVaultDrawer(value => !value)
            }} />}
          {theaterToggle}
          {ticket && <IconButton icon="close" label="退出播放" onClick={handleExitPlayback} />}
        </div>
      </header>
      {errorMsg && <div className="screening-feedback is-error" role="alert">{errorMsg}</div>}
      {syncNotice && <div className="screening-feedback" role="status">{syncNotice}</div>}

      {!ticket ? (
        <div
          style={{
            flex: 1,
            minHeight: 0,
            overflowY: 'auto',
            padding: 24,
            display: 'flex',
            flexDirection: 'column',
            gap: 16,
            alignItems: 'center'
          }}
        >
          <div
            className="card-box screening-local-launch"
            style={{
              width: '100%',
              maxWidth: 760,
              padding: 24,
              textAlign: 'center',
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
              gap: 10
            }}
          >
            <div className="heading-font" style={{ fontSize: '1.1923rem', fontWeight: 700, color: 'var(--text-primary)' }}>
              本机视频与音声播放器
            </div>
            <div style={{ maxWidth: 540, color: 'var(--text-secondary)', fontSize: '0.9615rem', lineHeight: 1.65 }}>
              打开视频或音声，或者添加文件夹自动整理集数、字幕和台本。
            </div>
            <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', justifyContent: 'center', marginTop: 4 }}>
              <button className="btn btn-primary" onClick={handlePickDiskMedia}>
                打开文件
              </button>
              <button
                className="btn"
                disabled={scanningFolder}
                onClick={() => void handleAddMediaFolder()}
              >
                {scanningFolder ? '正在扫描文件夹...' : '添加媒体文件夹'}
              </button>
            </div>
          </div>

          <div
            className="card-box"
            style={{
              width: '100%',
              maxWidth: 760,
              padding: 16,
              display: 'flex',
              flexDirection: 'column',
              gap: 10
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
              <div>
                <div className="heading-font" style={{ fontSize: '1.0385rem', fontWeight: 700 }}>
                  本机媒体库（已挂载 {vaultRoots.length} 个文件夹 · {vaultFiles.length} 个文件）
                </div>
                {vaultRoots.length > 0 && (
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginTop: 6 }}>
                    {vaultRoots.map((r) => (
                      <span key={r.id} className="badge mono" title={r.path}>
                        {r.label} ({r.fileCount})
                      </span>
                    ))}
                  </div>
                )}
              </div>
              {vaultFiles.length > 0 && (
                <input
                  className="inline-input"
                  style={{ width: 220, height: 28 }}
                  value={vaultFilter}
                  onChange={(e) => setVaultFilter(e.target.value)}
                  placeholder="筛选文件名或番剧名..."
                />
              )}
            </div>

            {vaultFiles.length === 0 ? (
              <div style={{ color: 'var(--text-muted)', fontSize: '0.9231rem', padding: '8px 0' }}>
                尚未添加媒体文件夹。点击「添加媒体文件夹」即可自动扫描并关联藏品。
              </div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6, maxHeight: 340, overflowY: 'auto' }}>
                {filteredVaultFiles.slice(0, 80).map((f) => {
                  const matched =
                    f.boundKind && f.boundWorkId != null
                      ? itemByKey.get(`${f.boundKind}:${f.boundWorkId}`) ?? null
                      : null
                  return (
                    <div
                      key={f.id}
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'space-between',
                        gap: 10,
                        padding: '7px 10px',
                        borderRadius: 'var(--radius-sm)',
                        background: 'var(--bg-canvas)',
                        border: '1px solid var(--border-subtle)'
                      }}
                    >
                      <div style={{ minWidth: 0, flex: 1 }}>
                        <div
                          style={{
                            fontSize: '0.9615rem',
                            fontWeight: 600,
                            whiteSpace: 'nowrap',
                            overflow: 'hidden',
                            textOverflow: 'ellipsis'
                          }}
                          title={f.filePath}
                        >
                          {f.fileName}
                        </div>
                        <div style={{ fontSize: '0.8462rem', color: 'var(--text-muted)', marginTop: 2 }}>
                          {matched ? `已关联：${matched.title}` : f.parsedTitle || '未关联藏品'}
                          {f.parsedEpisode != null ? ` · 第 ${f.parsedEpisode} 集` : ''}
                          {f.subtitlePath ? ' · 含字幕' : ''}
                          {f.scriptPath ? ' · 含台本' : ''}
                        </div>
                      </div>
                      <button
                        className="btn btn-primary"
                        style={{ height: 26 }}
                        onClick={() => void onPlayVaultFile(f, matched)}
                      >
                        播放
                      </button>
                    </div>
                  )
                })}
              </div>
            )}
          </div>
        </div>
      ) : (
        <div className="local-playback-layout">
          {showVaultDrawer && !theaterMode && vaultFiles.length > 0 && (
            <div
              style={{
                width: 280,
                flexShrink: 0,
                borderRight: '1px solid var(--border-subtle)',
                background: 'var(--bg-panel)',
                display: 'flex',
                flexDirection: 'column',
                minHeight: 0
              }}
            >
              <div style={{ padding: 10, borderBottom: '1px solid var(--border-subtle)' }}>
                <input
                  className="inline-input"
                  style={{ width: '100%', height: 28 }}
                  value={vaultFilter}
                  onChange={(e) => setVaultFilter(e.target.value)}
                  placeholder="快速切换本机文件..."
                />
              </div>
              <div style={{ flex: 1, overflowY: 'auto', padding: 8, display: 'flex', flexDirection: 'column', gap: 5 }}>
                {filteredVaultFiles.slice(0, 100).map((f) => {
                  const matched =
                    f.boundKind && f.boundWorkId != null
                      ? itemByKey.get(`${f.boundKind}:${f.boundWorkId}`) ?? null
                      : null
                  const isCurrent = ticket.filePath === f.filePath
                  return (
                    <button
                      key={f.id}
                      className={`vault-drawer-item ${isCurrent ? 'active' : ''}`}
                      style={{ textAlign: 'left', flexDirection: 'column', alignItems: 'flex-start', gap: 2, padding: '6px 8px' }}
                      onClick={() => void onPlayVaultFile(f, matched)}
                      title={f.filePath}
                    >
                      <span className="vault-drawer-item-title">
                        {f.fileName}
                      </span>
                      <span className="vault-drawer-item-sub">
                        {matched ? matched.title : f.parsedTitle || '本机媒体'}
                        {f.parsedEpisode != null ? ` · EP ${f.parsedEpisode}` : ''}
                      </span>
                    </button>
                  )
                })}
              </div>
            </div>
          )}
          <div className="local-playback-stage">
            {isAudio ? (
              <AudioListeningStage key={ticket.token} mediaRef={mediaRef}
                src={ticket.streamUrl} title={ticket.fileName} workTitle={boundItem?.title} coverUrl={boundItem?.coverUrl}
                currentTime={currentTime} rate={playbackRate} onRateChange={setPlaybackRate}
                onTimeChange={setCurrentTime} onOpenExternal={() => void openExternal(false)}
                onAttachScript={() => void handleAttachSubtitleOrScript('script')} onError={setErrorMsg}
                extraControls={boundItem && <PlaybackNotes key={boundItem.id + ':' + ticket.filePath}
                  work={boundItem} keySuffix={ticket.filePath} getTime={() => mediaRef.current?.currentTime ?? 0} />} />
            ) : (
              <UpscaledVideoStage
                videoRef={videoOnlyRef}
                onMiniWindow={openMiniWindow}
                assSubtitleUrl={ticket.subtitleFormat === 'ass' ? ticket.subtitleUrl ?? undefined : undefined}
                canvasRef={canvasRef}
                onCapture={boundItem ? () => void saveLocalFrame() : undefined}
                overlay={<>
                  {localSubject > 0 && localDiscussion && <PlaybackCommunity key={localSubject + ':' + localDiscussion}
                    subjectId={localSubject} episodeId={localDiscussion} videoRef={videoOnlyRef} />}
                  {syncNotice && <div className="screening-capture-toast" role="status">{syncNotice}</div>}
                </>}
                mode={upscaleMode}
                active={Boolean(ticket && !isAudio)}
                playbackRate={playbackRate}
                onPlaybackRateChange={setPlaybackRate}
                onModeChange={(mode) => {
                  setUpscaleMode(mode)
                  const updated = { ...loadLocalDesktopSettings(), upscaleMode: mode }
                  persistLocalDesktopSettings(updated)
                  void studioApi.saveDesktopSettings(updated as unknown as Record<string, unknown>)
                    .catch(error => console.warn('保存播放画质失败', error))
                }}
                mediaKey={ticket.token}
                onPlaybackTime={observeEpisode}
                renderEnding={(clock, remaining) => (
                  <PlaybackFinishCard key={ticket.token} work={boundItem} episode={localEpisode}
                    clock={clock} remaining={remaining}
                    nextTitle={nextFile ? '第 ' + nextFile.parsedEpisode + ' 集' : undefined}
                    onNext={nextFile ? () => void onPlayVaultFile(nextFile, boundItem).catch(error => {
                      console.warn('打开下一集失败', error)
                      setErrorMsg('暂时无法打开下一集')
                    }) : undefined}
                    onCheckIn={round.target && localEpisode != null && localEpisode > round.target.progressPrimary
                      ? () => round.record(round.target!.id,localEpisode).catch(e=>setErrorMsg(String(e))) : undefined} onUpdateCell={onUpdateCell} />
                )}
                skipWorkKey={boundItem ? boundItem.kind + ':' + boundItem.id : 'file:' + ticket.filePath}
                onSubtitle={() => void handleAttachSubtitleOrScript('subtitle')}
                settings={<>
                  {castControls}
                  {round.target && <label><input type="checkbox" checked={autoMark}
                    onChange={event => changeAutoMark(event.target.checked)} />播放达到 90% 自动记集</label>}
                  {boundItem?.kind === 'anime' && <PlaybackCharacterCards key={boundItem.id} animeId={boundItem.id} />}
                  {boundItem && <PlaybackNotes key={boundItem.id + ':' + ticket.filePath} work={boundItem} episode={localEpisode}
                    keySuffix={localEpisode != null ? String(localEpisode) : ticket.filePath} getTime={() => mediaRef.current?.currentTime ?? 0} />}
                  <button type="button" onClick={() => void handleAttachSubtitleOrScript('script')}>加载台本</button>
                  <button type="button" onClick={() => void openExternal(false)}>外部播放器打开</button>
                  <button type="button" onClick={() => void openExternal(true)}>定位文件</button>
                </>}
                style={{ width: '100%', height: '100%', maxHeight: '100%' }}
              >
                <video
                  key={ticket.token}
                  ref={(el) => {
                    mediaRef.current = el
                    videoOnlyRef.current = el
                  }}
                  src={ticket.streamUrl}
                  autoPlay
                  crossOrigin="anonymous"
                  onTimeUpdate={(e) => setCurrentTime(e.currentTarget.currentTime)}
                  style={{ width: '100%', height: '100%', maxHeight: '100%', outline: 'none' }}
                >
                  {ticket.subtitleUrl && ticket.subtitleFormat !== 'ass' && (
                    <track
                      kind="subtitles"
                      src={ticket.subtitleUrl}
                      srcLang="zh"
                      label="外挂字幕"
                      default
                    />
                  )}
                </video>
              </UpscaledVideoStage>
            )}
          </div>

          {parsedScript.length > 0 && (
            <section className="listening-script" aria-label="同步台本">
              <h2>同步台本</h2>
              <div className="listening-script-lines">
                {parsedScript.map((line, index) => {
                  const active = index === activeLyricIndex
                  if (line.timeSec === null) return <p key={index}>{line.text}</p>
                  const seconds = line.timeSec
                  return (
                    <button type="button" key={index} aria-current={active ? 'true' : undefined}
                      ref={active ? activeLyricRef : undefined}
                      title={`跳到 ${formatPlaybackTime(seconds)}`}
                      onClick={() => {
                        const media = mediaRef.current
                        if (media && Number.isFinite(media.duration)) media.currentTime = Math.min(media.duration, seconds)
                      }}>{line.text}</button>
                  )
                })}
              </div>
            </section>
          )}
        </div>
      )}
      </div>
    </div>
  )
}
