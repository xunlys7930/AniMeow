export const choices = { auto: '自动适配', full: '完整动效', balanced: '均衡', lite: '轻量' } as const
type Choice = keyof typeof choices
type Tier = Exclude<Choice, 'auto'> | 'off'
type Profile = { cores: number; memory?: number; pixels: number }
export function deviceTier({ cores, memory, pixels }: Profile): Exclude<Tier, 'off'> {
  if (cores <= 2 || (memory != null && memory <= 2)) return 'lite'
  if (cores <= 6 || (memory != null && memory <= 4) || pixels > 5500000) return 'balanced'
  return 'full'
}
export function classifyFrames(samples: number[]) {
  const sorted = samples.filter((t) => t > 0 && Number.isFinite(t)).sort((a, b) => a - b)
  if (!sorted.length || (sorted.length < 6 && sorted[0] < 50 && sorted.at(-1)! < 250)) return null
  const median = sorted[Math.floor(sorted.length / 2)]
  const slow = sorted.filter((v) => v > Math.max(22, Math.min(17, median) * 1.55)).length
  return {
    p95: Math.round(sorted[Math.ceil(sorted.length * 0.95) - 1]),
    slow,
    total: sorted.length,
    strained:
      sorted.at(-1)! >= 150 ||
      slow >= Math.max(3, sorted.length * 0.18) ||
      sorted.filter((v) => v >= 50).length >= 2,
    smooth: slow === 0 && median <= 18
  }
}
export function adjustBudget(
  level: number,
  ceiling: number,
  streak: number,
  score: NonNullable<ReturnType<typeof classifyFrames>>
) {
  const count = score.strained ? Math.min(0, streak) - 1 : score.smooth ? Math.max(0, streak) + 1 : 0
  if (count <= -2) return { level: Math.max(0, level - 1), streak: 0 }
  if (count >= 6) return { level: Math.min(ceiling, level + 1), streak: 0 }
  return { level, streak: count }
}
const key = 'studio.motion.mode.v1'
const tiers = ['lite', 'balanced', 'full'] as const
function load(): Choice {
  try {
    const value = localStorage.getItem(key)
    if (value && Object.hasOwn(choices, value)) return value as Choice
  } catch {}
  return 'auto'
}
let preference: Choice = 'auto',
  reduced = false,
  system = false
let ceiling = 1,
  level = 1,
  streak = 0
let last: ReturnType<typeof classifyFrames> = null
const subscribers = new Set<() => void>()
const active = (): Tier => (system || reduced ? 'off' : preference === 'auto' ? tiers[level] : preference)
let snapshot = { mode: preference, tier: active(), last, system, reduced } as {
  mode: Choice
  tier: Tier
  last: ReturnType<typeof classifyFrames>
  system: boolean
  reduced: boolean
}
function publish() {
  const tier = active()
  if (document.documentElement.dataset.motionTier !== tier) document.documentElement.dataset.motionTier = tier
  snapshot = { mode: preference, tier, last, system, reduced }
  subscribers.forEach((fn) => fn())
}
export const readBudget = () => snapshot
export function listenBudget(fn: () => void) {
  subscribers.add(fn)
  return () => {
    subscribers.delete(fn)
  }
}
export function changeMode(next: Choice) {
  preference = next
  try {
    localStorage.setItem(key, next)
  } catch (err) {
    console.warn('[motion] 无法保存本机动效选项', err)
  }
  level = ceiling
  streak = 0
  publish()
}
export function initMotion() {
  const root = document.documentElement
  const media = matchMedia('(prefers-reduced-motion: reduce)')
  const profile = () =>
    deviceTier({
      cores: navigator.hardwareConcurrency || 4,
      memory: (navigator as Navigator & { deviceMemory?: number }).deviceMemory,
      pixels: innerWidth * innerHeight * devicePixelRatio ** 2
    })
  preference = load()
  system = media.matches
  reduced = root.dataset.reduceMotion === 'true'
  level = ceiling = tiers.indexOf(profile())
  publish()
  let frame = 0,
    nextAllowed = 0,
    resizeTimer = 0
  const cancel = () => {
    cancelAnimationFrame(frame)
    frame = 0
  }
  const update = () => {
    system = media.matches
    reduced = root.dataset.reduceMotion === 'true'
    if (system || reduced) {
      cancel()
      streak = 0
    }
    publish()
  }
  const observer = new MutationObserver(update)
  observer.observe(root, { attributes: true, attributeFilter: ['data-reduce-motion'] })
  media.addEventListener('change', update)
  const resize = () => {
    clearTimeout(resizeTimer)
    resizeTimer = window.setTimeout(() => {
      const previous = ceiling
      ceiling = tiers.indexOf(profile())
      level = Math.min(ceiling, level === previous ? ceiling : level)
      publish()
    }, 240)
  }
  const sync = (e: StorageEvent) => {
    if (e.key === key) {
      preference = load()
      level = ceiling
      streak = 0
      publish()
    }
  }
  const visibility = () => {
    root.toggleAttribute('data-motion-hidden', document.hidden)
    if (document.hidden) {
      cancel()
      streak = 0
    }
  }
  visibility()
  // Short bursts after real interactions only. Never run a background FPS loop.
  const sample = () => {
    const start = performance.now()
    if (
      document.hidden ||
      frame ||
      start < nextAllowed ||
      active() === 'off' ||
      (preference !== 'auto' && !subscribers.size)
    )
      return
    nextAllowed = start + 1200
    let prev = start
    const gaps: number[] = []
    const tick = (now: number) => {
      if (document.hidden) {
        frame = 0
        return
      }
      if (now > prev) {
        gaps.push(now - prev)
        prev = now
      }
      if (now - start < 400 && gaps.length < 48) {
        frame = requestAnimationFrame(tick)
        return
      }
      frame = 0
      const score = classifyFrames(gaps)
      if (!score) return
      last = score
      if (preference === 'auto') {
        const next = adjustBudget(level, ceiling, streak, score)
        level = next.level
        streak = next.streak
      }
      publish()
    }
    frame = requestAnimationFrame(tick)
  }
  window.addEventListener('storage', sync)
  window.addEventListener('resize', resize)
  document.addEventListener('visibilitychange', visibility)
  window.addEventListener('pointerdown', sample, true)
  window.addEventListener('keydown', sample, true)
  return () => {
    cancel()
    clearTimeout(resizeTimer)
    observer.disconnect()
    media.removeEventListener('change', update)
    window.removeEventListener('storage', sync)
    window.removeEventListener('resize', resize)
    document.removeEventListener('visibilitychange', visibility)
    window.removeEventListener('pointerdown', sample, true)
    window.removeEventListener('keydown', sample, true)
  }
}
