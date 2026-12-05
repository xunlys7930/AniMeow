import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  animateFlipMorph,
  buildSlidingIndicatorKeyframes,
  computeBoundedOriginOffset,
  computeCoverMorphDuration,
  computeCoverMorphTransform,
  computeFlipDelta,
  computePopoverOriginX,
  computeRelativeIndicatorBox,
  computeStaggerDelayMs,
  launchCoverMorphOverlay,
  MOTION_DURATION,
  MOTION_EASING,
  runSafeViewTransition,
  shouldSkipCrossRowFlip
} from './continuityMotion'

interface MockAnimRecord {
  keyframes: Keyframe[]
  options: KeyframeAnimationOptions | undefined
  anim: Animation
}

function createMockElement(rect: { left: number; top: number; width: number; height: number }) {
  const calls: MockAnimRecord[] = []
  const el = {
    getBoundingClientRect: () => ({
      left: rect.left,
      top: rect.top,
      width: rect.width,
      height: rect.height,
      right: rect.left + rect.width,
      bottom: rect.top + rect.height,
      x: rect.left,
      y: rect.top,
      toJSON: () => rect
    }),
    animate: vi.fn((keyframes: Keyframe[], options?: KeyframeAnimationOptions) => {
      const anim = {
        cancel: vi.fn(),
        onfinish: null,
        oncancel: null
      } as unknown as Animation
      calls.push({ keyframes, options, anim })
      return anim
    })
  }
  return { el: el as unknown as Element, calls }
}

const origDocument = globalThis.document
const origWindow = globalThis.window

afterEach(() => {
  Object.defineProperty(globalThis, 'document', {
    value: origDocument,
    configurable: true,
    writable: true
  })
  Object.defineProperty(globalThis, 'window', {
    value: origWindow,
    configurable: true,
    writable: true
  })
  vi.restoreAllMocks()
})

describe('computeFlipDelta', () => {
  it('computes center-anchored delta accurately', () => {
    const delta = computeFlipDelta(
      { left: 100, top: 200, width: 80, height: 40 },
      { left: 200, top: 100, width: 160, height: 80 }
    )
    expect(delta).not.toBeNull()
    expect(delta!.dx).toBeCloseTo(-140, 5)
    expect(delta!.dy).toBeCloseTo(80, 5)
    expect(delta!.sx).toBeCloseTo(0.5, 5)
    expect(delta!.sy).toBeCloseTo(0.5, 5)
  })

  it('aligns top and right edges accurately under top-right anchor with scale clamping', () => {
    const from = { left: 500, top: 52, width: 492, height: 600 }
    const to = { left: 52, top: 52, width: 940, height: 600 }
    const delta = computeFlipDelta(from, to, {
      anchor: 'top-right',
      minScaleX: 0.4,
      maxScaleX: 1
    })
    expect(delta).not.toBeNull()
    // 验证变换后的视觉右边缘与上边缘贴合 from 的右上角
    const scaledWidth = to.width * delta!.sx
    const scaledHeight = to.height * delta!.sy
    const visualRight = to.left + to.width / 2 + delta!.dx + scaledWidth / 2
    const visualTop = to.top + to.height / 2 + delta!.dy - scaledHeight / 2
    expect(visualRight).toBeCloseTo(from.left + from.width, 4)
    expect(visualTop).toBeCloseTo(from.top, 4)
  })

  it('aligns top and left edges accurately under top-left anchor', () => {
    const from = { left: 40, top: 80, width: 120, height: 36 }
    const to = { left: 60, top: 90, width: 240, height: 180 }
    const delta = computeFlipDelta(from, to, { anchor: 'top-left' })
    expect(delta).not.toBeNull()
    const visualLeft = to.left + to.width / 2 + delta!.dx - (to.width * delta!.sx) / 2
    const visualTop = to.top + to.height / 2 + delta!.dy - (to.height * delta!.sy) / 2
    expect(visualLeft).toBeCloseTo(from.left, 4)
    expect(visualTop).toBeCloseTo(from.top, 4)
  })

  it('returns null when rect has zero size or negligible change', () => {
    expect(
      computeFlipDelta(
        { left: 0, top: 0, width: 0, height: 40 },
        { left: 0, top: 0, width: 100, height: 40 }
      )
    ).toBeNull()

    expect(
      computeFlipDelta(
        { left: 10, top: 20, width: 100, height: 50 },
        { left: 10.2, top: 20.1, width: 100.2, height: 50.1 }
      )
    ).toBeNull()
  })
})

describe('animateFlipMorph', () => {
  it('runs transform keyframes with baseOffset and cancels previous animation on interruption', () => {
    const { el, calls } = createMockElement({ left: 100, top: 100, width: 400, height: 300 })

    const first = animateFlipMorph(
      el,
      { left: 300, top: 200, width: 200, height: 150 },
      {
        baseOffset: { x: 20, y: -10 },
        duration: MOTION_DURATION.base,
        easing: MOTION_EASING.continuity,
        fromOpacity: 0.4,
        fromBorderRadius: '28px',
        toBorderRadius: '14px'
      }
    )
    expect(first).not.toBeNull()
    expect(calls).toHaveLength(1)
    expect(calls[0].options).toEqual({
      duration: MOTION_DURATION.base,
      easing: MOTION_EASING.continuity
    })
    expect(calls[0].keyframes[0]).toMatchObject({
      transform: 'translate(120px, 15px) scale(0.5, 0.5)',
      opacity: 0.4,
      borderRadius: '28px'
    })
    expect(calls[0].keyframes[1]).toMatchObject({
      transform: 'translate(20px, -10px) scale(1, 1)',
      opacity: 1,
      borderRadius: '14px'
    })

    // 连续第二次触发应立即取消前一次动画（中途打断接管）
    const second = animateFlipMorph(el, { left: 50, top: 50, width: 200, height: 150 })
    expect(second).not.toBeNull()
    expect(calls[0].anim.cancel).toHaveBeenCalledTimes(1)
  })

  it('respects dataset.reduceMotion and supports reduced fade fallback', () => {
    Object.defineProperty(globalThis, 'document', {
      value: { documentElement: { dataset: { reduceMotion: 'true' } } },
      configurable: true
    })

    const { el, calls } = createMockElement({ left: 0, top: 0, width: 200, height: 100 })
    const skipped = animateFlipMorph(el, { left: 100, top: 100, width: 100, height: 50 })
    expect(skipped).toBeNull()
    expect(calls).toHaveLength(0)

    const faded = animateFlipMorph(
      el,
      { left: 100, top: 100, width: 100, height: 50 },
      { skipWhenReduced: false, fromOpacity: 0.5 }
    )
    expect(faded).not.toBeNull()
    expect(calls).toHaveLength(1)
    expect(calls[0].keyframes).toEqual([{ opacity: 0.5 }, { opacity: 1 }])
    expect(calls[0].options).toEqual({
      duration: MOTION_DURATION.reduced,
      easing: MOTION_EASING.standard
    })
  })

  it('degrades gracefully when el.animate throws', () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const el = {
      getBoundingClientRect: () => ({ left: 0, top: 0, width: 200, height: 100 }),
      animate: () => {
        throw new Error('animate unsupported')
      }
    } as unknown as Element

    const res = animateFlipMorph(el, { left: 40, top: 40, width: 100, height: 50 })
    expect(res).toBeNull()
    expect(warnSpy).toHaveBeenCalledTimes(1)
  })
})

describe('runSafeViewTransition', () => {
  it('runs update directly when startViewTransition is unavailable', async () => {
    Object.defineProperty(globalThis, 'document', {
      value: { documentElement: { dataset: {} } },
      configurable: true
    })
    const update = vi.fn()
    const usedTransition = await runSafeViewTransition(update)
    expect(usedTransition).toBe(false)
    expect(update).toHaveBeenCalledTimes(1)
  })

  it('uses startViewTransition when available and not reduced', async () => {
    const startViewTransition = vi.fn((cb: () => void) => {
      cb()
      return { updateCallbackDone: Promise.resolve() }
    })
    Object.defineProperty(globalThis, 'document', {
      value: {
        documentElement: { dataset: {} },
        startViewTransition
      },
      configurable: true
    })

    const update = vi.fn()
    const usedTransition = await runSafeViewTransition(update)
    expect(usedTransition).toBe(true)
    expect(startViewTransition).toHaveBeenCalledTimes(1)
    expect(update).toHaveBeenCalledTimes(1)
  })

  it('skips startViewTransition when reduceMotion is active', async () => {
    const startViewTransition = vi.fn()
    Object.defineProperty(globalThis, 'document', {
      value: {
        documentElement: { dataset: { reduceMotion: 'true' } },
        startViewTransition
      },
      configurable: true
    })

    const update = vi.fn()
    const usedTransition = await runSafeViewTransition(update)
    expect(usedTransition).toBe(false)
    expect(startViewTransition).not.toHaveBeenCalled()
    expect(update).toHaveBeenCalledTimes(1)
  })
})

describe('computePopoverOriginX', () => {
  it('centers on trigger and clamps within popover horizontal padding', () => {
    // 触发按钮中心 140，弹层 left=100, width=220 -> 40
    expect(
      computePopoverOriginX({ left: 120, top: 40, width: 40, height: 28 }, 100, 220)
    ).toBe(40)

    // 贴近左边缘触发 -> 钳制到 16
    expect(
      computePopoverOriginX({ left: 100, top: 40, width: 12, height: 28 }, 100, 220)
    ).toBe(16)

    // 贴近右边缘触发 -> 钳制到 220 - 16 = 204
    expect(
      computePopoverOriginX({ left: 308, top: 40, width: 12, height: 28 }, 100, 220)
    ).toBe(204)
  })

  it('returns midpoint for ultra-narrow popovers', () => {
    expect(
      computePopoverOriginX({ left: 10, top: 10, width: 20, height: 24 }, 10, 24)
    ).toBe(12)
  })
})

describe('computeStaggerDelayMs', () => {
  it('computes bounded stagger delays and guards non-positive indices', () => {
    expect(computeStaggerDelayMs(-1)).toBe(0)
    expect(computeStaggerDelayMs(0)).toBe(0)
    expect(computeStaggerDelayMs(3)).toBe(60)
    expect(computeStaggerDelayMs(7)).toBe(140)
    expect(computeStaggerDelayMs(25)).toBe(140)
  })
})

describe('buildSlidingIndicatorKeyframes', () => {
  it('builds 2-frame transform keyframes when stretchOnMove is disabled', () => {
    const frames = buildSlidingIndicatorKeyframes(
      { left: 10, top: 0, width: 60, height: 3 },
      { left: 100, top: 0, width: 90, height: 3 },
      { axis: 'x', stretchOnMove: false }
    )
    expect(frames).toHaveLength(2)
    expect(frames![0].transform).toContain('translate3d(10px, 0px, 0)')
    expect(frames![1].transform).toBe('translate3d(100px, 0px, 0) scale(1, 1)')
  })

  it('adds mid-flight stretch frame for large horizontal and vertical jumps', () => {
    const horiz = buildSlidingIndicatorKeyframes(
      { left: 2, top: 2, width: 48, height: 24 },
      { left: 110, top: 2, width: 48, height: 24 },
      { axis: 'x', stretchOnMove: true }
    )
    expect(horiz).toHaveLength(3)
    expect(horiz![1].offset).toBe(0.42)
    expect(String(horiz![1].transform)).toContain('scale(1.07, 0.9)')

    const vert = buildSlidingIndicatorKeyframes(
      { left: 0, top: 4, width: 180, height: 30 },
      { left: 0, top: 100, width: 180, height: 30 },
      { axis: 'y', stretchOnMove: true }
    )
    expect(vert).toHaveLength(3)
    expect(vert![1].offset).toBe(0.42)
    expect(String(vert![1].transform)).toContain('scale(0.97, 1.06)')
  })

  it('returns null for invalid sizes or negligible changes', () => {
    expect(
      buildSlidingIndicatorKeyframes(
        { left: 0, top: 0, width: 0, height: 20 },
        { left: 20, top: 0, width: 50, height: 20 }
      )
    ).toBeNull()

    expect(
      buildSlidingIndicatorKeyframes(
        { left: 10, top: 20, width: 50, height: 24 },
        { left: 10.2, top: 20.1, width: 50.2, height: 24.1 }
      )
    ).toBeNull()
  })
})

describe('shouldSkipCrossRowFlip', () => {
  it('returns false for same-row or vertical moves and true for diagonal cross-row jumps', () => {
    // 同行横向移动
    expect(
      shouldSkipCrossRowFlip(
        { left: 20, top: 40, width: 150, height: 220 },
        { left: 520, top: 40, width: 150, height: 220 }
      )
    ).toBe(false)

    // 纵向换行但横向未跨越超过 1.4 卡片宽度
    expect(
      shouldSkipCrossRowFlip(
        { left: 20, top: 40, width: 150, height: 220 },
        { left: 120, top: 280, width: 150, height: 220 }
      )
    ).toBe(false)

    // 跨行斜穿大横移
    expect(
      shouldSkipCrossRowFlip(
        { left: 520, top: 40, width: 150, height: 220 },
        { left: 20, top: 280, width: 150, height: 220 }
      )
    ).toBe(true)
  })
})

describe('computeRelativeIndicatorBox', () => {
  it('computes padding-box relative box accounting for border and scroll offsets', () => {
    const box = computeRelativeIndicatorBox(
      { left: 100, top: 200, width: 300, height: 32 },
      { left: 171, top: 201, width: 64, height: 30 },
      { clientLeft: 1, clientTop: 1, scrollLeft: 40, scrollTop: 0 }
    )
    expect(box).toEqual({ left: 110, top: 0, width: 64, height: 30 })
  })

  it('supports fixedHeight and returns null when hidden (zero size)', () => {
    expect(
      computeRelativeIndicatorBox(
        { left: 0, top: 0, width: 0, height: 0 },
        { left: 0, top: 0, width: 60, height: 30 }
      )
    ).toBeNull()

    const tabLine = computeRelativeIndicatorBox(
      { left: 10, top: 10, width: 500, height: 40 },
      { left: 110, top: 17, width: 72, height: 35 },
      { fixedHeight: 2.5 }
    )
    expect(tabLine).toEqual({ left: 100, top: 7, width: 72, height: 2.5 })
  })
})

describe('computeBoundedOriginOffset', () => {
  it('bounds directional offset cleanly and falls back when rect is invalid', () => {
    expect(computeBoundedOriginOffset(null, null)).toEqual({ dx: 16, dy: 0 })

    // 卡片在最左侧，检视器在最右侧，不应偏移超过 -48px
    const farLeft = computeBoundedOriginOffset(
      { left: 20, top: 100, width: 140, height: 200 },
      { left: 1000, top: 56, width: 356, height: 600 }
    )
    expect(farLeft.dx).toBe(-48)
    expect(farLeft.dy).toBe(-28)
  })
})

describe('computeCoverMorphDuration', () => {
  it('falls back cleanly on invalid rects and clamps near/far distances', () => {
    expect(computeCoverMorphDuration(null, null, 'open')).toBe(360)
    expect(computeCoverMorphDuration(null, null, 'switch')).toBe(320)

    const nearOpen = computeCoverMorphDuration(
      { left: 900, top: 80, width: 150, height: 225 },
      { left: 1020, top: 96, width: 68, height: 94 },
      'open'
    )
    expect(nearOpen).toBeGreaterThanOrEqual(340)
    expect(nearOpen).toBeLessThanOrEqual(420)

    const farOpen = computeCoverMorphDuration(
      { left: 20, top: 700, width: 150, height: 225 },
      { left: 1800, top: 80, width: 68, height: 94 },
      'open'
    )
    expect(farOpen).toBe(420)

    const nearSwitch = computeCoverMorphDuration(
      { left: 960, top: 100, width: 150, height: 225 },
      { left: 1020, top: 96, width: 68, height: 94 },
      'switch'
    )
    expect(nearSwitch).toBeGreaterThanOrEqual(300)
    expect(nearSwitch).toBeLessThanOrEqual(370)

    const farSwitch = computeCoverMorphDuration(
      { left: 20, top: 700, width: 150, height: 225 },
      { left: 1800, top: 80, width: 68, height: 94 },
      'switch'
    )
    expect(farSwitch).toBe(370)
  })
})

describe('computeCoverMorphTransform', () => {
  it('computes exact top-left transform keyframes and skips invalid or negligible rects', () => {
    const geom = computeCoverMorphTransform(
      { left: 100, top: 200, width: 160, height: 240 },
      { left: 1000, top: 96, width: 68, height: 96 }
    )
    expect(geom).not.toBeNull()
    expect(geom!.width).toBe(160)
    expect(geom!.height).toBe(240)
    expect(geom!.sx).toBeCloseTo(68 / 160, 5)
    expect(geom!.sy).toBeCloseTo(96 / 240, 5)
    expect(geom!.startTransform).toBe('translate3d(100px, 200px, 0) scale(1, 1)')
    expect(geom!.endTransform).toBe(`translate3d(1000px, 96px, 0) scale(${68 / 160}, ${96 / 240})`)

    expect(
      computeCoverMorphTransform(
        { left: 0, top: 0, width: 0, height: 100 },
        { left: 10, top: 10, width: 68, height: 94 }
      )
    ).toBeNull()

    expect(
      computeCoverMorphTransform(
        { left: 10, top: 20, width: 68, height: 94 },
        { left: 10.1, top: 20.1, width: 68.1, height: 94.1 }
      )
    ).toBeNull()
  })
})

describe('launchCoverMorphOverlay', () => {
  function setupMockDom(reduceMotion = false) {
    const bodyChildren: MockDomNode[] = []
    interface MockDomNode {
      tagName: string
      className: string
      style: Record<string, string>
      children: MockDomNode[]
      src?: string
      alt?: string
      draggable?: boolean
      referrerPolicy?: string
      textContent?: string
      appendChild: (child: MockDomNode) => MockDomNode
      remove: ReturnType<typeof vi.fn>
      animate?: ReturnType<typeof vi.fn>
    }
    const animCalls: MockAnimRecord[] = []

    const createNode = (tagName: string): MockDomNode => {
      const node: MockDomNode = {
        tagName,
        className: '',
        style: {},
        children: [],
        appendChild(child: MockDomNode) {
          node.children.push(child)
          return child
        },
        remove: vi.fn(() => {
          const idx = bodyChildren.indexOf(node)
          if (idx >= 0) bodyChildren.splice(idx, 1)
        }),
        animate: vi.fn((keyframes: Keyframe[], options?: KeyframeAnimationOptions) => {
          const anim = {
            cancel: vi.fn(),
            onfinish: null,
            oncancel: null
          } as unknown as Animation
          animCalls.push({ keyframes, options, anim })
          return anim
        })
      }
      return node
    }

    Object.defineProperty(globalThis, 'window', {
      value: { innerWidth: 1440, innerHeight: 900 },
      configurable: true
    })
    Object.defineProperty(globalThis, 'document', {
      value: {
        documentElement: { dataset: reduceMotion ? { reduceMotion: 'true' } : {} },
        fullscreenElement: null,
        body: {
          appendChild: vi.fn((node: MockDomNode) => {
            bodyChildren.push(node)
            return node
          })
        },
        createElement: vi.fn((tag: string) => createNode(tag))
      },
      configurable: true
    })

    return { bodyChildren, animCalls }
  }

  it('mounts image ghost, hides target opacity during flight, and cleans up on finish', () => {
    const { bodyChildren, animCalls } = setupMockDom(false)
    const targetEl = { style: { opacity: '0.9' } } as unknown as HTMLElement

    const handle = launchCoverMorphOverlay(
      {
        rect: { left: 80, top: 180, width: 160, height: 240 },
        kind: 'cover',
        coverSrc: 'http://127.0.0.1:4321/cover-cache/1.jpg',
        fallbackBg: '#123456',
        borderRadius: '10px'
      },
      { left: 1020, top: 96, width: 68, height: 96 },
      { targetEl, zIndex: 40, duration: 380 }
    )

    expect(handle).not.toBeNull()
    expect(bodyChildren).toHaveLength(1)
    expect(bodyChildren[0].className).toBe('inspector-cover-morph-ghost')
    expect(bodyChildren[0].style.zIndex).toBe('40')
    expect(bodyChildren[0].style.transform).toBe('translate3d(80px, 180px, 0) scale(1, 1)')
    expect(bodyChildren[0].children).toHaveLength(1)
    expect(bodyChildren[0].children[0].tagName).toBe('img')
    expect(bodyChildren[0].children[0].src).toBe('http://127.0.0.1:4321/cover-cache/1.jpg')
    expect(targetEl.style.opacity).toBe('0')
    expect(animCalls).toHaveLength(1)
    expect(animCalls[0].options).toEqual({
      duration: 380,
      easing: MOTION_EASING.morph,
      fill: 'backwards'
    })
    expect(animCalls[0].keyframes).toEqual([
      { transform: 'translate3d(80px, 180px, 0) scale(1, 1)' },
      { transform: `translate3d(1020px, 96px, 0) scale(${68 / 160}, ${96 / 240})` }
    ])

    animCalls[0].anim.onfinish?.(new Event('finish') as AnimationPlaybackEvent)
    expect(targetEl.style.opacity).toBe('0.9')
    expect(bodyChildren).toHaveLength(0)
  })

  it('renders title fallback when coverSrc is absent and cleans up on mid-flight cancel', () => {
    const { bodyChildren, animCalls } = setupMockDom(false)
    const targetEl = { style: { opacity: '' } } as unknown as HTMLElement

    const handle = launchCoverMorphOverlay(
      {
        rect: { left: 100, top: 200, width: 150, height: 225 },
        kind: 'cover',
        coverSrc: null,
        fallbackBg: 'linear-gradient(#111, #222)',
        fallbackTitle: '测试作品标题'
      },
      { left: 1000, top: 96, width: 68, height: 94 },
      { targetEl }
    )

    expect(handle).not.toBeNull()
    expect(bodyChildren).toHaveLength(1)
    expect(bodyChildren[0].children[0].tagName).toBe('div')
    expect(bodyChildren[0].children[0].className).toBe('inspector-cover-morph-fallback')
    expect(bodyChildren[0].children[0].textContent).toBe('测试作品标题')
    expect(targetEl.style.opacity).toBe('0')

    handle!.cancel()
    expect(animCalls[0].anim.cancel).toHaveBeenCalledTimes(1)
    expect(targetEl.style.opacity).toBe('')
    expect(bodyChildren).toHaveLength(0)
  })

  it('skips overlay and leaves target untouched when reduced motion is active', () => {
    const { bodyChildren, animCalls } = setupMockDom(true)
    const targetEl = { style: { opacity: '1' } } as unknown as HTMLElement

    const handle = launchCoverMorphOverlay(
      {
        rect: { left: 100, top: 200, width: 150, height: 225 },
        kind: 'cover',
        coverSrc: 'http://127.0.0.1:4321/cover-cache/1.jpg'
      },
      { left: 1000, top: 96, width: 68, height: 94 },
      { targetEl }
    )

    expect(handle).toBeNull()
    expect(bodyChildren).toHaveLength(0)
    expect(animCalls).toHaveLength(0)
    expect(targetEl.style.opacity).toBe('1')
  })
})
