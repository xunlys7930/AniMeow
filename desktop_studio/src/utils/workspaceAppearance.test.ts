import { afterEach, describe, expect, it, vi } from 'vitest'
import { DEFAULT_DESKTOP_SETTINGS, DESKTOP_SETTINGS_STORAGE_KEY } from './desktopSettings'
import {
  APPEARANCE_STORAGE_KEY, TAB_ORDER_STORAGE_KEY, THEME_STORAGE_KEY,
  loadInitialDesktopSettings
} from './workspaceAppearance'

describe('workspace settings initialization', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('preserves legacy appearance and tab order until unified settings exist', () => {
    const data = new Map<string, string>([
      [THEME_STORAGE_KEY, 'hinoki'],
      [APPEARANCE_STORAGE_KEY, JSON.stringify({ fontScale: 'compact', accentHex: '#123456' })],
      [TAB_ORDER_STORAGE_KEY, JSON.stringify(['curator', 'curator', 'unknown'])],
      ['animeow.studio.curatorView', 'table']
    ])
    vi.stubGlobal('localStorage', { getItem: (key: string) => data.get(key) ?? null })

    const initial = loadInitialDesktopSettings()
    expect(initial).toMatchObject({
      theme: 'hinoki', fontScale: 'compact', accentHex: '#123456', defaultSubView: 'table'
    })
    expect(initial.tabOrder).toEqual(DEFAULT_DESKTOP_SETTINGS.tabOrder)

    data.set(DESKTOP_SETTINGS_STORAGE_KEY, JSON.stringify({ theme: 'sakuga' }))
    expect(loadInitialDesktopSettings().theme).toBe('sakuga')
  })

  it('starts with defaults when WebView storage cannot be read', () => {
    vi.stubGlobal('localStorage', {
      getItem: () => { throw new DOMException('storage blocked', 'SecurityError') }
    })
    expect(loadInitialDesktopSettings()).toEqual(DEFAULT_DESKTOP_SETTINGS)
  })
})
