import { useEffect } from 'react'
import { availableMonitors, getCurrentWindow } from '@tauri-apps/api/window'
import { PhysicalPosition, PhysicalSize } from '@tauri-apps/api/dpi'

type ScreenArea = {
  position: { x: number; y: number }
  size: { width: number; height: number }
  scaleFactor: number
}
type Bounds = { width: number; height: number; x: number; y: number }
const key = 'studio.main.bounds'
export function visibleBounds(b: Bounds, monitors: ScreenArea[]) {
  if (!b || ![b.width, b.height, b.x, b.y].every(Number.isSafeInteger) || b.width < 860 || b.height < 560) return
  const m = monitors.find(
    ({ position: p, size: s }) => b.x >= p.x && b.x < p.x + s.width && b.y >= p.y && b.y < p.y + s.height
  )
  if (!m) return
  const width = Math.min(m.size.width, Math.max(Math.round(860 * m.scaleFactor), b.width))
  const height = Math.min(m.size.height, Math.max(Math.round(560 * m.scaleFactor), b.height))
  return {
    width,
    height,
    x: Math.min(b.x, m.position.x + m.size.width - width),
    y: Math.min(b.y, m.position.y + m.size.height - height)
  }
}
export function useStudioWindow() {
  useEffect(() => {
    if (!('__TAURI_INTERNALS__' in window)) return
    const win = getCurrentWindow()
    let disposed = false,
      timer = 0
    const off: (() => void)[] = []
    async function save() {
      if ((await win.isMaximized()) || (await win.isMinimized()) || (await win.isFullscreen())) return
      const [p, s] = await Promise.all([win.outerPosition(), win.innerSize()])
      if (!disposed && p && s)
        localStorage.setItem(key, JSON.stringify({ x: p.x, y: p.y, width: s.width, height: s.height }))
    }
    function moved() {
      clearTimeout(timer)
      timer = window.setTimeout(() => void save().catch(console.warn), 350)
    }
    async function init() {
      try {
        const stored = localStorage.getItem(key)
        if (stored) {
          const b = visibleBounds(JSON.parse(stored), await availableMonitors())
          if (b && !disposed && !(await win.isMaximized()) && !disposed) {
            await win.setSize(new PhysicalSize(b.width, b.height))
            if (!disposed) await win.setPosition(new PhysicalPosition(b.x, b.y))
          }
        }
      } catch (e) {
        console.warn('使用默认窗口位置', e)
      }
      if (disposed) return
      for (const watch of [win.onMoved(moved), win.onResized(moved)]) {
        const unlisten = await watch
        if (disposed) unlisten()
        else off.push(unlisten)
      }
    }
    void init().catch(console.warn)
    return () => {
      disposed = true
      clearTimeout(timer)
      off.forEach((f) => f())
    }
  }, [])
}
