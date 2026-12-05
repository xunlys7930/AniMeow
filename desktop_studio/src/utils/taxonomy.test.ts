import { describe, expect, it } from 'vitest'
import {
  argbIntToHex,
  classifyStatusLane,
  computeAutoProgressStatus,
  hexToArgbInt,
  sortAvailableStatuses,
  sortAvailableTags,
  statusOptionsFor
} from './taxonomy'
import type { TagManageItem, WatchStatusItem } from '../types'

describe('taxonomy utils', () => {
  it('converts ARGB integers (signed & unsigned) to hex and back', () => {
    expect(argbIntToHex(4280391411)).toBe('#2196f3')
    expect(argbIntToHex(-14575885)).toBe('#2196f3')
    expect(argbIntToHex(null)).toBeNull()

    const packed = hexToArgbInt('#2196f3')
    expect(packed).toBe(4280391411)
    expect(hexToArgbInt('invalid')).toBeNull()
  })

  it('classifies standard statuses into lanes and custom statuses into custom', () => {
    expect(classifyStatusLane('在看')).toBe('active')
    expect(classifyStatusLane('看完')).toBe('done')
    expect(classifyStatusLane('想看')).toBe('planned')
    expect(classifyStatusLane('搁置')).toBe('hold')
    expect(classifyStatusLane('二刷')).toBe('custom')
    expect(classifyStatusLane('神作')).toBe('custom')
    expect(classifyStatusLane('收藏')).toBe('custom')
    expect(classifyStatusLane('待处理')).toBe('custom')
    expect(classifyStatusLane('二刷中')).toBe('custom')
    expect(classifyStatusLane('已收藏')).toBe('custom')
    expect(classifyStatusLane('待补档')).toBe('custom')
  })

  it('merges watchStatuses into anime/book options while protecting game/audio and 未看', () => {
    const customList: WatchStatusItem[] = [
      { id: 1, name: '在看', color: 4280391411, sortOrder: 0, usageCount: 10 },
      { id: 5, name: '二刷', color: 4288249583, sortOrder: 1, usageCount: 3 },
      { id: 2, name: '看完', color: 4283215696, sortOrder: 2, usageCount: 20 }
    ]

    const animeOpts = statusOptionsFor('anime', '在看', customList)
    expect(animeOpts).toEqual(['在看', '二刷', '看完', '想看', '搁置', '弃坑'])

    const legacyOpts = statusOptionsFor('anime', '未看', customList)
    expect(legacyOpts[0]).toBe('未看')

    const gameOpts = statusOptionsFor('game', '想玩', customList)
    expect(gameOpts).toEqual(['想玩', '在玩', '已玩', '搁置', '弃坑'])
  })

  it('protects custom statuses when progress reaches end', () => {
    expect(computeAutoProgressStatus('anime', '二刷', true)).toBe('二刷')
    expect(computeAutoProgressStatus('anime', '二刷', false)).toBe('二刷')
    expect(computeAutoProgressStatus('anime', '在看', true)).toBe('看完')
    expect(computeAutoProgressStatus('anime', '想看', false)).toBe('在看')
    expect(computeAutoProgressStatus('anime', '未看', true)).toBe('看完')
  })

  it('sorts available statuses and tags honoring custom sortOrder first', () => {
    const ws: WatchStatusItem[] = [
      { id: 10, name: '二刷', color: 4280391411, sortOrder: 0, usageCount: 1 },
      { id: 1, name: '在看', color: 4280391411, sortOrder: 1, usageCount: 20 }
    ]
    const sortedStatuses = sortAvailableStatuses(
      [
        ['在看', 20],
        ['二刷', 1],
        ['想看', 5]
      ],
      ws
    )
    expect(sortedStatuses.map((x) => x[0])).toEqual(['二刷', '在看', '想看'])

    const tagMeta = new Map<string, TagManageItem>([
      ['治愈', { id: 1, name: '治愈', blocked: false, usageCount: 2, color: null, sortOrder: 0 }],
      ['科幻', { id: 2, name: '科幻', blocked: false, usageCount: 5, color: null, sortOrder: 1 }]
    ])
    const sortedTags = sortAvailableTags(
      [
        ['日常', 99],
        ['科幻', 5],
        ['治愈', 2]
      ],
      tagMeta
    )
    expect(sortedTags.map((x) => x[0])).toEqual(['治愈', '科幻', '日常'])
  })
})
