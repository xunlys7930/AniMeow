import { useEffect, useRef, type RefObject } from 'react'

export interface UseModalFocusRestoreOptions {
  onEscape?: () => void
  initialFocusSelector?: string
  disabled?: boolean
}

const FOCUSABLE_SELECTOR = [
  'button:not([disabled])',
  'a[href]',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])'
].join(',')

/**
 * 弹窗/抽屉无障碍焦点闭环 Hook：
 * 打开时记录原焦点并将焦点落至指定或首个可交互控件；支持 Esc 关闭；关闭或卸载时将焦点退回原触发控件。
 */
export function useModalFocusRestore(
  open: boolean,
  containerRef: RefObject<HTMLElement | null>,
  options?: UseModalFocusRestoreOptions
) {
  const previousFocusRef = useRef<HTMLElement | null>(null)
  const onEscapeRef = useRef(options?.onEscape)
  onEscapeRef.current = options?.onEscape

  const disabled = options?.disabled ?? false
  const initialFocusSelector = options?.initialFocusSelector

  useEffect(() => {
    if (disabled || !open) return

    const activeEl = document.activeElement
    if (activeEl instanceof HTMLElement) {
      previousFocusRef.current = activeEl
    }

    const rafId = window.requestAnimationFrame(() => {
      const container = containerRef.current
      if (!container) return
      // 若焦点已在容器内部（如内置输入框已主动聚焦），不再抢夺
      if (document.activeElement && container.contains(document.activeElement)) {
        return
      }
      const preferred =
        (initialFocusSelector
          ? container.querySelector<HTMLElement>(initialFocusSelector)
          : null) ??
        container.querySelector<HTMLElement>(FOCUSABLE_SELECTOR) ??
        container
      preferred.focus({ preventScroll: true })
    })

    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !e.defaultPrevented && onEscapeRef.current) {
        e.preventDefault()
        onEscapeRef.current()
      }
    }
    window.addEventListener('keydown', onKeyDown)

    return () => {
      window.cancelAnimationFrame(rafId)
      window.removeEventListener('keydown', onKeyDown)
      const prev = previousFocusRef.current
      previousFocusRef.current = null
      if (prev && prev.isConnected) {
        prev.focus({ preventScroll: true })
      }
    }
  }, [open, disabled, containerRef, initialFocusSelector])
}
