import { formatArchiveCode } from '../api'
import { describe, expect, it } from 'vitest'
import type { CuratorItem, TagManageItem, WatchStatusItem } from '../types'
import {
  buildAgentFilterLabel,
  computeLibraryCounts,
  filterCuratorItems,
  hasExtraCuratorFilters,
  matchesCarrierFilter,
  selectSidebarSeries,
  type CuratorFilterCriteria
} from './curatorFilters'

function makeItem(
  id: number,
  overrides: Partial<CuratorItem> = {}
): CuratorItem {
  const kind = overrides.kind ?? 'anime'
  return {
    kind,
    id,
    syncKey: `${kind}:${id}`,
    title: `作品 ${id}`,
    originalTitle: `Original ${id}`,
    coverUrl: '',
    status: '在看',
    progressPrimary: 1,
    progressTotal: 12,
    bookVolumes: null,
    bookChapters: null,
    personalScore: null,
    rawRating: null,
    publicScore: null,
    scoreDelta: null,
    studioOrCircle: `Studio ${id}`,
    releaseDate: '2025-01-01',
    mediaFormat: null,
    lastModifiedAt: 1700000000,
    tags: [],
    seriesName: null,
    seriesRole: null,
    memo: null,
    review: '',
    localFileCount: 0,
    mobilePassThrough: {
      broadcastSchedule: null,
      mergedSourceCount: 0,
      readingChapterTitle: null,
      readingPermille: null,
      legadoChapterTitle: null,
      bookmarkCount: 0
    },
    ...overrides
  }
}

const DEFAULT_CRITERIA: CuratorFilterCriteria = {
  carrierFilter: 'all',
  smartFilter: 'none',
  seriesFilter: null,
  statusFilter: 'all',
  tagFilter: 'all',
  ratingFilter: 'all',
  searchQuery: ''
}

describe('curatorFilters', () => {
  it('matches carrier and book subkind filters', () => {
    const anime = makeItem(1, { kind: 'anime' })
    const novelByFormat = makeItem(2, { kind: 'book', mediaFormat: '轻小说' })
    const mangaByTag = makeItem(3, { kind: 'book', tags: ['四格漫画'] })
    const otherBook = makeItem(4, { kind: 'book', tags: ['画集'] })
    const game = makeItem(5, { kind: 'game' })
    const audio = makeItem(6, { kind: 'audio' })

    expect(matchesCarrierFilter(anime, 'all')).toBe(true)
    expect(matchesCarrierFilter(anime, 'anime')).toBe(true)
    expect(matchesCarrierFilter(anime, 'book')).toBe(false)

    expect(matchesCarrierFilter(novelByFormat, 'book')).toBe(true)
    expect(matchesCarrierFilter(novelByFormat, 'book:novel')).toBe(true)
    expect(matchesCarrierFilter(novelByFormat, 'book:manga')).toBe(false)

    expect(matchesCarrierFilter(mangaByTag, 'book:manga')).toBe(true)
    expect(matchesCarrierFilter(mangaByTag, 'book:other')).toBe(false)

    expect(matchesCarrierFilter(otherBook, 'book:other')).toBe(true)
    expect(matchesCarrierFilter(game, 'game')).toBe(true)
    expect(matchesCarrierFilter(audio, 'audio')).toBe(true)
  })

  it('computes library counts, sorted series, and carrier-scoped statuses/tags', () => {
    const items = [
      makeItem(1, {
        kind: 'anime',
        status: ' 在看 ',
        tags: ['科幻', ' 治愈 '],
        seriesName: '甲系列',
        localFileCount: 2,
        scoreDelta: 1.0
      }),
      makeItem(2, {
        kind: 'book',
        mediaFormat: '轻小说',
        status: '二刷',
        tags: ['日常'],
        seriesName: '乙系列',
        review: '长评内容',
        scoreDelta: -1.5
      }),
      makeItem(3, {
        kind: 'book',
        tags: ['漫画'],
        status: '看完',
        tags_unused: undefined,
        seriesName: '乙系列',
        scoreDelta: 0.9
      } as Partial<CuratorItem>),
      makeItem(4, {
        kind: 'book',
        status: '想看',
        tags: ['设定集']
      }),
      makeItem(5, {
        kind: 'game',
        status: '在玩',
        tags: ['视觉小说'],
        seriesName: '丙系列'
      }),
      makeItem(6, {
        kind: 'audio',
        status: '搁置',
        tags: ['ASMR']
      })
    ]

    const watchStatuses: WatchStatusItem[] = [
      { id: 1, name: '二刷', color: 1, sortOrder: 0, usageCount: 1 },
      { id: 2, name: '在看', color: 2, sortOrder: 1, usageCount: 1 }
    ]
    const tagMetaList: TagManageItem[] = [
      { id: 1, name: '日常', blocked: false, usageCount: 1, color: 1, sortOrder: 0 },
      { id: 2, name: '治愈', blocked: false, usageCount: 1, color: 2, sortOrder: 1 }
    ]

    const allCounts = computeLibraryCounts(items, 'all', watchStatuses, tagMetaList)
    expect(allCounts.total).toBe(6)
    expect(allCounts.anime).toBe(1)
    expect(allCounts.book).toBe(3)
    expect(allCounts.bookNovel).toBe(1)
    expect(allCounts.bookManga).toBe(1)
    expect(allCounts.bookOther).toBe(1)
    expect(allCounts.game).toBe(1)
    expect(allCounts.audio).toBe(1)
    expect(allCounts.active).toBe(2)
    expect(allCounts.withVault).toBe(1)
    expect(allCounts.withReview).toBe(1)
    expect(allCounts.delta).toBe(2)
    expect(allCounts.allSeries).toEqual([
      ['乙系列', 2],
      ['丙系列', 1],
      ['甲系列', 1]
    ])
    expect(allCounts.availableStatuses.map((s) => s[0]).slice(0, 2)).toEqual(['二刷', '在看'])
    expect(allCounts.availableTags.map((t) => t[0]).slice(0, 2)).toEqual(['日常', '治愈'])
    expect(allCounts.tagMetaMap.get('日常')?.sortOrder).toBe(0)

    const novelCounts = computeLibraryCounts(items, 'book:novel', watchStatuses, tagMetaList)
    expect(novelCounts.total).toBe(6)
    expect(novelCounts.availableStatuses).toEqual([['二刷', 1]])
    expect(novelCounts.availableTags).toEqual([['日常', 1]])
  })

  it('filters curator items across rating, smart filters, trimmed status/tag, and search fields', () => {
    const items = [
      makeItem(1, {
        title: '星之梦',
        originalTitle: 'Planetarian',
        studioOrCircle: 'Key',
        status: ' 在看 ',
        tags: [' 催泪 ', '科幻'],
        personalScore: 8.0,
        scoreDelta: -1.2,
        localFileCount: 1,
        review: '  值得重温  ',
        seriesName: 'Key 催泪系',
        memo: 'OVA 补档'
      }),
      makeItem(2, {
        kind: 'book',
        mediaFormat: '轻小说',
        title: '日常物语',
        status: '看完',
        tags: ['校园'],
        personalScore: 7.9,
        scoreDelta: 0.5,
        review: '   '
      }),
      makeItem(3, {
        kind: 'game',
        title: '未评分游戏',
        status: '在玩',
        personalScore: null
      })
    ]

    expect(
      filterCuratorItems(items, { ...DEFAULT_CRITERIA, ratingFilter: 'high' }).map((i) => i.id)
    ).toEqual([1])
    expect(
      filterCuratorItems(items, { ...DEFAULT_CRITERIA, ratingFilter: 'rated' }).map((i) => i.id)
    ).toEqual([1, 2])
    expect(
      filterCuratorItems(items, { ...DEFAULT_CRITERIA, ratingFilter: 'unrated' }).map((i) => i.id)
    ).toEqual([3])

    expect(
      filterCuratorItems(items, { ...DEFAULT_CRITERIA, smartFilter: 'active' }).map((i) => i.id)
    ).toEqual([1, 3])
    expect(
      filterCuratorItems(items, { ...DEFAULT_CRITERIA, smartFilter: 'with_vault' }).map((i) => i.id)
    ).toEqual([1])
    expect(
      filterCuratorItems(items, { ...DEFAULT_CRITERIA, smartFilter: 'with_review' }).map((i) => i.id)
    ).toEqual([1])
    expect(
      filterCuratorItems(items, { ...DEFAULT_CRITERIA, smartFilter: 'delta' }).map((i) => i.id)
    ).toEqual([1])

    expect(
      filterCuratorItems(items, {
        ...DEFAULT_CRITERIA,
        statusFilter: '在看',
        tagFilter: '催泪',
        seriesFilter: 'Key 催泪系',
        searchQuery: '  planetarian '
      }).map((i) => i.id)
    ).toEqual([1])

    expect(
      filterCuratorItems(items, {
        ...DEFAULT_CRITERIA,
        searchQuery: '轻小说'
      }).map((i) => i.id)
    ).toEqual([2])
  })

  it('slices sidebar series, caps search at 30, and pins active series outside slice', () => {
    const allSeries: [string, number][] = Array.from({ length: 35 }, (_, idx) => [
      `系列-${String(idx + 1).padStart(2, '0')}`,
      40 - idx
    ])

    const defaultRes = selectSidebarSeries(allSeries, '', 8, '系列-20')
    expect(defaultRes.matched).toHaveLength(35)
    expect(defaultRes.visible[0]).toEqual(['系列-20', 21])
    expect(defaultRes.visible).toHaveLength(9)

    const inSliceRes = selectSidebarSeries(allSeries, '', 8, '系列-03')
    expect(inSliceRes.visible).toHaveLength(8)
    expect(inSliceRes.visible.filter(([n]) => n === '系列-03')).toHaveLength(1)

    const searchRes = selectSidebarSeries(allSeries, '系列-', 8, null)
    expect(searchRes.matched).toHaveLength(35)
    expect(searchRes.visible).toHaveLength(30)
  })

  it('detects extra filters and builds agent context filter labels', () => {
    expect(
      hasExtraCuratorFilters({
        smartFilter: 'none',
        seriesFilter: null,
        statusFilter: 'all',
        tagFilter: 'all',
        ratingFilter: 'all',
        searchQuery: '   '
      })
    ).toBe(false)

    expect(
      hasExtraCuratorFilters({
        smartFilter: 'none',
        seriesFilter: null,
        statusFilter: 'all',
        tagFilter: 'all',
        ratingFilter: 'high',
        searchQuery: ''
      })
    ).toBe(true)

    expect(
      buildAgentFilterLabel({
        carrierFilter: 'all',
        statusFilter: 'all',
        seriesFilter: null,
        tagFilter: 'all',
        searchQuery: '  '
      })
    ).toBe('当前全部藏品')

    expect(
      buildAgentFilterLabel({
        carrierFilter: 'book:novel',
        statusFilter: '在看',
        seriesFilter: '物语',
        tagFilter: '奇幻',
        searchQuery: ' 化 '
      })
    ).toBe('类型:book:novel / 状态:在看 / 系列:物语 / 标签:奇幻 / 关键词:化')
  })
})

it('keeps live-action archive codes distinct from games with the same id', () => {
  expect(formatArchiveCode(makeItem(7, { kind: 'live_action' }))).toBe('LIV-007')
  expect(formatArchiveCode(makeItem(7, { kind: 'game' }))).toBe('GAM-007')
})

it('影视分组可重叠，按作品计总数，筛选与搜索共用识别结果', () => {
  const movie = makeItem(1, { kind: 'live_action', filmGroups: ['movie', 'tokusatsu'], tags: ['收藏'] })
  const series = makeItem(2, { kind: 'live_action', filmGroups: ['series'], status: '看完' })
  const unknown = makeItem(3, { kind: 'live_action' })
  const items = [movie, series, unknown, makeItem(4, { tags: ['特摄'] })]
  const counts = computeLibraryCounts(items, 'tokusatsu', [], [])
  expect(counts.liveAction).toBe(3)
  expect(counts.filmCounts).toEqual({ movie: 1, series: 1, tokusatsu: 1 })
  expect(counts.availableStatuses).toEqual([['在看', 1]])
  expect(counts.availableTags).toEqual([['收藏', 1]])
  expect(matchesCarrierFilter(movie, 'movie')).toBe(true)
  expect(matchesCarrierFilter(series, 'series')).toBe(true)
  expect(matchesCarrierFilter(unknown, 'live_action')).toBe(true)
  expect(filterCuratorItems(items, { ...DEFAULT_CRITERIA, carrierFilter: 'tokusatsu' })).toEqual([movie])
  expect(filterCuratorItems(items, { ...DEFAULT_CRITERIA, carrierFilter: 'live_action', searchQuery: '特摄' })).toEqual([movie])
  expect(filterCuratorItems(items, { ...DEFAULT_CRITERIA, carrierFilter: 'tokusatsu', statusFilter: '看完' })).toEqual([])
})
