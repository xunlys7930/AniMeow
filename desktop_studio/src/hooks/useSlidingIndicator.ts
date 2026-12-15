import { useEffect, useLayoutEffect, useRef, useState, type DependencyList, type RefObject } from 'react'
import {
  buildSlidingIndicatorKeyframes,
  computeRelativeIndicatorBox,
  isReducedMotionPreferred,
  measureRect,
  MOTION_EASING,
  type IndicatorBox
} from '../utils/continuityMotion'

export interface UseSlidingIndicatorOptions {
  axis?: 'x' | 'y'
  stretchOnMove?: boolean
  fixedHeight?: number
  disabled?: boolean
  duration?: number
}

function measureActiveBox(
  container: HTMLElement,
  activeSelector: string,
  fixedHeight?: number
): IndicatorBox | null {
  const activeEl = container.querySelector<HTMLElement>(activeSelector)
  if (!activeEl) return null
  return computeRelativeIndicatorBox(measureRect(container), measureRect(activeEl), {
    clientLeft: container.clientLeft,
    clientTop: container.clientTop,
    scrollLeft: container.scrollLeft,
    scrollTop: container.scrollTop,
    fixedHeight
  })
}

function boxesEqual(a: IndicatorBox | null, b: IndicatorBox | null): boolean {
  if (!a || !b) return a === b
  return (
    Math.abs(a.left - b.left) < 0.5 &&
    Math.abs(a.top - b.top) < 0.5 &&
    Math.abs(a.width - b.width) < 0.5 &&
    Math.abs(a.height - b.height) < 0.5
  )
}

/**
 * 复用滑动选中胶囊 Hook：基于 getBoundingClientRect 计算容器内相对坐标，
 * 避免 offsetParent 错位、支持延迟挂载容器与隐藏 Tab 唤醒静默对齐。
 */
export function useSlidingIndicator(
  containerRef: RefObject<HTMLElement | null>,
  activeSelector: string,
  deps: DependencyList,
  options?: UseSlidingIndicatorOptions
) {
  const [box, setBox] = useState<IndicatorBox | null>(null)
  const indicatorRef = useRef<HTMLSpanElement | null>(null)
  const prevBoxRef = useRef<IndicatorBox | null>(null)
  const observedContainerRef = useRef<HTMLElement | null>(null)
  const resizeObserverRef = useRef<ResizeObserver | null>(null)
  const pendingAnimRef = useRef<{ prev: IndicatorBox; next: IndicatorBox } | null>(null)
  const activeAnimRef = useRef<Animation | null>(null)

  const axis = options?.axis ?? 'x'
  const stretchOnMove = options?.stretchOnMove ?? false
  const fixedHeight = options?.fixedHeight
  const disabled = options?.disabled ?? false
  const duration = options?.duration ?? 200

  useLayoutEffect(() => {
    const container = containerRef.current
    if (container !== observedContainerRef.current) {
      resizeObserverRef.current?.disconnect()
      resizeObserverRef.current = null
      observedContainerRef.current = container
      if (container && typeof ResizeObserver !== 'undefined') {
        const observer = new ResizeObserver(() => {
          const next = measureActiveBox(container, activeSelector, fixedHeight)
          pendingAnimRef.current = null
          prevBoxRef.current = next
          setBox((prev) => (boxesEqual(prev, next) ? prev : next))
        })
        observer.observe(container)
        resizeObserverRef.current = observer
        // The observer delivers initial geometry after layout. Avoid forcing the
        // entire workspace to lay out synchronously on the first React commit.
        if (document.documentElement.dataset.startup) return
      }
    }

    if (!container) {
      prevBoxRef.current = null
      pendingAnimRef.current = null
      setBox((prev) => (prev ? null : prev))
      return
    }

    const nextBox = measureActiveBox(container, activeSelector, fixedHeight)
    if (!nextBox) {
      prevBoxRef.current = null
      pendingAnimRef.current = null
      setBox((prev) => (prev ? null : prev))
      return
    }

    const prevBox = prevBoxRef.current
    if (prevBox && !disabled && !isReducedMotionPreferred() && !boxesEqual(prevBox, nextBox)) {
      pendingAnimRef.current = { prev: prevBox, next: nextBox }
    } else {
      pendingAnimRef.current = null
    }
    prevBoxRef.current = nextBox
    setBox((prev) => (boxesEqual(prev, nextBox) ? prev : nextBox))
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps)

  useLayoutEffect(() => {
    const pending = pendingAnimRef.current
    const el = indicatorRef.current
    if (!pending || !el || typeof el.animate !== 'function') {
      pendingAnimRef.current = null
      return
    }
    pendingAnimRef.current = null

    if (activeAnimRef.current) {
      try {
        activeAnimRef.current.cancel()
      } catch (err) {
        console.warn('[useSlidingIndicator] cancel previous animation failed:', err)
      }
      activeAnimRef.current = null
    }

    const keyframes = buildSlidingIndicatorKeyframes(pending.prev, pending.next, {
      axis,
      stretchOnMove
    })
    if (!keyframes) return

    try {
      const anim = el.animate(keyframes, {
        duration,
        easing: MOTION_EASING.continuity
      })
      activeAnimRef.current = anim
      const clear = () => {
        if (activeAnimRef.current === anim) {
          activeAnimRef.current = null
        }
      }
      anim.onfinish = clear
      anim.oncancel = clear
    } catch (err) {
      console.warn('[useSlidingIndicator] animate fallback:', err)
    }
  }, [box, axis, stretchOnMove, duration])

  useEffect(() => {
    return () => {
      resizeObserverRef.current?.disconnect()
      resizeObserverRef.current = null
      observedContainerRef.current = null
    }
  }, [])

  return { box, indicatorRef }
}
