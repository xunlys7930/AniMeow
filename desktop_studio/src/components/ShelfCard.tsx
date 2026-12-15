import { memo, type MouseEvent } from 'react'
import { CarrierBadge } from './CarrierBadge'
import { spinePaletteColor } from '../api'
import { CoverImage } from './CoverImage'
import { measureRect, type InspectorMorphOrigin } from '../utils/continuityMotion'
import { buildColorPillStyle } from '../utils/taxonomy'
import type { CuratorItem } from '../types'

interface ShelfCardProps {
  item: CuratorItem
  itemKey: string
  mediaBaseUrl: string
  isSelected: boolean
  statusColor?: number
  progressRatio: number | null
  progressText: string
  onSelectItem: (item: CuratorItem, origin?: InspectorMorphOrigin | null) => void
  onOpenReviewStudio: (item: CuratorItem) => void
  onWatchAnimeOnline?: (item: CuratorItem) => void
  onStepProgressWithUndo: (item: CuratorItem, deltaSign: 1 | -1) => Promise<void>
  onContextMenu: (e: MouseEvent, item: CuratorItem) => void
}

/**
 * 画册模式单张藏品卡片（memo 隔离，选中态或单条作品变更时不连带重渲其余卡片）。
 */
export const ShelfCard = memo(function ShelfCard({
  item,
  itemKey,
  mediaBaseUrl,
  isSelected,
  statusColor,
  progressRatio,
  progressText,
  onSelectItem,
  onOpenReviewStudio,
  onWatchAnimeOnline,
  onStepProgressWithUndo,
  onContextMenu
}: ShelfCardProps) {
  return (
    <article
      data-flip-key={itemKey}
      onClick={(e) => {
        const coverEl = e.currentTarget.querySelector('.shelf-cover') as HTMLElement | null
        const rect = measureRect(coverEl ?? e.currentTarget)
        if (!rect) {
          onSelectItem(item, null)
          return
        }
        const imgEl = coverEl?.querySelector('img') ?? null
        const coverSrc =
          imgEl && imgEl.complete && imgEl.naturalWidth > 0
            ? imgEl.currentSrc || imgEl.getAttribute('src')
            : null
        let borderRadius: string | null = null
        if (coverEl && typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') {
          borderRadius = window.getComputedStyle(coverEl).borderTopLeftRadius || null
        }
        onSelectItem(item, {
          rect,
          kind: 'cover',
          coverSrc,
          fallbackBg: spinePaletteColor(item),
          fallbackTitle: item.title.slice(0, 16),
          borderRadius
        })
      }}
      onDoubleClick={(e) => {
        if ((e.target as HTMLElement)?.closest('button, input, select, textarea, a, [role="button"]')) return
        onOpenReviewStudio(item)
      }}
      onContextMenu={(e) => onContextMenu(e, item)}
      className={`shelf-card ${isSelected ? 'is-selected' : ''}`}
    >
      <div
        className="shelf-cover"
        style={{
          background: spinePaletteColor(item)
        }}
      >
        <CoverImage
          coverUrl={item.coverUrl}
          mediaBaseUrl={mediaBaseUrl}
          alt={item.title}
          thumbWidth={360}
          fallback={
            <div
              className="shelf-cover-fallback"
              style={{ justifyContent:'center',textAlign:'center',overflowWrap:'anywhere',paddingBlock:44 }}
            >
              <span className="heading-font" style={{ fontSize: '1.0769rem', fontWeight: 700, lineHeight: 1.35 }}>
                {item.title.slice(0, 16)}
              </span>
            </div>
          }
        />

        <div className="shelf-cover-top" style={item.kind === 'live_action' ? { flexWrap: 'wrap' } : undefined}>
          <CarrierBadge item={item} glass />
          {item.personalScore != null && (
            <span className="shelf-glass-pill shelf-score-pill mono">
              {item.personalScore.toFixed(1)} 分
            </span>
          )}
        </div>

        <div className="shelf-cover-actions" onDoubleClick={(e) => e.stopPropagation()}>
          {(item.kind === 'anime' || item.kind === 'live_action') && onWatchAnimeOnline && (
            <button
              className="shelf-quick-btn shelf-watch-btn"
              onClick={(e) => {
                e.stopPropagation()
                onWatchAnimeOnline(item)
              }}
              onDoubleClick={(e) => e.stopPropagation()}
              title="打开在线追番播放器"
            >
              ▶ 看番
            </button>
          )}
          <button
            className="shelf-quick-btn"
            onClick={(e) => {
              e.stopPropagation()
              void onStepProgressWithUndo(item, 1)
            }}
            onDoubleClick={(e) => e.stopPropagation()}
            title="进度 +1"
          >
            +1
          </button>
          <button
            className="shelf-quick-btn"
            onClick={(e) => {
              e.stopPropagation()
              onOpenReviewStudio(item)
            }}
            onDoubleClick={(e) => e.stopPropagation()}
            title="打开三栏漫评室"
          >
            漫评
          </button>
        </div>

        {progressRatio != null && (
          <div className="shelf-progress-track">
            <div
              className="shelf-progress-fill"
              style={{ width: `${Math.round(progressRatio * 100)}%` }}
            />
          </div>
        )}
      </div>

      <div className="shelf-card-body">
        <div className="shelf-card-title heading-font" title={item.title}>
          {item.title}
        </div>
        <div className="shelf-card-meta">
          <span
            className="badge"
            style={{
              fontSize: '0.8077rem',
              ...(buildColorPillStyle(statusColor) ?? {})
            }}
          >
            {item.status}
          </span>
          <span className="mono" style={{ fontSize: '0.8462rem', color: 'var(--text-secondary)' }}>
            {progressText}
          </span>
        </div>
      </div>
    </article>
  )
})
