import { clean, type Layout, type Page } from './model'
const bindings: Record<string, [string, string, number]> = {
  showCoverRating: ['rating', 'hidden', -1],
  showCoverStatus: ['status', 'hidden', -1],
  showCoverProgress: ['progress', 'hidden', -1],
  cardGapDp: ['grid', 'gap', 1],
  cardTitleSizeSp: ['title', 'font-size', 1],
  cardTitleLines: ['title', 'lines', 1],
  cardTitleWeight: ['title', 'font-weight', 1],
  coverCornerDp: ['cover', 'border-radius', 1],
  coverImageOpacity: ['cover', 'opacity', 100]
}
const fields: Record<string, string> = {
  title: 'title',
  metadata: 'meta',
  rating: 'rating',
  status: 'status',
  cover: 'cover',
  progress: 'progress',
  series_cover: 'series',
  detail_title: 'info',
  detail_cover: 'hero'
}
const bounded = (v: number) => Math.max(-96, Math.min(96, Math.round(v)))
export function importLayout(raw: unknown): Layout {
  if (!raw || typeof raw !== 'object') throw Error('方案损坏')
  if ('desktop' in raw) return clean(raw.desktop)
  const mobile = ('tracker' in raw ? raw.tracker : raw) as Record<string, unknown>
  if (!mobile || typeof mobile !== 'object') throw Error('方案损坏')
  const all: Page = {}
  for (const [name, [id, prop, factor]] of Object.entries(bindings)) {
    const value = mobile[name]
    if (factor === -1 && typeof value === 'boolean') all[id] = { ...all[id], [prop]: value ? 0 : 1 }
    if (factor > 0 && typeof value === 'number' && value >= 0) all[id] = { ...all[id], [prop]: value * factor }
  }
  const out: Layout = { global: all }
  if (typeof mobile.visualOffsets === 'string')
    for (const pair of mobile.visualOffsets.split(';')) {
      const m =
        /^(?:(anime|live_action|book):)?(poster_wall|all|series|detail|game|audio)\.([a-z_]+),(-?\d+),(-?\d+)$/.exec(
          pair
        )
      if (!m || !Object.hasOwn(fields, m[3])) continue
      const kind = m[1] ?? (['game', 'audio'].includes(m[2]) ? m[2] : null)
      const scope = kind ? 'curator/shelf/' + kind : 'global'
      const page = (out[scope] ??= {}),
        id = fields[m[3]]
      page[id] = { ...page[id], x: bounded(+m[4]), y: bounded(+m[5]) }
    }
  return Object.keys(all).length || Object.keys(out).length > 1 ? clean(out) : clean(raw)
}
export function exportLayout(layout: Layout) {
  const desktop = clean(layout)
  const tracker: Record<string, number | string | boolean> = {}
  for (const [name, [id, k, factor]] of Object.entries(bindings)) {
    const v = desktop.global?.[id]?.[k]
    if (typeof v === 'number') tracker[name] = factor === -1 ? !v : v / factor
  }
  const offsets: string[] = []
  for (const [scope, page] of Object.entries(desktop)) {
    const category = /^curator\/shelf\/(anime|book|live_action|game|audio)$/.exec(scope)?.[1]
    if (scope !== 'global' && !category) continue
    for (const [key, id] of Object.entries(fields)) {
      const s = page[id]
      if (!s || (s.x == null && s.y == null)) continue
      const group = category
        ? category === 'game' || category === 'audio'
          ? category
          : category + ':poster_wall'
        : key.startsWith('detail')
          ? 'detail'
          : key.startsWith('series')
            ? 'series'
            : 'all'
      offsets.push(group + '.' + key + ',' + bounded(Number(s.x ?? 0)) + ',' + bounded(Number(s.y ?? 0)))
    }
  }
  tracker.visualOffsets = offsets.join(';')
  return { version: 1, desktop, tracker }
}
