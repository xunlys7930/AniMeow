export type DiscoveryKind = 'anime' | 'book' | 'game'
export type DiscoveryFeedTab = 'calendar' | 'recommended' | 'ranking' | 'seasonal'

export interface DiscoveryFeedKeyParams {
  kind: DiscoveryKind
  feed: DiscoveryFeedTab
  gameSort: 'heat' | 'score' | 'date'
  rankSort: 'rank' | 'score'
  seasonSort: 'heat' | 'score' | 'date'
  seasonYear: number
  seasonMonth: number
  bookTag: string
  submittedQuery: string
}

export interface CachedDiscoverySnapshot<T, M> {
  items: T[]
  page: number
  hasMore: boolean
  total: number
  meta: M | null
}

export interface DiscoveryFeedDisplayInput<T, M> {
  activeKey: string
  loadedKey: string | null
  stateItems: T[]
  statePage: number
  stateHasMore: boolean
  stateTotal: number
  stateMeta: M | null
  cachedEntry: CachedDiscoverySnapshot<T, M> | null | undefined
  feedLoading: boolean
  hasErrorForActiveKey: boolean
}

export interface DiscoveryFeedDisplayState<T, M> {
  items: T[]
  page: number
  hasMore: boolean
  total: number
  meta: M | null
  isKeyMatched: boolean
  showFullSkeleton: boolean
  showInlineRefreshing: boolean
}

export interface CalendarDisplayInput {
  itemCount: number
  hasCachedCalendar: boolean
  calendarLoading: boolean
  hasError: boolean
}

export interface CalendarDisplayState {
  showFullSkeleton: boolean
  showInlineRefreshing: boolean
}

export interface DiscoveryLoadingCopyInput {
  isCalendarView: boolean
  kind: DiscoveryKind
  feed: DiscoveryFeedTab
  bookTag: string
  submittedQuery: string
}

export interface DiscoveryLoadingCopy {
  message: string
  subtext: string
}

/**
 * 生成发现列表缓存键，保证分类、频道、排序、季度与搜索词互相隔离。
 */
export function buildDiscoveryFeedCacheKey(params: DiscoveryFeedKeyParams): string {
  const {
    kind,
    feed,
    gameSort,
    rankSort,
    seasonSort,
    seasonYear,
    seasonMonth,
    bookTag,
    submittedQuery
  } = params
  const effectiveFeed = feed === 'calendar' ? 'recommended' : feed
  const sort =
    kind === 'game'
      ? gameSort
      : effectiveFeed === 'ranking'
        ? rankSort
        : effectiveFeed === 'seasonal'
          ? seasonSort
          : 'heat'
  const y = effectiveFeed === 'seasonal' ? seasonYear : ''
  const m = effectiveFeed === 'seasonal' ? seasonMonth : ''
  const bt = kind === 'book' ? bookTag : ''
  return `${kind}|${effectiveFeed}|${sort}|${y}|${m}|${bt}|${submittedQuery}`
}

/**
 * 推导当前发现页实际应渲染的数据与加载态：
 * 切到未缓存的新分类或筛选条件时立即屏蔽旧分类残留内容并进入整区骨架加载态。
 */
export function resolveDiscoveryFeedDisplay<T, M>(
  input: DiscoveryFeedDisplayInput<T, M>
): DiscoveryFeedDisplayState<T, M> {
  const {
    activeKey,
    loadedKey,
    stateItems,
    statePage,
    stateHasMore,
    stateTotal,
    stateMeta,
    cachedEntry,
    feedLoading,
    hasErrorForActiveKey
  } = input

  if (loadedKey === activeKey) {
    return {
      items: stateItems,
      page: statePage,
      hasMore: stateHasMore,
      total: stateTotal,
      meta: stateMeta,
      isKeyMatched: true,
      showFullSkeleton: feedLoading && stateItems.length === 0,
      showInlineRefreshing: feedLoading && stateItems.length > 0
    }
  }

  if (cachedEntry) {
    return {
      items: cachedEntry.items,
      page: cachedEntry.page,
      hasMore: cachedEntry.hasMore,
      total: cachedEntry.total,
      meta: cachedEntry.meta,
      isKeyMatched: true,
      showFullSkeleton: false,
      showInlineRefreshing: false
    }
  }

  return {
    items: [],
    page: 1,
    hasMore: false,
    total: 0,
    meta: null,
    isKeyMatched: false,
    showFullSkeleton: feedLoading || !hasErrorForActiveKey,
    showInlineRefreshing: false
  }
}

/**
 * 推导每日放送视图的整区骨架态与原地刷新态。
 */
export function resolveCalendarDisplay(input: CalendarDisplayInput): CalendarDisplayState {
  const { itemCount, hasCachedCalendar, calendarLoading, hasError } = input
  return {
    showFullSkeleton: itemCount === 0 && (calendarLoading || (!hasCachedCalendar && !hasError)),
    showInlineRefreshing: calendarLoading && itemCount > 0
  }
}

/**
 * 生成发现页等待横幅提示文案（全中文口语化，不暴露内部技术术语）。
 */
export function buildDiscoveryLoadingCopy(input: DiscoveryLoadingCopyInput): DiscoveryLoadingCopy {
  const { isCalendarView, kind, feed, bookTag, submittedQuery } = input
  if (isCalendarView) {
    return {
      message: '正在加载每日放送...',
      subtext: '正在获取本周新番排期，请稍候'
    }
  }

  const trimmedQuery = submittedQuery.trim()
  if (trimmedQuery) {
    const kindLabel = kind === 'book' ? '书籍' : kind === 'game' ? '游戏' : '动画'
    return {
      message: `正在搜索${kindLabel}「${trimmedQuery}」...`,
      subtext: '正在匹配相关作品与评分，请稍候'
    }
  }

  const firstSwitchSubtext = '首次切换到当前分类需要拉取列表，加载完成后再次切换将立即显示'

  if (kind === 'book') {
    const message =
      feed === 'ranking'
        ? '正在加载书籍排行榜...'
        : bookTag
          ? `正在加载${bookTag}推荐...`
          : '正在加载书籍推荐...'
    return { message, subtext: firstSwitchSubtext }
  }

  if (kind === 'game') {
    return {
      message: '正在加载游戏列表...',
      subtext: firstSwitchSubtext
    }
  }

  const animeMessage =
    feed === 'ranking'
      ? '正在加载动画排行榜...'
      : feed === 'seasonal'
        ? '正在加载季度新番...'
        : '正在加载动画推荐...'
  return { message: animeMessage, subtext: firstSwitchSubtext }
}
