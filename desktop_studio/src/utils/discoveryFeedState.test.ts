import { describe, expect, it } from 'vitest'
import {
  buildDiscoveryFeedCacheKey,
  buildDiscoveryLoadingCopy,
  resolveCalendarDisplay,
  resolveDiscoveryFeedDisplay
} from './discoveryFeedState'

interface MockItem {
  id: number
  title: string
}

interface MockMeta {
  sourceLabel: string
  updatedAt: string | null
  stale: boolean
}

const ANIME_KEY = 'anime|recommended|heat||||'
const BOOK_KEY = 'book|recommended|heat||||'
const GAME_KEY = 'game|recommended|heat||||'

describe('discoveryFeedState', () => {
  it('builds consistent cache keys across anime, book tags, game sort, and search', () => {
    expect(
      buildDiscoveryFeedCacheKey({
        kind: 'anime',
        feed: 'calendar',
        gameSort: 'heat',
        rankSort: 'rank',
        seasonSort: 'score',
        seasonYear: 2026,
        seasonMonth: 10,
        bookTag: '漫画',
        submittedQuery: ''
      })
    ).toBe('anime|recommended|heat||||')

    expect(
      buildDiscoveryFeedCacheKey({
        kind: 'anime',
        feed: 'ranking',
        gameSort: 'heat',
        rankSort: 'score',
        seasonSort: 'heat',
        seasonYear: 2026,
        seasonMonth: 10,
        bookTag: '',
        submittedQuery: ''
      })
    ).toBe('anime|ranking|score||||')

    expect(
      buildDiscoveryFeedCacheKey({
        kind: 'anime',
        feed: 'seasonal',
        gameSort: 'heat',
        rankSort: 'rank',
        seasonSort: 'date',
        seasonYear: 2026,
        seasonMonth: 7,
        bookTag: '',
        submittedQuery: ''
      })
    ).toBe('anime|seasonal|date|2026|7||')

    expect(
      buildDiscoveryFeedCacheKey({
        kind: 'book',
        feed: 'recommended',
        gameSort: 'heat',
        rankSort: 'rank',
        seasonSort: 'heat',
        seasonYear: 2026,
        seasonMonth: 7,
        bookTag: '轻小说',
        submittedQuery: ''
      })
    ).toBe('book|recommended|heat|||轻小说|')

    expect(
      buildDiscoveryFeedCacheKey({
        kind: 'game',
        feed: 'recommended',
        gameSort: 'date',
        rankSort: 'rank',
        seasonSort: 'heat',
        seasonYear: 2026,
        seasonMonth: 7,
        bookTag: '',
        submittedQuery: '命运石'
      })
    ).toBe('game|recommended|date||||命运石')
  })

  it('hides stale anime items and enters full skeleton immediately when switching to uncached book/game', () => {
    const animeItems: MockItem[] = [{ id: 1, title: '旧动画条目' }]
    const animeMeta: MockMeta = { sourceLabel: 'gateway', updatedAt: '2026-12-03T10:00:00Z', stale: false }

    // 点击切换到书籍后的首帧（useEffect 尚未触发，feedLoading 仍为 false）
    const firstFrameToBook = resolveDiscoveryFeedDisplay({
      activeKey: BOOK_KEY,
      loadedKey: ANIME_KEY,
      stateItems: animeItems,
      statePage: 1,
      stateHasMore: true,
      stateTotal: 100,
      stateMeta: animeMeta,
      cachedEntry: undefined,
      feedLoading: false,
      hasErrorForActiveKey: false
    })
    expect(firstFrameToBook.items).toEqual([])
    expect(firstFrameToBook.meta).toBeNull()
    expect(firstFrameToBook.isKeyMatched).toBe(false)
    expect(firstFrameToBook.showFullSkeleton).toBe(true)
    expect(firstFrameToBook.showInlineRefreshing).toBe(false)

    // 请求发出中（feedLoading 为 true）
    const loadingGame = resolveDiscoveryFeedDisplay({
      activeKey: GAME_KEY,
      loadedKey: ANIME_KEY,
      stateItems: animeItems,
      statePage: 1,
      stateHasMore: true,
      stateTotal: 100,
      stateMeta: animeMeta,
      cachedEntry: undefined,
      feedLoading: true,
      hasErrorForActiveKey: false
    })
    expect(loadingGame.items).toEqual([])
    expect(loadingGame.meta).toBeNull()
    expect(loadingGame.isKeyMatched).toBe(false)
    expect(loadingGame.showFullSkeleton).toBe(true)
    expect(loadingGame.showInlineRefreshing).toBe(false)
  })

  it('restores cached items synchronously without flashing skeleton when switching back to cached anime', () => {
    const animeItems: MockItem[] = [{ id: 10, title: '已缓存动画' }]
    const animeMeta: MockMeta = { sourceLabel: 'cache', updatedAt: '2026-12-03T11:00:00Z', stale: false }

    const backToAnime = resolveDiscoveryFeedDisplay({
      activeKey: ANIME_KEY,
      loadedKey: BOOK_KEY,
      stateItems: [{ id: 2, title: '当前书籍' }],
      statePage: 1,
      stateHasMore: false,
      stateTotal: 1,
      stateMeta: null,
      cachedEntry: {
        items: animeItems,
        page: 2,
        hasMore: true,
        total: 60,
        meta: animeMeta
      },
      feedLoading: false,
      hasErrorForActiveKey: false
    })

    expect(backToAnime.items).toEqual(animeItems)
    expect(backToAnime.page).toBe(2)
    expect(backToAnime.total).toBe(60)
    expect(backToAnime.meta).toEqual(animeMeta)
    expect(backToAnime.isKeyMatched).toBe(true)
    expect(backToAnime.showFullSkeleton).toBe(false)
    expect(backToAnime.showInlineRefreshing).toBe(false)
  })

  it('keeps existing items and enables inline refreshing when manually refreshing matched feed', () => {
    const currentBooks: MockItem[] = [{ id: 21, title: '在看轻小说' }]
    const refreshing = resolveDiscoveryFeedDisplay({
      activeKey: BOOK_KEY,
      loadedKey: BOOK_KEY,
      stateItems: currentBooks,
      statePage: 1,
      stateHasMore: true,
      stateTotal: 40,
      stateMeta: null,
      cachedEntry: undefined,
      feedLoading: true,
      hasErrorForActiveKey: false
    })

    expect(refreshing.items).toEqual(currentBooks)
    expect(refreshing.isKeyMatched).toBe(true)
    expect(refreshing.showFullSkeleton).toBe(false)
    expect(refreshing.showInlineRefreshing).toBe(true)
  })

  it('stops full skeleton on error for uncached feed and re-enters skeleton on retry', () => {
    const failed = resolveDiscoveryFeedDisplay<MockItem, MockMeta>({
      activeKey: GAME_KEY,
      loadedKey: ANIME_KEY,
      stateItems: [{ id: 1, title: '旧动画' }],
      statePage: 1,
      stateHasMore: false,
      stateTotal: 1,
      stateMeta: null,
      cachedEntry: undefined,
      feedLoading: false,
      hasErrorForActiveKey: true
    })
    expect(failed.showFullSkeleton).toBe(false)
    expect(failed.items).toEqual([])

    const retrying = resolveDiscoveryFeedDisplay<MockItem, MockMeta>({
      activeKey: GAME_KEY,
      loadedKey: ANIME_KEY,
      stateItems: [{ id: 1, title: '旧动画' }],
      statePage: 1,
      stateHasMore: false,
      stateTotal: 1,
      stateMeta: null,
      cachedEntry: undefined,
      feedLoading: true,
      hasErrorForActiveKey: true
    })
    expect(retrying.showFullSkeleton).toBe(true)
  })

  it('computes calendar skeleton on uncached initial frame and inline refreshing on reload', () => {
    expect(
      resolveCalendarDisplay({
        itemCount: 0,
        hasCachedCalendar: false,
        calendarLoading: false,
        hasError: false
      })
    ).toEqual({ showFullSkeleton: true, showInlineRefreshing: false })

    expect(
      resolveCalendarDisplay({
        itemCount: 12,
        hasCachedCalendar: true,
        calendarLoading: true,
        hasError: false
      })
    ).toEqual({ showFullSkeleton: false, showInlineRefreshing: true })

    expect(
      resolveCalendarDisplay({
        itemCount: 0,
        hasCachedCalendar: false,
        calendarLoading: false,
        hasError: true
      })
    ).toEqual({ showFullSkeleton: false, showInlineRefreshing: false })
  })

  it('builds user-friendly Chinese loading copy without emoji or internal jargon', () => {
    const copies = [
      buildDiscoveryLoadingCopy({
        isCalendarView: true,
        kind: 'anime',
        feed: 'calendar',
        bookTag: '',
        submittedQuery: ''
      }),
      buildDiscoveryLoadingCopy({
        isCalendarView: false,
        kind: 'anime',
        feed: 'recommended',
        bookTag: '',
        submittedQuery: ''
      }),
      buildDiscoveryLoadingCopy({
        isCalendarView: false,
        kind: 'anime',
        feed: 'ranking',
        bookTag: '',
        submittedQuery: ''
      }),
      buildDiscoveryLoadingCopy({
        isCalendarView: false,
        kind: 'anime',
        feed: 'seasonal',
        bookTag: '',
        submittedQuery: ''
      }),
      buildDiscoveryLoadingCopy({
        isCalendarView: false,
        kind: 'book',
        feed: 'recommended',
        bookTag: '',
        submittedQuery: ''
      }),
      buildDiscoveryLoadingCopy({
        isCalendarView: false,
        kind: 'book',
        feed: 'recommended',
        bookTag: '轻小说',
        submittedQuery: ''
      }),
      buildDiscoveryLoadingCopy({
        isCalendarView: false,
        kind: 'book',
        feed: 'ranking',
        bookTag: '',
        submittedQuery: ''
      }),
      buildDiscoveryLoadingCopy({
        isCalendarView: false,
        kind: 'game',
        feed: 'recommended',
        bookTag: '',
        submittedQuery: ''
      }),
      buildDiscoveryLoadingCopy({
        isCalendarView: false,
        kind: 'game',
        feed: 'recommended',
        bookTag: '',
        submittedQuery: 'Clannad'
      })
    ]

    for (const copy of copies) {
      const combined = `${copy.message} ${copy.subtext}`
      expect(combined).not.toMatch(/\b(anime|book|game)\b/i)
      expect(combined).not.toMatch(/服务器|服务端|数据源|中继|镜像/)
      expect(combined).not.toMatch(/[\u{1F300}-\u{1FAFF}]/u)
      expect(copy.message.length).toBeGreaterThan(4)
      expect(copy.subtext.length).toBeGreaterThan(4)
    }
  })
})
