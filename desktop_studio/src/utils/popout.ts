import { emit, listen, type UnlistenFn } from '@tauri-apps/api/event'
import { getCurrentWindow } from '@tauri-apps/api/window'
import { studioApi } from '../api'
import type {
  AgentActiveContextChip,
  AgentUiActionCommand,
  MediaCarrier,
  StudioThemeId
} from '../types'

export const POPOUT_SYNC_EVENT = 'studio://popout-sync'

export const AGENT_POPOUT_LABEL = 'popout-agent'
export const AGENT_PILL_POPOUT_LABEL = 'popout-agent-pill'
export const QUICK_CAPTURE_POPOUT_LABEL = 'popout-quick-capture'
export const COMMAND_PALETTE_POPOUT_LABEL = 'popout-command-palette'

export const AGENT_PILL_STATE_EVENT = 'studio://agent-pill-state'
export const AGENT_PILL_ACTION_EVENT = 'studio://agent-pill-action'
export const AGENT_WINDOW_STATE_EVENT = 'studio://agent-window-state'

export type AgentWindowState = 'closed' | 'open' | 'floating'

export interface AgentPillSnapshot {
  status: 'running' | 'completed' | 'error' | 'idle'
  title: string
  detail: string
  pendingProposalCount: number
  canStop: boolean
}

export type AgentPillAction = 'expanded' | 'stop' | 'close'

export function workEditorPopoutLabel(kind: MediaCarrier, id: number): string {
  return `popout-work-${kind}-${id}`
}

export type PopoutKind =
  | 'work-editor'
  | 'agent'
  | 'agent-pill'
  | 'quick-capture'
  | 'command-palette'
  | 'mini-playback'

export interface PopoutSyncPayload {
  domain: 'items' | 'appearance' | 'all' | 'window-open' | 'context' | 'ui-action' | 'popout-params'
  sourceWindow?: string
  theme?: StudioThemeId
  fontScale?: 'compact' | 'normal' | 'comfortable'
  accentHex?: string
  reduceMotion?: boolean
  selectWork?: { kind: MediaCarrier; id: number } | null
  contextChip?: AgentActiveContextChip | null
  filterLabel?: string
  filteredWorkKeys?: string[]
  requestContext?: boolean
  uiAction?: AgentUiActionCommand
  commandTab?: string
  deskCommand?: string
  quickCaptureWork?: { kind: MediaCarrier; id: number } | null
}

export interface MiniPlaybackSource {
  src: string
  title: string
  hls: boolean
  subtitle?: string | null
  subtitleFormat?: 'ass' | 'vtt' | null
}

export interface ParsedPopoutRoute {
  kind: PopoutKind
  workKind?: MediaCarrier
  workId?: number
  initialTab?: string
  mini?: { source: MiniPlaybackSource; session: string; seek: number; startPlaying: boolean; initialRate: number }
}

export function parsePopoutRouteFromSearch(search: string): ParsedPopoutRoute | null {
  const params = new URLSearchParams(search)
  const raw = params.get('popout')
  if (raw === 'mini-playback') {
    const src = params.get('src') ?? ''
    const session = params.get('session') ?? ''
    const subtitle = params.get('subtitle') ?? ''
    if (!/^http:\/\/127\.0\.0\.1:\d+\/(media|proxy)\/[a-f0-9-]+$/i.test(src) ||
      !/^[a-f0-9-]{36}$/i.test(session)) return null
    const rate = Number(params.get('rate'))
    return { kind: raw, mini: {
      source: { src, title: params.get('name')?.slice(0, 200) || '迷你放映窗', hls: params.get('hls') === '1',
        subtitleFormat: params.get('subtitleFormat') === 'ass' ? 'ass' : 'vtt',
        subtitle: /^http:\/\/127\.0\.0\.1:\d+\/subtitle\/[a-f0-9-]+$/i.test(subtitle) ? subtitle : null },
      session, seek: Math.max(0, Math.min(86_400, Number(params.get('seek')) || 0)),
      startPlaying: params.get('playing') === '1', initialRate: rate >= 0.25 && rate <= 4 ? rate : 1
    } }
  }
  if (
    raw !== 'work-editor' &&
    raw !== 'agent' &&
    raw !== 'agent-pill' &&
    raw !== 'quick-capture' &&
    raw !== 'command-palette'
  ) {
    return null
  }
  if (raw === 'work-editor') {
    const wk = params.get('kind')
    const id = Number.parseInt(params.get('id') ?? '', 10)
    if (
      (wk === 'anime' || wk === 'book' || wk === 'game' || wk === 'audio') &&
      Number.isFinite(id) &&
      id > 0
    ) {
      return { kind: 'work-editor', workKind: wk, workId: id }
    }
    return null
  }
  if (raw === 'command-palette') {
    return { kind: 'command-palette', initialTab: params.get('tab') ?? 'online' }
  }
  return { kind: raw }
}

export function parsePopoutRouteFromLocation(): ParsedPopoutRoute | null {
  if (typeof window === 'undefined') return null
  return parsePopoutRouteFromSearch(window.location.search)
}

export function getCurrentWindowLabelSafe(): string {
  try {
    return getCurrentWindow().label
  } catch {
    return 'main'
  }
}

export async function emitPopoutSync(payload: Omit<PopoutSyncPayload, 'sourceWindow'>): Promise<void> {
  try {
    await emit(POPOUT_SYNC_EVENT, {
      ...payload,
      sourceWindow: getCurrentWindowLabelSafe()
    } satisfies PopoutSyncPayload)
  } catch {
    // 非 Tauri 浏览器预览环境忽略跨窗口广播
  }
}

export async function listenPopoutSync(
  handler: (payload: PopoutSyncPayload) => void
): Promise<UnlistenFn> {
  try {
    const myLabel = getCurrentWindowLabelSafe()
    return await listen<PopoutSyncPayload>(POPOUT_SYNC_EVENT, (ev) => {
      if (ev.payload?.sourceWindow && ev.payload.sourceWindow === myLabel) {
        return
      }
      handler(ev.payload)
    })
  } catch {
    return () => {}
  }
}

export function startNativeWindowDragFromEvent(e: React.MouseEvent<HTMLElement>): void {
  if (e.button !== 0) return
  const target = e.target as HTMLElement | null
  if (target?.closest('button, input, select, textarea, a, [role="button"]')) {
    return
  }
  try {
    const win = getCurrentWindow()
    if (e.detail === 2) {
      void win.toggleMaximize().catch(() => {})
    } else {
      void win.startDragging().catch(() => {})
    }
  } catch {
    // 非 Tauri 环境忽略
  }
}

export async function focusPopoutIfOpenSafe(label: string): Promise<boolean> {
  try {
    return await studioApi.focusPopoutIfOpen(label)
  } catch {
    return false
  }
}

export async function openWorkEditorPopout(
  kind: MediaCarrier,
  id: number,
  title: string
): Promise<void> {
  const query = new URLSearchParams({
    popout: 'work-editor',
    kind,
    id: String(id)
  }).toString()
  await studioApi.openPopoutWindow({
    label: workEditorPopoutLabel(kind, id),
    title: `编辑作品 · ${title}`,
    query,
    width: 620,
    height: 720
  })
}

export async function openAgentPopout(): Promise<void> {
  await studioApi.openPopoutWindow({
    label: AGENT_POPOUT_LABEL,
    title: '追番喵 · AI 助手',
    query: 'popout=agent',
    width: 640,
    height: 780
  })
}

export async function openQuickCapturePopout(defaultItem?: {
  kind: MediaCarrier
  id: number
} | null): Promise<void> {
  const sp = new URLSearchParams({ popout: 'quick-capture' })
  if (defaultItem) {
    sp.set('kind', defaultItem.kind)
    sp.set('id', String(defaultItem.id))
  }
  await studioApi.openPopoutWindow({
    label: QUICK_CAPTURE_POPOUT_LABEL,
    title: '追番喵 · 灵感速记',
    query: sp.toString(),
    width: 460,
    height: 420
  })
}

export async function openCommandPalettePopout(initialTab = 'online'): Promise<void> {
  const sp = new URLSearchParams({ popout: 'command-palette', tab: initialTab })
  await studioApi.openPopoutWindow({
    label: COMMAND_PALETTE_POPOUT_LABEL,
    title: '追番喵 · 检索与在线入库',
    query: sp.toString(),
    width: 840,
    height: 650
  })
}

export async function emitAgentPillAction(action: AgentPillAction): Promise<void> {
  try {
    await emit(AGENT_PILL_ACTION_EVENT, { action })
  } catch (err) {
    console.warn('[popout] 发送悬浮球操作事件失败:', err)
  }
}

export async function listenAgentPillAction(
  handler: (action: AgentPillAction) => void
): Promise<UnlistenFn> {
  try {
    return await listen<{ action?: AgentPillAction }>(AGENT_PILL_ACTION_EVENT, (ev) => {
      if (ev.payload?.action) {
        handler(ev.payload.action)
      }
    })
  } catch (err) {
    console.warn('[popout] 监听悬浮球操作事件失败:', err)
    return () => {}
  }
}

export async function listenAgentPillState(
  handler: (snapshot: AgentPillSnapshot) => void
): Promise<UnlistenFn> {
  try {
    return await listen<AgentPillSnapshot>(AGENT_PILL_STATE_EVENT, (ev) => {
      if (ev.payload) {
        handler(ev.payload)
      }
    })
  } catch (err) {
    console.warn('[popout] 监听悬浮球状态事件失败:', err)
    return () => {}
  }
}

export async function listenAgentWindowState(
  handler: (state: AgentWindowState) => void
): Promise<UnlistenFn> {
  try {
    return await listen<{ state?: AgentWindowState }>(AGENT_WINDOW_STATE_EVENT, (ev) => {
      if (ev.payload?.state) {
        handler(ev.payload.state)
      }
    })
  } catch (err) {
    console.warn('[popout] 监听 AI 窗口状态失败:', err)
    return () => {}
  }
}
