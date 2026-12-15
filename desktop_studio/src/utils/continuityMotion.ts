/**
 * 桌面工坊共用空间连续性动效工具（Web Animations API FLIP 与安全 View Transitions 封装）。
 * 所有插值仅驱动 transform / opacity / borderRadius 合成属性，避免触发布局重排。
 */

export interface MotionRect {
  left: number
  top: number
  width: number
  height: number
}

export type FlipAnchor = 'center' | 'top-left' | 'top-right'

export interface FlipDelta {
  dx: number
  dy: number
  sx: number
  sy: number
}

export interface FlipDeltaOptions {
  anchor?: FlipAnchor
  minScaleX?: number
  maxScaleX?: number
  minScaleY?: number
  maxScaleY?: number
  epsilonPx?: number
  epsilonScale?: number
}

export interface AnimateFlipOptions extends FlipDeltaOptions {
  duration?: number
  easing?: string
  baseOffset?: { x: number; y: number }
  knownToRect?: MotionRect
  fromOpacity?: number
  fromBorderRadius?: string
  toBorderRadius?: string
  skipWhenReduced?: boolean
}

export interface SafeViewTransitionOptions {
  skipWhenReduced?: boolean
}

export const MOTION_EASING = {
  continuity: 'cubic-bezier(0.32, 0.72, 0, 1)',
  snappy: 'cubic-bezier(0.22, 1, 0.36, 1)',
  standard: 'cubic-bezier(0.4, 0, 0.2, 1)',
  morph: 'cubic-bezier(0.24, 0.84, 0.24, 1)'
} as const

export interface InspectorMorphOrigin {
  rect: MotionRect
  kind: 'cover' | 'card' | 'row'
  coverSrc?: string | null
  fallbackBg?: string | null
  fallbackTitle?: string | null
  borderRadius?: string | null
}

export interface CoverMorphTransform {
  width: number
  height: number
  startTransform: string
  endTransform: string
  sx: number
  sy: number
}

export interface CoverMorphHandle {
  cancel: () => void
  animation: Animation | null
}

export interface LaunchCoverMorphOptions {
  targetEl?: HTMLElement | null
  zIndex?: number
  duration?: number
  easing?: string
}

export const MOTION_DURATION = {
  fast: 140,
  base: 180,
  morph: 220,
  reduced: 150
} as const

const activeFlipAnimations = new WeakMap<Element, Animation>()

function clamp(value: number, min?: number, max?: number): number {
  let next = value
  if (min !== undefined && next < min) next = min
  if (max !== undefined && next > max) next = max
  return next
}

function isValidRect(rect: MotionRect | null | undefined): rect is MotionRect {
  return Boolean(
    rect &&
      Number.isFinite(rect.left) &&
      Number.isFinite(rect.top) &&
      Number.isFinite(rect.width) &&
      Number.isFinite(rect.height) &&
      rect.width > 0 &&
      rect.height > 0
  )
}

/**
 * 判断是否应当减弱动态效果（兼容应用内开关与系统无障碍偏好，无 DOM 环境安全返回 false）。
 */
export function isReducedMotionPreferred(): boolean {
  if (typeof document !== 'undefined') {
    const docEl = document.documentElement
    if (docEl?.dataset?.reduceMotion === 'true'||docEl?.dataset?.motionTier==='lite'||docEl?.dataset?.motionTier==='off'||docEl?.dataset?.startup==='true') {
      return true
    }
  }
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    try {
      return window.matchMedia('(prefers-reduced-motion: reduce)').matches === true
    } catch (err) {
      console.warn('[continuityMotion] matchMedia check failed:', err)
    }
  }
  return false
}

/**
 * 安全测量元素当前视口矩形；不可见或未挂载时返回 null。
 */
export function measureRect(el: Element | null | undefined): MotionRect | null {
  if (!el || typeof el.getBoundingClientRect !== 'function') return null
  const r = el.getBoundingClientRect()
  if (
    !Number.isFinite(r.left) ||
    !Number.isFinite(r.top) ||
    !Number.isFinite(r.width) ||
    !Number.isFinite(r.height) ||
    r.width <= 0 ||
    r.height <= 0
  ) {
    return null
  }
  return { left: r.left, top: r.top, width: r.width, height: r.height }
}

/**
 * 基于默认的 transform-origin: center 计算从 from 到 to 的反向 FLIP 变换量。
 */
export function computeFlipDelta(
  from: MotionRect | null | undefined,
  to: MotionRect | null | undefined,
  options?: FlipDeltaOptions
): FlipDelta | null {
  if (!isValidRect(from) || !isValidRect(to)) return null

  const anchor: FlipAnchor = options?.anchor ?? 'center'
  const epsilonPx = options?.epsilonPx ?? 0.5
  const epsilonScale = options?.epsilonScale ?? 0.01

  const sx = clamp(from.width / to.width, options?.minScaleX, options?.maxScaleX)
  const sy = clamp(from.height / to.height, options?.minScaleY, options?.maxScaleY)

  let dx = 0
  let dy = 0

  if (anchor === 'top-right') {
    dx = from.left + from.width - (to.left + to.width) + (to.width * (1 - sx)) / 2
    dy = from.top - to.top - (to.height * (1 - sy)) / 2
  } else if (anchor === 'top-left') {
    dx = from.left - to.left - (to.width * (1 - sx)) / 2
    dy = from.top - to.top - (to.height * (1 - sy)) / 2
  } else {
    dx = from.left + from.width / 2 - (to.left + to.width / 2)
    dy = from.top + from.height / 2 - (to.top + to.height / 2)
  }

  if (
    Math.abs(dx) < epsilonPx &&
    Math.abs(dy) < epsilonPx &&
    Math.abs(sx - 1) < epsilonScale &&
    Math.abs(sy - 1) < epsilonScale
  ) {
    return null
  }

  return { dx, dy, sx, sy }
}

function cancelActiveFlip(el: Element): void {
  const prev = activeFlipAnimations.get(el)
  if (!prev) return
  activeFlipAnimations.delete(el)
  try {
    prev.cancel()
  } catch (err) {
    console.warn('[continuityMotion] cancel previous animation failed:', err)
  }
}

function trackAnimation(el: Element, anim: Animation): Animation {
  activeFlipAnimations.set(el, anim)
  const cleanup = () => {
    if (activeFlipAnimations.get(el) === anim) {
      activeFlipAnimations.delete(el)
    }
  }
  anim.onfinish = cleanup
  anim.oncancel = cleanup
  return anim
}

/**
 * 播放基于 Web Animations API 的 FLIP 形变过渡；支持中途打断接管与减弱动效降级。
 */
export function animateFlipMorph(
  el: Element | null | undefined,
  from: MotionRect | null | undefined,
  options?: AnimateFlipOptions
): Animation | null {
  if (!el || !isValidRect(from) || typeof el.animate !== 'function') return null

  cancelActiveFlip(el)

  const reduced = isReducedMotionPreferred()
  if (reduced) {
    if (options?.skipWhenReduced !== false) {
      return null
    }
    try {
      const anim = el.animate(
        [{ opacity: options?.fromOpacity ?? 0.6 }, { opacity: 1 }],
        {
          duration: MOTION_DURATION.reduced,
          easing: MOTION_EASING.standard
        }
      )
      return trackAnimation(el, anim)
    } catch (err) {
      console.warn('[continuityMotion] reduced fade animate failed:', err)
      return null
    }
  }

  const to = options?.knownToRect ?? measureRect(el)
  const delta = computeFlipDelta(from, to, options)
  if (!delta) return null

  const baseX = options?.baseOffset?.x ?? 0
  const baseY = options?.baseOffset?.y ?? 0

  const startFrame: Keyframe = {
    transform: `translate(${baseX + delta.dx}px, ${baseY + delta.dy}px) scale(${delta.sx}, ${delta.sy})`
  }
  const endFrame: Keyframe = {
    transform: `translate(${baseX}px, ${baseY}px) scale(1, 1)`
  }

  if (options?.fromOpacity !== undefined) {
    startFrame.opacity = options.fromOpacity
    endFrame.opacity = 1
  }
  if (options?.fromBorderRadius !== undefined && options?.toBorderRadius !== undefined) {
    startFrame.borderRadius = options.fromBorderRadius
    endFrame.borderRadius = options.toBorderRadius
  }

  try {
    const anim = el.animate([startFrame, endFrame], {
      duration: options?.duration ?? MOTION_DURATION.morph,
      easing: options?.easing ?? MOTION_EASING.continuity
    })
    return trackAnimation(el, anim)
  } catch (err) {
    console.warn('[continuityMotion] animateFlipMorph fallback:', err)
    return null
  }
}

interface ViewTransitionLike {
  updateCallbackDone?: Promise<unknown>
}

type DocumentWithViewTransition = Document & {
  startViewTransition?: (callback: () => unknown) => ViewTransitionLike
}

/**
 * 安全调用同文档 View Transitions API；不支持或减弱动效开启时直接更新 DOM。
 */
export async function runSafeViewTransition(
  update: () => unknown,
  options?: SafeViewTransitionOptions
): Promise<boolean> {
  const skipReduced = options?.skipWhenReduced !== false
  if (skipReduced && (isReducedMotionPreferred()|| (typeof document!=='undefined'&&document.documentElement?.dataset?.motionTier==='balanced'))) {
    await update()
    return false
  }

  const doc = typeof document !== 'undefined' ? (document as DocumentWithViewTransition) : null
  if (!doc || typeof doc.startViewTransition !== 'function') {
    await update()
    return false
  }

  let updateInvoked = false
  try {
    const transition = doc.startViewTransition(() => {
      updateInvoked = true
      return update()
    })
    if (transition?.updateCallbackDone) {
      await transition.updateCallbackDone
    }
    return true
  } catch (err) {
    if (err && typeof err === 'object' && 'name' in err && err.name === 'AbortError') {
      return false
    }
    if (!updateInvoked) {
      console.warn('[continuityMotion] startViewTransition failed before update, falling back:', err)
      await update()
      return false
    }
    throw err
  }
}

/**
 * 采集容器可视区域内匹配元素的位置快照，限制最大数量以防止长列表全量测量卡顿。
 */
export function captureVisibleRects(
  container: ParentNode | null | undefined,
  selector: string,
  keyAttr = 'data-flip-key',
  maxItems = 60
): Map<string, MotionRect> {
  const result = new Map<string, MotionRect>()
  if (!container || typeof container.querySelectorAll !== 'function') return result

  const containerRect =
    container instanceof Element ? measureRect(container) : null
  const viewportWidth = typeof window !== 'undefined' ? window.innerWidth : Number.POSITIVE_INFINITY
  const viewportHeight = typeof window !== 'undefined' ? window.innerHeight : Number.POSITIVE_INFINITY

  const boundLeft = containerRect ? Math.max(0, containerRect.left) : 0
  const boundTop = containerRect ? Math.max(0, containerRect.top) : 0
  const boundRight = containerRect
    ? Math.min(viewportWidth, containerRect.left + containerRect.width)
    : viewportWidth
  const boundBottom = containerRect
    ? Math.min(viewportHeight, containerRect.top + containerRect.height)
    : viewportHeight

  const nodes = container.querySelectorAll(selector)
  for (const node of nodes) {
    if (result.size >= maxItems) break
    const key = node.getAttribute(keyAttr)
    if (!key) continue
    const rect = measureRect(node)
    if (!rect) continue
    const intersects =
      rect.left + rect.width > boundLeft &&
      rect.left < boundRight &&
      rect.top + rect.height > boundTop &&
      rect.top < boundBottom
    if (intersects) {
      result.set(key, rect)
    }
  }

  return result
}

/**
 * 计算下拉弹层相对触发按钮水平中心的 transform-origin X 坐标，确保从触发边角生长展开。
 */
export function computePopoverOriginX(
  triggerRect: MotionRect,
  popoverLeft: number,
  popoverWidth: number,
  padding = 16
): number {
  if (!Number.isFinite(popoverWidth) || popoverWidth <= 0) return 0
  if (popoverWidth <= padding * 2) {
    return Math.max(0, popoverWidth / 2)
  }
  const triggerCenterX = triggerRect.left + triggerRect.width / 2
  const rawX = triggerCenterX - popoverLeft
  return clamp(rawX, padding, popoverWidth - padding)
}

/**
 * 计算列表或菜单项的轻量交错淡入延迟（限制尾部上限，防止长列表拖沓）。
 */
export function computeStaggerDelayMs(
  index: number,
  stepMs = 20,
  maxAnimatedItems = 8
): number {
  if (!Number.isFinite(index) || index <= 0) return 0
  const maxIdx = Math.max(0, maxAnimatedItems - 1)
  return Math.min(Math.floor(index), maxIdx) * Math.max(0, stepMs)
}

export interface IndicatorBox {
  left: number
  top: number
  width: number
  height: number
}

export interface SlidingIndicatorKeyframeOptions {
  axis?: 'x' | 'y'
  stretchOnMove?: boolean
}

/**
 * 基于 transform-origin: top left 生成滑动选中胶囊的纯合成动画关键帧。
 * 途中轻微伸展与垂向收敛，避免 width/height/left/top 触发布局重排。
 */
export function buildSlidingIndicatorKeyframes(
  prev: IndicatorBox,
  next: IndicatorBox,
  options?: SlidingIndicatorKeyframeOptions
): Keyframe[] | null {
  if (
    prev.width <= 0 ||
    prev.height <= 0 ||
    next.width <= 0 ||
    next.height <= 0 ||
    !Number.isFinite(prev.left) ||
    !Number.isFinite(prev.top) ||
    !Number.isFinite(next.left) ||
    !Number.isFinite(next.top)
  ) {
    return null
  }

  const moveX = Math.abs(prev.left - next.left)
  const moveY = Math.abs(prev.top - next.top)
  const diffW = Math.abs(prev.width - next.width)
  const diffH = Math.abs(prev.height - next.height)

  if (moveX < 0.5 && moveY < 0.5 && diffW < 0.5 && diffH < 0.5) {
    return null
  }

  const sx = clamp(prev.width / next.width, 0.25, 4)
  const sy = clamp(prev.height / next.height, 0.25, 4)
  const startTransform = `translate3d(${prev.left}px, ${prev.top}px, 0) scale(${sx}, ${sy})`
  const endTransform = `translate3d(${next.left}px, ${next.top}px, 0) scale(1, 1)`

  const axis = options?.axis ?? 'x'
  const primaryMove = axis === 'y' ? moveY : moveX
  if (options?.stretchOnMove && primaryMove > 12) {
    const midX = (prev.left + next.left) / 2
    const midY = (prev.top + next.top) / 2
    const baseMidSx = clamp(((prev.width + next.width) / 2) / next.width, 0.3, 3.6)
    const baseMidSy = clamp(((prev.height + next.height) / 2) / next.height, 0.3, 3.6)

    if (axis === 'x') {
      const stretchX = clamp(baseMidSx * 1.07, 0.35, 3.8)
      const squeezeY = clamp(baseMidSy * 0.9, 0.35, 3.5)
      const yComp = (next.height * (1 - squeezeY)) / 2
      return [
        { transform: startTransform, offset: 0 },
        {
          transform: `translate3d(${midX}px, ${midY + yComp}px, 0) scale(${stretchX}, ${squeezeY})`,
          offset: 0.42
        },
        { transform: endTransform, offset: 1 }
      ]
    }

    const squeezeX = clamp(baseMidSx * 0.97, 0.35, 3.5)
    const stretchY = clamp(baseMidSy * 1.06, 0.35, 3.8)
    const xComp = (next.width * (1 - squeezeX)) / 2
    return [
      { transform: startTransform, offset: 0 },
      {
        transform: `translate3d(${midX + xComp}px, ${midY}px, 0) scale(${squeezeX}, ${stretchY})`,
        offset: 0.42
      },
      { transform: endTransform, offset: 1 }
    ]
  }

  return [{ transform: startTransform }, { transform: endTransform }]
}

/**
 * 判断网格内卡片是否发生跨行折返大位移，防止跨行斜穿画面。
 */
export function shouldSkipCrossRowFlip(from: MotionRect, to: MotionRect): boolean {
  if (!isValidRect(from) || !isValidRect(to)) return false
  const dx = Math.abs(from.left - to.left)
  const dy = Math.abs(from.top - to.top)
  return dx > to.width * 1.4 && dy > to.height * 0.6
}

/**
 * 基于 getBoundingClientRect() 计算激活项相对容器 padding-box 的偏移，
 * 避免 offsetLeft/offsetTop 依赖 offsetParent 在未定位或滚动容器下的错位。
 */
export function computeRelativeIndicatorBox(
  containerRect: MotionRect | null | undefined,
  activeRect: MotionRect | null | undefined,
  options?: {
    clientLeft?: number
    clientTop?: number
    scrollLeft?: number
    scrollTop?: number
    fixedHeight?: number
  }
): IndicatorBox | null {
  if (!isValidRect(containerRect) || !isValidRect(activeRect)) return null
  const clientLeft = options?.clientLeft ?? 0
  const clientTop = options?.clientTop ?? 0
  const scrollLeft = options?.scrollLeft ?? 0
  const scrollTop = options?.scrollTop ?? 0
  const height = options?.fixedHeight ?? activeRect.height
  if (!Number.isFinite(height) || height <= 0) return null
  return {
    left: activeRect.left - containerRect.left - clientLeft + scrollLeft,
    top: activeRect.top - containerRect.top - clientTop + scrollTop,
    width: activeRect.width,
    height
  }
}

/**
 * 为大抽屉/右侧面板计算有界的触发方向引导位移，避免跨屏拉扯显得过快突兀。
 */
export function computeBoundedOriginOffset(
  from: MotionRect | null | undefined,
  to: MotionRect | null | undefined
): { dx: number; dy: number } {
  if (!isValidRect(from) || !isValidRect(to)) {
    return { dx: 16, dy: 0 }
  }
  const fromCx = from.left + from.width / 2
  const fromCy = from.top + from.height / 2
  const toCx = to.left + to.width / 2
  const toCy = to.top + to.height / 2
  return {
    dx: clamp((fromCx - toCx) * 0.22, -48, 24),
    dy: clamp((fromCy - toCy) * 0.18, -28, 28)
  }
}

/**
 * 基于起止元素中心距自适应计算封面连续形变时长（打开 340-420ms，切换 300-370ms）。
 */
export function computeCoverMorphDuration(
  from: MotionRect | null | undefined,
  to: MotionRect | null | undefined,
  mode: 'open' | 'switch' = 'open'
): number {
  if (!isValidRect(from) || !isValidRect(to)) {
    return mode === 'open' ? 360 : 320
  }
  const fromCx = from.left + from.width / 2
  const fromCy = from.top + from.height / 2
  const toCx = to.left + to.width / 2
  const toCy = to.top + to.height / 2
  const dist = Math.hypot(toCx - fromCx, toCy - fromCy)
  if (mode === 'switch') {
    return clamp(Math.round(300 + (dist / 1200) * 70), 300, 370)
  }
  return clamp(Math.round(340 + (dist / 1200) * 80), 340, 420)
}

/**
 * 基于 transform-origin: 0 0 计算高分辨率起点尺寸向目标缩略图矩形落位的纯合成帧。
 */
export function computeCoverMorphTransform(
  from: MotionRect | null | undefined,
  to: MotionRect | null | undefined
): CoverMorphTransform | null {
  if (!isValidRect(from) || !isValidRect(to)) return null
  const sx = to.width / from.width
  const sy = to.height / from.height
  const dx = to.left - from.left
  const dy = to.top - from.top
  if (
    Math.abs(dx) < 0.5 &&
    Math.abs(dy) < 0.5 &&
    Math.abs(sx - 1) < 0.01 &&
    Math.abs(sy - 1) < 0.01
  ) {
    return null
  }
  return {
    width: from.width,
    height: from.height,
    startTransform: `translate3d(${from.left}px, ${from.top}px, 0) scale(1, 1)`,
    endTransform: `translate3d(${to.left}px, ${to.top}px, 0) scale(${sx}, ${sy})`,
    sx,
    sy
  }
}

/**
 * 在顶层容器创建不被面板 overflow 裁剪的封面连续替身，驱动从原封面到详情头图的连续飞入与交接。
 */
export function launchCoverMorphOverlay(
  origin: InspectorMorphOrigin | null | undefined,
  toRect: MotionRect | null | undefined,
  options?: LaunchCoverMorphOptions
): CoverMorphHandle | null {
  if (typeof document === 'undefined' || !origin || isReducedMotionPreferred()) {
    return null
  }
  const geom = computeCoverMorphTransform(origin.rect, toRect)
  if (!geom || !toRect) return null

  if (
    typeof window !== 'undefined' &&
    Number.isFinite(window.innerWidth) &&
    Number.isFinite(window.innerHeight) &&
    window.innerWidth > 0 &&
    window.innerHeight > 0 &&
    (toRect.top + toRect.height < 0 ||
      toRect.top > window.innerHeight ||
      toRect.left + toRect.width < 0 ||
      toRect.left > window.innerWidth)
  ) {
    return null
  }

  const host = document.fullscreenElement ?? document.body
  if (!host) return null

  const ghost = document.createElement('div')
  ghost.className = 'inspector-cover-morph-ghost'
  ghost.style.width = `${geom.width}px`
  ghost.style.height = `${geom.height}px`
  ghost.style.zIndex = String(options?.zIndex ?? 490)
  ghost.style.borderRadius = origin.borderRadius || 'var(--radius-card)'
  ghost.style.background = origin.fallbackBg || 'var(--bg-panel)'
  ghost.style.transform = geom.startTransform

  if (origin.coverSrc) {
    const img = document.createElement('img')
    img.src = origin.coverSrc
    img.alt = ''
    img.draggable = false
    img.referrerPolicy = 'no-referrer'
    img.className = 'inspector-cover-morph-img'
    ghost.appendChild(img)
  } else if (origin.fallbackTitle) {
    const fallback = document.createElement('div')
    fallback.className = 'inspector-cover-morph-fallback'
    fallback.textContent = origin.fallbackTitle
    ghost.appendChild(fallback)
  }

  host.appendChild(ghost)

  const targetEl = options?.targetEl ?? null
  const prevOpacity = targetEl ? targetEl.style.opacity : ''
  if (targetEl) {
    targetEl.style.opacity = '0'
  }

  let cleaned = false
  const cleanup = () => {
    if (cleaned) return
    cleaned = true
    if (targetEl) {
      targetEl.style.opacity = prevOpacity
    }
    try {
      ghost.remove()
    } catch (err) {
      console.warn('[continuityMotion] remove cover morph ghost failed:', err)
    }
  }

  if (typeof ghost.animate !== 'function') {
    cleanup()
    return null
  }

  let anim: Animation | null = null
  try {
    anim = ghost.animate(
      [{ transform: geom.startTransform }, { transform: geom.endTransform }],
      {
        duration: options?.duration ?? computeCoverMorphDuration(origin.rect, toRect, 'open'),
        easing: options?.easing ?? MOTION_EASING.morph,
        fill: 'backwards'
      }
    )
    anim.onfinish = cleanup
    anim.oncancel = cleanup
  } catch (err) {
    console.warn('[continuityMotion] launchCoverMorphOverlay fallback:', err)
    cleanup()
    return null
  }

  return {
    animation: anim,
    cancel: () => {
      if (cleaned) return
      try {
        anim?.cancel()
      } catch (err) {
        console.warn('[continuityMotion] cancel cover morph failed:', err)
      }
      cleanup()
    }
  }
}
