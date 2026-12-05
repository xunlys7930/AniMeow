import type { WatchRecordRow } from '../types'

export interface WatchCalendarCell {
  date: string
  dayOfMonth: number
  inCurrentMonth: boolean
  isToday: boolean
  isFuture: boolean
  episodeCount: number
  animeCount: number
  level: number
}

export interface WatchMonthSummary {
  episodeCount: number
  activeDays: number
  animeCount: number
  latestDate: string | null
}

/** 将 Date 转为本地 `YYYY-MM-DD` 日期串。 */
export function toLocalIsoDate(date: Date): string {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

/** 按月份偏移（支持跨年）计算目标年月，`month` 范围为 1–12。 */
export function shiftYearMonth(
  year: number,
  month: number,
  deltaMonths: number
): { year: number; month: number } {
  const zeroBased = year * 12 + (month - 1) + deltaMonths
  const nextYear = Math.floor(zeroBased / 12)
  const nextMonth = ((zeroBased % 12) + 12) % 12 + 1
  return { year: nextYear, month: nextMonth }
}

/** 按规范日期 `YYYY-MM-DD` 对观看记录分组，忽略无有效日期的记录。 */
export function groupWatchRecordsByDate(
  records: WatchRecordRow[]
): Map<string, WatchRecordRow[]> {
  const grouped = new Map<string, WatchRecordRow[]>()
  for (const row of records) {
    const key = row.normalizedDate
    if (!key) continue
    const list = grouped.get(key)
    if (list) {
      list.push(row)
    } else {
      grouped.set(key, [row])
    }
  }
  return grouped
}

function heatLevelForEpisodes(episodeCount: number): number {
  if (episodeCount <= 0) return 0
  if (episodeCount === 1) return 1
  if (episodeCount <= 3) return 2
  if (episodeCount <= 6) return 3
  return 4
}

/** 生成周一至周日对齐的月视图网格（42 格 / 6 周，或按当月实际周数）。 */
export function buildWatchMonthGrid(
  year: number,
  month: number,
  records: WatchRecordRow[],
  todayIso: string
): WatchCalendarCell[] {
  const grouped = groupWatchRecordsByDate(records)
  const firstOfMonth = new Date(year, month - 1, 1)
  const daysInMonth = new Date(year, month, 0).getDate()
  // 周一为 0，周日为 6
  const startOffset = (firstOfMonth.getDay() + 6) % 7
  const totalSlots = Math.ceil((startOffset + daysInMonth) / 7) * 7
  const startDate = new Date(year, month - 1, 1 - startOffset)

  const cells: WatchCalendarCell[] = []
  for (let i = 0; i < totalSlots; i++) {
    const cur = new Date(startDate.getFullYear(), startDate.getMonth(), startDate.getDate() + i)
    const dateIso = toLocalIsoDate(cur)
    const dayRecords = grouped.get(dateIso) ?? []
    const animeSet = new Set<number>()
    for (const r of dayRecords) {
      animeSet.add(r.animeId)
    }
    const episodeCount = dayRecords.length
    cells.push({
      date: dateIso,
      dayOfMonth: cur.getDate(),
      inCurrentMonth: cur.getFullYear() === year && cur.getMonth() + 1 === month,
      isToday: dateIso === todayIso,
      isFuture: dateIso > todayIso,
      episodeCount,
      animeCount: animeSet.size,
      level: heatLevelForEpisodes(episodeCount)
    })
  }
  return cells
}

/** 汇总指定月份的观看集数、活跃天数、动画部数与最近记录日期。 */
export function getWatchMonthSummary(
  year: number,
  month: number,
  records: WatchRecordRow[]
): WatchMonthSummary {
  const prefix = `${year}-${String(month).padStart(2, '0')}-`
  let episodeCount = 0
  const days = new Set<string>()
  const animes = new Set<number>()
  let latestDate: string | null = null

  for (const r of records) {
    const d = r.normalizedDate
    if (!d || !d.startsWith(prefix)) continue
    episodeCount += 1
    days.add(d)
    animes.add(r.animeId)
    if (latestDate === null || d > latestDate) {
      latestDate = d
    }
  }

  return {
    episodeCount,
    activeDays: days.size,
    animeCount: animes.size,
    latestDate
  }
}

/** 校验 `YYYY-MM-DD` 日期格式且不可晚于今天，合法返回 `null`。 */
export function validateWatchDateInput(dateIso: string, todayIso: string): string | null {
  const trimmed = dateIso.trim()
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(trimmed)
  if (!match) {
    return '请输入有效观看日期（YYYY-MM-DD）'
  }
  const y = Number(match[1])
  const m = Number(match[2])
  const d = Number(match[3])
  const parsed = new Date(y, m - 1, d)
  if (
    parsed.getFullYear() !== y ||
    parsed.getMonth() + 1 !== m ||
    parsed.getDate() !== d
  ) {
    return '请输入有效观看日期（YYYY-MM-DD）'
  }
  if (trimmed > todayIso) {
    return '观看日期不能晚于今天'
  }
  return null
}

/** 校验补录起止集数范围（与后端规则保持一致），合法返回 `null`。 */
export function validateBackfillEpisodeRange(
  first: number,
  last: number,
  totalEpisodes: number
): string | null {
  if (!Number.isInteger(first) || !Number.isInteger(last) || first <= 0 || last < first) {
    return '请输入有效的起止集数（起始集需大于 0 且不大于结束集）'
  }
  if (last - first >= 500) {
    return '单次最多补录 500 集'
  }
  if (totalEpisodes > 0 && last > totalEpisodes) {
    return `结束集数不能超过总集数（${totalEpisodes} 集）`
  }
  return null
}

/** 推荐默认补录起止集：从下一未看集开始；若已看满则回落至最后一集。 */
export function suggestDefaultBackfillRange(
  watchedEpisodes: number,
  totalEpisodes: number
): { first: number; last: number } {
  const safeWatched = Math.max(0, Math.floor(watchedEpisodes))
  if (totalEpisodes > 0 && safeWatched >= totalEpisodes) {
    return { first: totalEpisodes, last: totalEpisodes }
  }
  const nextEp = safeWatched + 1
  return { first: nextEp, last: nextEp }
}
