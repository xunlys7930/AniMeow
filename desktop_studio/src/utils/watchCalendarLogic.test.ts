import { describe, expect, it } from 'vitest'
import type { WatchRecordRow } from '../types'
import {
  buildWatchMonthGrid,
  getWatchMonthSummary,
  groupWatchRecordsByDate,
  shiftYearMonth,
  suggestDefaultBackfillRange,
  toLocalIsoDate,
  validateBackfillEpisodeRange,
  validateWatchDateInput
} from './watchCalendarLogic'

function makeRecord(
  id: number,
  animeId: number,
  episode: number,
  normalizedDate: string | null
): WatchRecordRow {
  return {
    id,
    animeId,
    animeTitle: `番剧 ${animeId}`,
    animeCoverUrl: '',
    animeStatus: '在看',
    animeTotalEpisodes: 12,
    episode,
    status: 'watched',
    recordDate: normalizedDate,
    normalizedDate,
    recordSyncId: `sync-${id}`,
    originalRecordDate: null,
    recordDateEditedAt: null
  }
}

describe('watchCalendarLogic', () => {
  it('formats local ISO dates and shifts year-month across year boundaries', () => {
    expect(toLocalIsoDate(new Date(2026, 11, 1))).toBe('2026-12-01')
    expect(shiftYearMonth(2026, 1, -1)).toEqual({ year: 2025, month: 12 })
    expect(shiftYearMonth(2026, 12, 1)).toEqual({ year: 2027, month: 1 })
    expect(shiftYearMonth(2026, 5, -14)).toEqual({ year: 2025, month: 3 })
  })

  it('builds leap-year and standard month grids aligned Monday through Sunday', () => {
    // 2024 年 2 月 1 日为周四，闰年共 29 天：前置 3 天（1/29..1/31）+ 29 + 后置 3 天 = 35 格
    const records = [
      makeRecord(1, 10, 1, '2024-02-29'),
      makeRecord(2, 10, 2, '2024-02-29'),
      makeRecord(3, 11, 1, '2024-02-29'),
      makeRecord(4, 11, 2, '2024-02-29'),
      makeRecord(5, 10, 3, '2024-02-15'),
      makeRecord(6, 10, 4, null)
    ]

    const grouped = groupWatchRecordsByDate(records)
    expect(grouped.size).toBe(2)

    const grid = buildWatchMonthGrid(2024, 2, records, '2024-02-20')
    expect(grid).toHaveLength(35)
    expect(grid[0]).toMatchObject({ date: '2024-01-29', inCurrentMonth: false })
    const leapCell = grid.find((c) => c.date === '2024-02-29')
    expect(leapCell).toMatchObject({
      inCurrentMonth: true,
      isToday: false,
      isFuture: true,
      episodeCount: 4,
      animeCount: 2,
      level: 3
    })
    const todayCell = grid.find((c) => c.date === '2024-02-20')
    expect(todayCell).toMatchObject({ isToday: true, isFuture: false, level: 0 })
  })

  it('summarizes monthly episodes, active days, anime count, and latest date', () => {
    const records = [
      makeRecord(1, 1, 1, '2026-11-05'),
      makeRecord(2, 1, 2, '2026-11-28'),
      makeRecord(3, 2, 4, '2026-11-28'),
      makeRecord(4, 3, 1, '2026-10-31')
    ]
    expect(getWatchMonthSummary(2026, 11, records)).toEqual({
      episodeCount: 3,
      activeDays: 2,
      animeCount: 2,
      latestDate: '2026-11-28'
    })
    expect(getWatchMonthSummary(2026, 12, records)).toEqual({
      episodeCount: 0,
      activeDays: 0,
      animeCount: 0,
      latestDate: null
    })
  })

  it('validates watch dates and rejects invalid calendar dates or future dates', () => {
    expect(validateWatchDateInput('2026-12-01', '2026-12-01')).toBeNull()
    expect(validateWatchDateInput('2026-11-30', '2026-12-01')).toBeNull()
    expect(validateWatchDateInput('2026-12-02', '2026-12-01')).toContain('不能晚于今天')
    expect(validateWatchDateInput('2026-02-30', '2026-12-01')).toContain('有效观看日期')
    expect(validateWatchDateInput('2026/12/01', '2026-12-01')).toContain('有效观看日期')
  })

  it('validates backfill episode ranges and suggests default next episode', () => {
    expect(validateBackfillEpisodeRange(1, 12, 12)).toBeNull()
    expect(validateBackfillEpisodeRange(1, 500, 0)).toBeNull()
    expect(validateBackfillEpisodeRange(0, 3, 12)).not.toBeNull()
    expect(validateBackfillEpisodeRange(5, 3, 12)).not.toBeNull()
    expect(validateBackfillEpisodeRange(1, 501, 0)).toContain('500')
    expect(validateBackfillEpisodeRange(1, 13, 12)).toContain('12')

    expect(suggestDefaultBackfillRange(0, 12)).toEqual({ first: 1, last: 1 })
    expect(suggestDefaultBackfillRange(5, 12)).toEqual({ first: 6, last: 6 })
    expect(suggestDefaultBackfillRange(12, 12)).toEqual({ first: 12, last: 12 })
    expect(suggestDefaultBackfillRange(5, 0)).toEqual({ first: 6, last: 6 })
  })
})
