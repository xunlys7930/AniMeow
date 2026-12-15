import { classifyBookSubkind } from '../api'
import type {
  CuratorItem,
  FilmGroup,
  MediaCarrier,
  TagManageItem,
  WatchStatusItem
} from '../types'
import {
  classifyStatusLane,
  sortAvailableStatuses,
  sortAvailableTags
} from './taxonomy'

export const filmLabels: Record<FilmGroup, string> = {
  series: '电视剧', movie: '电影', tokusatsu: '特摄'
}

export function isFilmGroup(filter: CarrierFilter): filter is FilmGroup {
  return Object.hasOwn(filmLabels, filter)
}

export type CarrierFilter = FilmGroup | 'all' | MediaCarrier | 'book:novel' | 'book:manga' | 'book:other'
export type SmartFilter = 'none' | 'active' | 'with_vault' | 'with_review' | 'delta'
export type RatingFilter = 'all' | 'rated' | 'unrated' | 'high'

export interface CuratorFilterCriteria {
  carrierFilter: CarrierFilter
  smartFilter: SmartFilter
  seriesFilter: string | null
  statusFilter: string
  tagFilter: string
  ratingFilter: RatingFilter
  searchQuery: string
}

export interface LibraryCountsSummary {
  total: number
  anime: number
  liveAction: number
  filmCounts: Record<FilmGroup, number>
  book: number
  bookNovel: number
  bookManga: number
  bookOther: number
  game: number
  audio: number
  active: number
  withVault: number
  withReview: number
  delta: number
  allSeries: [string, number][]
  availableStatuses: [string, number][]
  availableTags: [string, number][]
  tagMetaMap: Map<string, TagManageItem>
}

/** 判断藏品是否命中当前载体与影视、书籍细分筛选条件。 */
export function matchesCarrierFilter(
  item: Pick<CuratorItem, 'kind' | 'mediaFormat' | 'tags' | 'filmGroups'>,
  carrierFilter: CarrierFilter
): boolean {
  if (isFilmGroup(carrierFilter)) {
    return item.kind === 'live_action' && !!item.filmGroups?.includes(carrierFilter)
  }
  if (carrierFilter === 'book:novel') {
    return item.kind === 'book' && classifyBookSubkind(item) === 'novel'
  }
  if (carrierFilter === 'book:manga') {
    return item.kind === 'book' && classifyBookSubkind(item) === 'manga'
  }
  if (carrierFilter === 'book:other') {
    return item.kind === 'book' && classifyBookSubkind(item) === 'other'
  }
  if (carrierFilter !== 'all') {
    return item.kind === carrierFilter
  }
  return true
}

/** 聚合全库分类计数、系列分布，以及当前载体下可用的状态与标签选项。 */
export function computeLibraryCounts(
  items: CuratorItem[],
  carrierFilter: CarrierFilter,
  watchStatuses: WatchStatusItem[],
  tagMetaList: TagManageItem[]
): LibraryCountsSummary {
  let anime = 0
  let liveAction = 0
  const filmCounts = { series: 0, movie: 0, tokusatsu: 0 }
  let book = 0
  let bookNovel = 0
  let bookManga = 0
  let bookOther = 0
  let game = 0
  let audio = 0
  let active = 0
  let withVault = 0
  let withReview = 0
  let delta = 0
  const seriesMap = new Map<string, number>()

  for (const it of items) {
    if (it.kind === 'anime') anime++
    else if (it.kind === 'live_action') {
      liveAction++
      for (const group of it.filmGroups ?? []) filmCounts[group]++
    } else if (it.kind === 'book') {
      book++
      const sub = classifyBookSubkind(it)
      if (sub === 'novel') bookNovel++
      else if (sub === 'manga') bookManga++
      else bookOther++
    } else if (it.kind === 'game') game++
    else if (it.kind === 'audio') audio++

    if (classifyStatusLane(it.status) === 'active') active++
    if (it.localFileCount > 0) withVault++
    if (it.review.trim().length > 0) withReview++
    if (it.scoreDelta != null && Math.abs(it.scoreDelta) >= 1.0) delta++
    if (it.seriesName) {
      seriesMap.set(it.seriesName, (seriesMap.get(it.seriesName) ?? 0) + 1)
    }
  }

  const allSeries = [...seriesMap.entries()].sort((a, b) =>
    b[1] !== a[1] ? b[1] - a[1] : a[0].localeCompare(b[0], 'zh-CN')
  )
  const statusMap = new Map<string, number>()
  const tagMap = new Map<string, number>()
  for (const it of items) {
    if (!matchesCarrierFilter(it, carrierFilter)) continue
    const st = it.status.trim()
    if (st) statusMap.set(st, (statusMap.get(st) ?? 0) + 1)
    for (const tg of it.tags) {
      const clean = tg.trim()
      if (clean) tagMap.set(clean, (tagMap.get(clean) ?? 0) + 1)
    }
  }
  const tagMetaMap = new Map<string, TagManageItem>()
  for (const tm of tagMetaList) {
    tagMetaMap.set(tm.name, tm)
  }
  const availableStatuses = sortAvailableStatuses([...statusMap.entries()], watchStatuses)
  const availableTags = sortAvailableTags([...tagMap.entries()], tagMetaMap)
  return {
    total: items.length,
    anime,
    liveAction,
    filmCounts,
    book,
    bookNovel,
    bookManga,
    bookOther,
    game,
    audio,
    active,
    withVault,
    withReview,
    delta,
    allSeries,
    availableStatuses,
    availableTags,
    tagMetaMap
  }
}

/** 按载体、系列、状态、标签、评分、快捷条件及搜索关键词过滤藏品列表。 */
export function filterCuratorItems(
  items: CuratorItem[],
  criteria: CuratorFilterCriteria
): CuratorItem[] {
  const {
    carrierFilter,
    smartFilter,
    seriesFilter,
    statusFilter,
    tagFilter,
    ratingFilter,
    searchQuery
  } = criteria
  const q = searchQuery.trim().toLowerCase()
  return items.filter((it) => {
    if (!matchesCarrierFilter(it, carrierFilter)) return false
    if (seriesFilter && it.seriesName !== seriesFilter) return false
    if (statusFilter !== 'all' && it.status.trim() !== statusFilter) return false
    if (tagFilter !== 'all' && !it.tags.some((t) => t.trim() === tagFilter)) return false
    if (ratingFilter === 'rated' && it.personalScore == null) return false
    if (ratingFilter === 'unrated' && it.personalScore != null) return false
    if (ratingFilter === 'high' && (it.personalScore == null || it.personalScore < 8.0)) return false
    if (smartFilter === 'active') {
      if (classifyStatusLane(it.status) !== 'active') return false
    } else if (smartFilter === 'with_vault') {
      if (it.localFileCount === 0) return false
    } else if (smartFilter === 'with_review') {
      if (it.review.trim().length === 0) return false
    } else if (smartFilter === 'delta') {
      if (it.scoreDelta == null || Math.abs(it.scoreDelta) < 1.0) return false
    }

    if (q) {
      const hay = [
        it.title,
        it.originalTitle,
        it.studioOrCircle,
        it.seriesName ?? '',
        it.mediaFormat ?? '',
        it.memo ?? '',
        it.review,
        ...(it.filmGroups ?? []).map(group => filmLabels[group]),
        ...it.tags
      ]
        .join(' ')
        .toLowerCase()
      if (!hay.includes(q)) return false
    }
    return true
  })
}

/** 计算侧栏系列搜索匹配列表及当前展示切片（未在切片中的已选系列会被前置）。 */
export function selectSidebarSeries(
  allSeries: [string, number][],
  seriesSearch: string,
  seriesSidebarLimit: number,
  seriesFilter: string | null
): { matched: [string, number][]; visible: [string, number][] } {
  const q = seriesSearch.trim().toLowerCase()
  const matched = q
    ? allSeries.filter(([name]) => name.toLowerCase().includes(q))
    : allSeries
  const limit = q ? 30 : seriesSidebarLimit
  const slice = matched.slice(0, limit)
  if (seriesFilter && !slice.some(([n]) => n === seriesFilter)) {
    const found = allSeries.find(([n]) => n === seriesFilter)
    if (found) {
      return { matched, visible: [found, ...slice] }
    }
  }
  return { matched, visible: slice }
}

/** 判断是否存在除载体分类之外的附加筛选条件。 */
export function hasExtraCuratorFilters(
  criteria: Omit<CuratorFilterCriteria, 'carrierFilter'>
): boolean {
  return (
    criteria.statusFilter !== 'all' ||
    criteria.tagFilter !== 'all' ||
    criteria.ratingFilter !== 'all' ||
    criteria.smartFilter !== 'none' ||
    criteria.seriesFilter !== null ||
    criteria.searchQuery.trim().length > 0
  )
}

/** 构造同步给 AI 助手上下文的当前筛选描述文案。 */
export function buildAgentFilterLabel(
  criteria: Pick<
    CuratorFilterCriteria,
    'carrierFilter' | 'statusFilter' | 'seriesFilter' | 'tagFilter' | 'searchQuery'
  >
): string {
  const parts: string[] = []
  if (criteria.carrierFilter !== 'all') parts.push(`类型:${isFilmGroup(criteria.carrierFilter) ? filmLabels[criteria.carrierFilter] : criteria.carrierFilter}`)
  if (criteria.statusFilter !== 'all') parts.push(`状态:${criteria.statusFilter}`)
  if (criteria.seriesFilter) parts.push(`系列:${criteria.seriesFilter}`)
  if (criteria.tagFilter !== 'all') parts.push(`标签:${criteria.tagFilter}`)
  if (criteria.searchQuery.trim()) parts.push(`关键词:${criteria.searchQuery.trim()}`)
  return parts.length > 0 ? parts.join(' / ') : '当前全部藏品'
}
