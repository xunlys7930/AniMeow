import { useId, useRef, useState } from 'react'
import { useSlidingIndicator } from '../hooks/useSlidingIndicator'
import { useViewportFlip } from '../hooks/useViewportFlip'
import { MOTION_DURATION } from '../utils/continuityMotion'
import { filmLabels, isFilmGroup, type CarrierFilter, type LibraryCountsSummary } from '../utils/curatorFilters'

type Category = readonly [CarrierFilter, string, number]
type Branch = 'book' | 'live_action'

function categoryParent(value: CarrierFilter): Branch | null {
  if (value === 'book' || value.startsWith('book:')) return 'book'
  if (value === 'live_action' || isFilmGroup(value)) return 'live_action'
  return null
}

interface Props {
  expanded: Branch | null
  value: CarrierFilter
  active: boolean
  counts: LibraryCountsSummary
  onSelect: (key: CarrierFilter) => void
}

// 在滚动容器所属组件中记录首帧，首次展开时就能从原位置移动。
export function useCategoryNavigation(value: CarrierFilter, active: boolean, select: Props['onSelect']) {
  const scrollRef = useRef<HTMLDivElement>(null)
  const [collapsed, setCollapsed] = useState<Branch | null>(null)
  const branch = categoryParent(value)
  const expanded = value === collapsed ? null : branch

  useViewportFlip(scrollRef, '[data-flip-key]', [expanded], {
    duration: MOTION_DURATION.base, avoidDiagonalCrossRow: false
  })

  const onSelect = (key: CarrierFilter) => {
    if (active && value === key && (key === 'book' || key === 'live_action')) {
      setCollapsed(expanded === key ? key : null)
      return
    }
    setCollapsed(null)
    select(key)
  }
  return { scrollRef, navigation: { expanded, value, active, onSelect } }
}

export function SidebarCategories({ expanded, value, active, counts, onSelect }: Props) {
  const id = useId()
  const group = useRef<HTMLDivElement>(null)
  // 选中背景按静止的外层定位，避免读到按钮动画中途的偏移。
  const indicator = useSlidingIndicator(group, '.category-slot.is-current',
    [active, value, expanded, counts.total], { axis: 'y', stretchOnMove: true, duration: MOTION_DURATION.base })

  function row([key, label, count]: Category, children?: readonly Category[]) {
    const current = active && value === key
    const open = expanded === key
    const parent = categoryParent(key)
    return (
      <div key={key} className="category-node">
        <div className={`category-slot${current ? ' is-current' : ''}`}>
          <button
            type="button"
            className={`tree-item category-button${current ? ' active' : ''}`}
            data-flip-key={parent && parent !== key ? undefined : key}
            aria-current={current ? 'true' : undefined}
            aria-expanded={children ? open : undefined}
            aria-controls={children ? id + key : undefined}
            onClick={() => onSelect(key)}
          >
            <span className="category-label">
              {label}
              {children && (
                <svg className="category-chevron" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
                  <path d="M6 3.5 10.5 8 6 12.5" fill="none" stroke="currentColor" strokeWidth="1.7"
                    strokeLinecap="round" strokeLinejoin="round" />
                </svg>
              )}
            </span>
            <span className="tree-count">{count}</span>
          </button>
        </div>
        {children && (
          <div id={id + key} role="group" aria-label={label} className="category-children"
            data-open={open} inert={!open} aria-hidden={!open}>
            {children.map(entry => row(entry))}
          </div>
        )}
      </div>
    )
  }

  return (
    <div>
      <div className="tree-group-title"><span>藏品分类</span></div>
      <div ref={group} className={`tree-pill-group category-tree${indicator.box ? ' has-sliding-pill' : ''}`}>
        {indicator.box && (
          <span ref={indicator.indicatorRef} className="sliding-pill tree-sliding-pill" aria-hidden="true"
            style={{
              width: indicator.box.width, height: indicator.box.height,
              transform: `translate3d(${indicator.box.left}px, ${indicator.box.top}px, 0)`
            }} />
        )}
        {row(['all', '全部藏品', counts.total])}
        {row(['anime', '动画番剧', counts.anime])}
        {row(['live_action', '真人影视', counts.liveAction], [
          ['series', filmLabels.series, counts.filmCounts.series],
          ['movie', filmLabels.movie, counts.filmCounts.movie],
          ['tokusatsu', filmLabels.tokusatsu, counts.filmCounts.tokusatsu]
        ])}
        {row(['book', '轻小说与漫画', counts.book], [
          ['book:novel', '小说 / 轻小说', counts.bookNovel],
          ['book:manga', '漫画', counts.bookManga],
          ['book:other', '其他', counts.bookOther]
        ])}
        {row(['game', 'Galgame 与游戏', counts.game])}
        {row(['audio', '音声与 ASMR', counts.audio])}
      </div>
    </div>
  )
}
