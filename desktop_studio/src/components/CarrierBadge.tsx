import { formatItemCarrierLabel } from '../api'
import type { CuratorItem } from '../types'

export function ScreenIcon({ size }: { size: number }) {
  return (
    <svg aria-hidden="true" width={size} height={size} viewBox="0 0 24 24" fill="none"
      stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
      <rect x="2" y="5" width="20" height="14" rx="3" />
      <path d="M8 22h8M10 9l5 3-5 3z" />
    </svg>
  )
}

export function CarrierBadge({ item, glass }: { item: CuratorItem, glass?: boolean }) {
  const base = glass ? 'shelf-glass-pill' : 'badge'
  const label = formatItemCarrierLabel(item)
  if (item.kind !== 'live_action') return <span className={base}>{label}</span>
  return (
    <span className={glass ? base : 'badge badge-accent'}
      style={{ display: 'inline-flex', alignItems: 'center', gap: 4, whiteSpace: 'nowrap' }}>
      <ScreenIcon size={14} />
      {item.filmGroups?.includes('tokusatsu') ? '特摄' : label}
    </span>
  )
}
