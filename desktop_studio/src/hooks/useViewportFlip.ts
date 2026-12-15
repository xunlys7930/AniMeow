import { useLayoutEffect, useRef, type DependencyList, type RefObject } from 'react'
import {
  animateFlipMorph,
  isReducedMotionPreferred,
  measureRect,
  MOTION_DURATION,
  MOTION_EASING,
  shouldSkipCrossRowFlip,
  type MotionRect
} from '../utils/continuityMotion'

export interface UseViewportFlipOptions {
  maxItems?: number
  duration?: number
  avoidDiagonalCrossRow?: boolean
  disabled?: boolean
}

interface PendingFlipEntry {
  el: HTMLElement
  from: MotionRect
  to: MotionRect
  crossRow: boolean
}

/**
 * 可视区有限元素 FLIP 重排 Hook：
 * 严格遵循「单次纯读取 → 批量纯写入」两阶段，零读写交替强回流抖动。
 */
export function useViewportFlip(
  containerRef: RefObject<HTMLElement | null>,
  selector: string,
  deps: DependencyList,
  options?: UseViewportFlipOptions
) {
  const prevRectsRef = useRef<Map<string, MotionRect>>(new Map())
  const balanced = typeof document !== 'undefined' && document.documentElement?.dataset?.motionTier === 'balanced'
  const maxItems = Math.min(options?.maxItems ?? 24, balanced ? 8 : 24)
  const duration = options?.duration ?? 200
  const avoidDiagonal = options?.avoidDiagonalCrossRow ?? true
  const disabled = options?.disabled ?? false

  useLayoutEffect(() => {
    const container = containerRef.current
    if (!container || disabled || isReducedMotionPreferred()) {
      prevRectsRef.current = new Map()
      return
    }

    const containerRect = measureRect(container)
    const viewportW = typeof window !== 'undefined' ? window.innerWidth : Number.POSITIVE_INFINITY
    const viewportH = typeof window !== 'undefined' ? window.innerHeight : Number.POSITIVE_INFINITY
    const boundLeft = containerRect ? Math.max(0, containerRect.left) : 0
    const boundTop = containerRect ? Math.max(0, containerRect.top) : 0
    const boundRight = containerRect ? Math.min(viewportW, containerRect.left + containerRect.width) : viewportW
    const boundBottom = containerRect ? Math.min(viewportH, containerRect.top + containerRect.height) : viewportH

    const prevRects = prevRectsRef.current
    const nextRects = new Map<string, MotionRect>()
    const pendingFlips: PendingFlipEntry[] = []

    // 阶段 1（纯读取）：一次性采集可见元素坐标，同时构造下一轮快照
    const nodes = container.querySelectorAll<HTMLElement>(selector)
    for (const el of nodes) {
      if (nextRects.size >= maxItems) break
      const key = el.getAttribute('data-flip-key')
      if (!key) continue
      const to = measureRect(el)
      if (!to) continue
      const intersects =
        to.left + to.width > boundLeft &&
        to.left < boundRight &&
        to.top + to.height > boundTop &&
        to.top < boundBottom
      if (!intersects) continue

      nextRects.set(key, to)
      const from = prevRects.get(key)
      if (!from) continue
      if (
        Math.abs(from.left - to.left) < 0.5 &&
        Math.abs(from.top - to.top) < 0.5 &&
        Math.abs(from.width - to.width) < 0.5 &&
        Math.abs(from.height - to.height) < 0.5
      ) {
        continue
      }
      pendingFlips.push({
        el,
        from,
        to,
        crossRow: avoidDiagonal && shouldSkipCrossRowFlip(from, to)
      })
    }

    prevRectsRef.current = nextRects

    // 阶段 2（纯写入）：批量提交合成动画，不再触发布局读取
    for (const entry of pendingFlips) {
      if (entry.crossRow) {
        if (typeof entry.el.animate === 'function') {
          try {
            entry.el.animate([{ opacity: 0.45 }, { opacity: 1 }], {
              duration: MOTION_DURATION.fast,
              easing: MOTION_EASING.standard
            })
          } catch (err) {
            console.warn('[useViewportFlip] fade fallback failed:', err)
          }
        }
        continue
      }
      animateFlipMorph(entry.el, entry.from, {
        knownToRect: entry.to,
        duration,
        easing: MOTION_EASING.continuity,
        skipWhenReduced: true
      })
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps)
}
