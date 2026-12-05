import { useEffect, useRef, useState } from 'react'
import { studioApi } from '../../api'
import type { DesktopSettings } from '../../types'
import {
  loadLocalDesktopSettings,
  normalizeDesktopSettings,
  persistLocalDesktopSettings
} from '../../utils/desktopSettings'
import {
  emitAgentPillAction,
  listenAgentPillState,
  listenPopoutSync,
  type AgentPillSnapshot
} from '../../utils/popout'
import { AgentFloatingPill } from './AgentFloatingPill'

function hexToRgba(hex: string, alpha: number): string {
  const clean = hex.replace('#', '')
  if (clean.length !== 6) return `rgba(185, 59, 48, ${alpha})`
  const r = Number.parseInt(clean.slice(0, 2), 16)
  const g = Number.parseInt(clean.slice(2, 4), 16)
  const b = Number.parseInt(clean.slice(4, 6), 16)
  return `rgba(${r}, ${g}, ${b}, ${alpha})`
}

function applyPillAppearance(settings: DesktopSettings): void {
  document.documentElement.setAttribute('data-popout-transparent', 'true')
  document.documentElement.setAttribute('data-theme', settings.theme)
  document.documentElement.setAttribute('data-font-scale', settings.fontScale)
  document.documentElement.setAttribute(
    'data-reduce-motion',
    settings.reduceMotion ? 'true' : 'false'
  )
  const rootStyle = document.documentElement.style
  if (settings.accentHex) {
    rootStyle.setProperty('--accent', settings.accentHex)
    rootStyle.setProperty('--accent-soft', hexToRgba(settings.accentHex, 0.14))
  } else {
    rootStyle.removeProperty('--accent')
    rootStyle.removeProperty('--accent-soft')
  }
  const baseFont =
    settings.fontScale === 'compact'
      ? '11.5px'
      : settings.fontScale === 'comfortable'
        ? '15px'
        : '13px'
  rootStyle.setProperty('font-size', baseFont)
}

const DEFAULT_PILL_SNAPSHOT: AgentPillSnapshot = {
  status: 'idle',
  title: 'AI 助手',
  detail: '',
  pendingProposalCount: 0,
  canStop: false
}

/**
 * 独立系统级透明悬浮球窗口宿主：可自由拖出主窗口外与副屏，实时同步独立 AI 助手状态。
 */
export function AgentFloatingPillWindow() {
  const [settings, setSettings] = useState<DesktopSettings>(() => loadLocalDesktopSettings())
  const [pillState, setPillState] = useState<AgentPillSnapshot>(DEFAULT_PILL_SNAPSHOT)
  const pillWrapRef = useRef<HTMLDivElement | null>(null)

  useEffect(() => {
    applyPillAppearance(settings)
  }, [settings])

  useEffect(() => {
    let active = true
    void studioApi
      .getDesktopSettings()
      .then((remote) => {
        if (!active || !remote || typeof remote !== 'object') return
        const normalized = normalizeDesktopSettings(remote, loadLocalDesktopSettings())
        setSettings(normalized)
        persistLocalDesktopSettings(normalized)
      })
      .catch((err) => {
        console.warn('[AgentFloatingPillWindow] 加载外观设置失败:', err)
      })
    void studioApi
      .getAgentPillState()
      .then((snap) => {
        if (active && snap) {
          setPillState(snap)
        }
      })
      .catch((err) => {
        console.warn('[AgentFloatingPillWindow] 加载悬浮球状态失败:', err)
      })
    return () => {
      active = false
    }
  }, [])

  useEffect(() => {
    let unlistenPill: (() => void) | null = null
    let unlistenSync: (() => void) | null = null
    let disposed = false

    void listenAgentPillState((snap) => {
      setPillState(snap)
    }).then((fn) => {
      if (disposed) fn()
      else unlistenPill = fn
    })

    void listenPopoutSync((payload) => {
      if (payload.domain === 'appearance' || payload.domain === 'all') {
        setSettings((prev) => {
          const next: DesktopSettings = {
            ...prev,
            theme: payload.theme ?? prev.theme,
            fontScale: payload.fontScale ?? prev.fontScale,
            accentHex: payload.accentHex !== undefined ? payload.accentHex : prev.accentHex,
            reduceMotion:
              payload.reduceMotion !== undefined ? payload.reduceMotion : prev.reduceMotion
          }
          persistLocalDesktopSettings(next)
          return next
        })
      }
    }).then((fn) => {
      if (disposed) fn()
      else unlistenSync = fn
    })

    return () => {
      disposed = true
      unlistenPill?.()
      unlistenSync?.()
    }
  }, [])

  // 根据悬浮球实际内容宽高动态自适应无边框窗口尺寸，避免裁切投影或留出过大透明热区
  useEffect(() => {
    const el = pillWrapRef.current
    if (!el || typeof ResizeObserver === 'undefined') return
    let rafId = 0
    const syncSize = () => {
      const rect = el.getBoundingClientRect()
      if (rect.width <= 0 || rect.height <= 0) return
      const targetW = Math.ceil(rect.width) + 24
      const targetH = Math.ceil(rect.height) + 24
      void studioApi.resizeAgentPill(targetW, targetH).catch((err) => {
        console.warn('[AgentFloatingPillWindow] 自适应窗口尺寸失败:', err)
      })
    }
    const observer = new ResizeObserver(() => {
      if (rafId) window.cancelAnimationFrame(rafId)
      rafId = window.requestAnimationFrame(syncSize)
    })
    observer.observe(el)
    syncSize()
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId)
      observer.disconnect()
    }
  }, [pillState])

  return (
    <div className="agent-floating-pill-window-stage">
      <div ref={pillWrapRef} style={{ display: 'inline-flex' }}>
        <AgentFloatingPill
          standaloneWindow
          status={pillState.status}
          title={pillState.title}
          detail={pillState.detail}
          pendingProposalCount={pillState.pendingProposalCount}
          zIndex={10}
          onExpand={() => {
            void studioApi.exitAgentFloatingPill(true).catch((err) => {
              console.warn('[AgentFloatingPillWindow] 展开 AI 助手独立窗口失败:', err)
            })
          }}
          onStop={
            pillState.canStop
              ? () => {
                  void emitAgentPillAction('stop')
                }
              : undefined
          }
          onClose={() => {
            void emitAgentPillAction('close')
          }}
        />
      </div>
    </div>
  )
}
