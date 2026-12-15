// Only static selectors and validated style values may reach the live page.
export const nodes: Record<string, [string, string]> = {
  navigation: ['侧栏导航', '.studio-sidebar-inner'],
  brand: ['　品牌区', '.brand-lockup'],
  tabs: ['顶部页签', '.workspace-tab'],
  toolbar: ['收藏工具栏', '.sheet-toolbar'],
  filters: ['　筛选栏', '.sheet-filter-bar'],
  search: ['　搜索框', '.sheet-toolbar-search'],
  summary: ['今日任务', '.desk-summary'],
  desk: ['首页模块', '.desk-groups'],
  deskHeader: ['　首页标题', '.desk-heading'],
  continueWatching: ['　继续观看', '.desk-watch'],
  continueReading: ['　阅读书架', '.desk-read'],
  recent: ['　最近更新', '.desk-recent'],
  done: ['　最近完成', '.desk-done'],
  later: ['　想看清单', '.desk-later'],
  idle: ['　长期未更新', '.desk-idle'],
  grid: ['画册网格', '.shelf-grid'],
  card: ['　作品卡片', '.shelf-card'],
  cover: ['　　封面', '.shelf-cover'],
  rating: ['　　　评分', '.shelf-score-pill'],
  actions: ['　　　快捷操作', '.shelf-cover-actions'],
  progress: ['　　　进度条', '.shelf-progress-track'],
  title: ['　　作品标题', '.shelf-card-title'],
  meta: ['　　信息栏', '.shelf-card-meta'],
  status: ['　　　状态', '.shelf-card-meta .badge'],
  count: ['　　　集数', '.shelf-card-meta .mono'],
  board: ['状态看板', '.kanban-board'],
  lane: ['　分栏', '.kanban-lane'],
  laneTitle: ['　栏标题', '.kanban-lane-header'],
  boardCard: ['　作品卡片', '.kanban-card'],
  table: ['律表', '.workspace-pane .curator-table'],
  row: ['　行高', '.sheet-layout-table .curator-vrow'],
  series: ['系列卡片', '.layout-series'],
  seriesTitle: ['　系列标题', '.layout-series-title'],
  quick: ['快速添加', '.command-palette-pane'],
  onlineResult: ['　搜索结果', '.command-palette-online-card'],
  detail: ['作品详情', '.inspector-scroll'],
  hero: ['　头图', '.inspector-hero'],
  info: ['　作品信息', '.inspector-hero-meta'],
  calendar: ['放送日历', '.broadcast-stage'],
  result: ['　发现卡片', '.discovery-grid-wrap .card-box'],
  diary: ['观看日历', '.layout-diary'],
  reader: ['阅读正文', '.book-reader article'],
  readerNav: ['阅读导航', '.book-reader nav'],
  rounds: ['重看记录', '.round-card'],
  cinema: ['放映厅标题栏', '.screening-header'],
  episodes: ['在线选集', '.online-player-panel']
}
;[
  '选择',
  '标题',
  '状态',
  '进度',
  '类型',
  '个人评分',
  '公开评分',
  '评分差',
  '文件',
  '制作',
  '日期',
  '编号'
].forEach((name, i) => {
  nodes['col' + i] = ['　' + name + '列', '.sheet-layout-table [data-studio-column=col' + i + ']']
})
export type Style = Record<string, string | number>
export type Page = Record<string, Style>
export type Layout = Record<string, Page>
export const ranges: Record<string, [string, number, number, string]> = {
  x: ['水平', -600, 600, 'px'],
  y: ['垂直', -600, 600, 'px'],
  width: ['宽度', 12, 1600, 'px'],
  height: ['高度', 4, 1200, 'px'],
  'font-size': ['字号', 9, 72, 'px'],
  'font-weight': ['字重', 100, 900, ''],
  'line-height': ['行高', 90, 260, '%'],
  'letter-spacing': ['字间距', -2, 15, 'px'],
  padding: ['内边距', 0, 96, 'px'],
  margin: ['外边距', 0, 96, 'px'],
  gap: ['间距', 0, 90, 'px'],
  'border-radius': ['圆角', 0, 96, 'px'],
  'border-width': ['边框', 0, 12, 'px'],
  opacity: ['不透明度', 10, 100, '%'],
  shadow: ['阴影', 0, 40, 'px'],
  order: ['排列顺序', -50, 50, ''],
  'z-index': ['层级', 0, 20, ''],
  lines: ['行数', 1, 8, ''],
  hidden: ['隐藏', 0, 1, '']
}
export const colors = ['color', 'background-color', 'border-color']
export const align = ['left', 'center', 'right']
export function clean(value: unknown): Layout {
  const out: Layout = {}
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('布局格式不正确')
  for (const [scope, page] of Object.entries(value)) {
    if (
      !/^(global|[a-z_]{1,24}(\/[a-z_:]{1,24}){0,2})$/.test(scope) ||
      scope.includes('__') ||
      Object.hasOwn(Object.prototype, scope) ||
      !page
    )
      continue
    const result: Page = {}
    for (const [id, style] of Object.entries(page)) {
      if (!Object.hasOwn(nodes, id) || !style) continue
      const fields: Style = {}
      for (const [k, v] of Object.entries(style)) {
        if (
          k === 'symbol' &&
          id === 'rating' &&
          typeof v === 'string' &&
          ['star', 'diamond', 'circle', 'none'].includes(v)
        )
          fields[k] = v
        else if (Object.hasOwn(ranges, k) && typeof v === 'number' && Number.isFinite(v)) {
          const [, min, max] = ranges[k]
          fields[k] = Math.round(Math.max(min, Math.min(max, v)))
        } else if (
          typeof v === 'string' &&
          ((colors.includes(k) && /^#[a-f0-9]{6}$/i.test(v)) || (k === 'text-align' && align.includes(v)))
        )
          fields[k] = v
      }
      if (Object.keys(fields).length) result[id] = fields
    }
    if (Object.keys(result).length) out[scope] = result
  }
  return out
}
export function resolve(layout: Layout, scopes: string[]) {
  const page: Page = {}
  for (const scope of scopes)
    for (const [key, style] of Object.entries(layout[scope] ?? {})) page[key] = { ...page[key], ...style }
  return page
}
export function renderRules(page: Page) {
  return Object.entries(page)
    .map(([id, style]) => {
      const rules: string[] = []
      const selector = ':is(.studio-shell,.studio-popup-root) ' + nodes[id][1]
      const add = (key: string, v: string) => rules.push(key + ':' + v + '!important;')
      for (const [k, v] of Object.entries(style)) {
        if (k === 'x' || k === 'y' || k === 'symbol' || (id === 'row' && k === 'height')) continue
        if (k === 'hidden') {
          if (v) add('display', 'none')
        } else if (k === 'shadow') add('box-shadow', '0 3px ' + v + 'px #0003')
        else if (k === 'lines') {
          add('display', '-webkit-box')
          add('-webkit-box-orient', 'vertical')
          add('-webkit-line-clamp', String(v))
          add('overflow', 'hidden')
          add('white-space', 'normal')
        } else {
          if (k === 'border-width') add('border-style', 'solid')
          if (k === 'width') add('min-width', '0')
          add(k, String(v) + (ranges[k]?.[3] ?? ''))
        }
      }
      if (style.x || style.y) add('translate', (style.x ?? 0) + 'px ' + (style.y ?? 0) + 'px')
      if (style.hidden) add('display', 'none')
      const symbol = ({ star: '★', diamond: '◆', circle: '●' } as Record<string, string>)[String(style.symbol)]
      return (
        selector + '{' + rules.join('') + '}' + (symbol ? selector + '::before{content:"' + symbol + ' ";}' : '')
      )
    })
    .join('\n')
}
export const presets: Record<string, Layout> = {
  经典工坊: {},
  极简画册: { global: { meta: { hidden: 1 }, title: { 'text-align': 'center' }, cover: { 'border-radius': 12 } } },
  高密度收藏库: {
    global: { grid: { gap: 6 }, title: { 'font-size': 12 }, card: { padding: 2 }, meta: { 'font-size': 11 } }
  },
  每日追番: { global: { progress: { height: 8 }, count: { 'font-weight': 800 }, status: { 'font-size': 14 } } },
  个人展柜: {
    global: {
      card: { shadow: 18, 'border-radius': 14 },
      rating: { 'font-size': 17 },
      title: { 'font-weight': 700 }
    }
  },
  阅读书架: { global: { title: { lines: 2, 'font-size': 15 }, meta: { gap: 8 }, cover: { 'border-radius': 4 } } }
}
