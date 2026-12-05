import { DEFAULT_TAB_ORDER } from '../manualData'
import type { CuratorSubView, DesktopSettings, StudioThemeId, WorkspaceTab } from '../types'
import { DESKTOP_SETTINGS_STORAGE_KEY, loadLocalDesktopSettings } from './desktopSettings'

interface ThemeDescriptor {
  id: StudioThemeId
  shortName: string
  name: string
  craftNote: string
  swatchBg: string
  swatchAccent: string
}

export const STUDIO_THEMES: ThemeDescriptor[] = [
  {
    id: 'bunkobon',
    shortName: '文库活版',
    name: '文库活版 · Bunkobon',
    craftNote: '未漂白棉纸 · 宋体书眉 · 朱砂方印',
    swatchBg: '#f3eee2',
    swatchAccent: '#b53329'
  },
  {
    id: 'sakuga',
    shortName: '作画律表',
    name: '作画律表 · Sakuga',
    craftNote: '暖碳灰 · 24fps 帧尺 · 0px 制表线',
    swatchBg: '#151514',
    swatchAccent: '#e09b3d'
  },
  {
    id: 'halide',
    shortName: '银盐暗房',
    name: '银盐暗房 · 35mm',
    craftNote: '纯黑底片台 · 胶片齿孔 · 安全灯绯红',
    swatchBg: '#080808',
    swatchAccent: '#c93b35'
  },
  {
    id: 'cassette',
    shortName: '磁带机',
    name: '秋叶原磁带机 · Deck 98',
    craftNote: '复古暖灰机壳 · 机械硬阴影 · 荧光绿 VFD',
    swatchBg: '#dbd6ca',
    swatchAccent: '#e05224'
  },
  {
    id: 'hinoki',
    shortName: '桧木书斋',
    name: '桧木书斋 · Hinoki',
    craftNote: '烟熏胡桃侧栏 · 亚麻书桌 · 鼠尾草绿',
    swatchBg: '#ede8df',
    swatchAccent: '#3d6950'
  }
]

export const THEME_STORAGE_KEY = 'animeow.studio.theme'
export const APPEARANCE_STORAGE_KEY = 'animeow.studio.appearance.v1'

export interface CustomAppearance {
  accentHex: string
  fontScale: 'compact' | 'normal' | 'comfortable'
  wallpaperDataUrl: string
  wallpaperOpacity: number
}

export const DEFAULT_APPEARANCE: CustomAppearance = {
  accentHex: '',
  fontScale: 'normal',
  wallpaperDataUrl: '',
  wallpaperOpacity: 0.16
}

export const ACCENT_PRESETS = [
  { name: '跟随主题', hex: '' },
  { name: '松石绿', hex: '#2e7d5b' },
  { name: '绯樱粉', hex: '#d14d72' },
  { name: '晴空蓝', hex: '#2b6cb0' },
  { name: '琥珀金', hex: '#c07a24' },
  { name: '紫阳花', hex: '#6c5ce7' },
  { name: '朱砂红', hex: '#b83b32' },
  { name: '青瓷蓝', hex: '#1f8a96' }
]

export function loadInitialAppearance(): CustomAppearance {
  try {
    const raw = localStorage.getItem(APPEARANCE_STORAGE_KEY)
    if (!raw) return DEFAULT_APPEARANCE
    const p = JSON.parse(raw)
    return {
      accentHex: typeof p.accentHex === 'string' ? p.accentHex : '',
      fontScale:
        p.fontScale === 'compact' || p.fontScale === 'comfortable' ? p.fontScale : 'normal',
      wallpaperDataUrl: typeof p.wallpaperDataUrl === 'string' ? p.wallpaperDataUrl : '',
      wallpaperOpacity:
        typeof p.wallpaperOpacity === 'number'
          ? Math.max(0.04, Math.min(0.45, p.wallpaperOpacity))
          : 0.16
    }
  } catch {
    return DEFAULT_APPEARANCE
  }
}

export function hexToRgba(hex: string, alpha: number): string {
  const clean = hex.replace('#', '')
  if (clean.length !== 6) return `rgba(61, 105, 80, ${alpha})`
  const r = Number.parseInt(clean.slice(0, 2), 16)
  const g = Number.parseInt(clean.slice(2, 4), 16)
  const b = Number.parseInt(clean.slice(4, 6), 16)
  return `rgba(${r}, ${g}, ${b}, ${alpha})`
}

function loadInitialTheme(): StudioThemeId {
  try {
    const saved = localStorage.getItem(THEME_STORAGE_KEY)
    if (saved && STUDIO_THEMES.some((t) => t.id === saved)) {
      return saved as StudioThemeId
    }
  } catch {
    // ignore
  }
  return 'bunkobon'
}

export const TAB_ORDER_STORAGE_KEY = 'animeow.studio.tabOrder.v1'

function loadInitialTabOrder(): WorkspaceTab[] {
  try {
    const raw = localStorage.getItem(TAB_ORDER_STORAGE_KEY)
    if (raw) {
      const parsed = JSON.parse(raw)
      if (Array.isArray(parsed)) {
        const validSet = new Set<string>(DEFAULT_TAB_ORDER)
        const deduped: WorkspaceTab[] = []
        for (const id of parsed) {
          if (typeof id === 'string' && validSet.has(id) && !deduped.includes(id as WorkspaceTab)) {
            deduped.push(id as WorkspaceTab)
          }
        }
        for (const id of DEFAULT_TAB_ORDER) {
          if (!deduped.includes(id)) deduped.push(id)
        }
        return deduped
      }
    }
  } catch {
    // ignore
  }
  return [...DEFAULT_TAB_ORDER]
}

export function loadInitialDesktopSettings(): DesktopSettings {
  const base = loadLocalDesktopSettings()
  const legacyTheme = loadInitialTheme()
  const legacyAppearance = loadInitialAppearance()
  const legacyTabOrder = loadInitialTabOrder()
  let legacySubView: CuratorSubView = base.defaultSubView
  try {
    if (localStorage.getItem(DESKTOP_SETTINGS_STORAGE_KEY)) return base
    const sv = localStorage.getItem('animeow.studio.curatorView')
    if (sv === 'shelf' || sv === 'table' || sv === 'kanban') legacySubView = sv
  } catch {
    // ignore
  }
  return {
    ...base,
    theme: legacyTheme,
    accentHex: legacyAppearance.accentHex,
    fontScale: legacyAppearance.fontScale,
    wallpaperOpacity: legacyAppearance.wallpaperOpacity,
    defaultSubView: legacySubView,
    tabOrder: legacyTabOrder
  }
}
