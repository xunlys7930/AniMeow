import { useId, useRef, useState } from 'react'
import { useSlidingIndicator } from '../hooks/useSlidingIndicator'
import type { WatchStatusItem } from '../types'
import { argbIntToHex } from '../utils/taxonomy'

interface SidebarStatusFilterProps {
  value: string
  availableStatuses: [string, number][]
  watchStatuses: WatchStatusItem[]
  onSelect: (status: string) => void
}

export function SidebarStatusFilter({
  value,
  availableStatuses,
  watchStatuses,
  onSelect
}: SidebarStatusFilterProps) {
  const [open, setOpen] = useState(true)
  const groupId = useId()
  const groupRef = useRef<HTMLDivElement>(null)
  const indicator = useSlidingIndicator(
    groupRef,
    '.tree-item.active',
    [open, value, availableStatuses],
    { axis: 'y', stretchOnMove: true, disabled: !open }
  )
  const statuses: [string, number | null][] = [['all', null], ...availableStatuses]
  if (value !== 'all' && !availableStatuses.some(([name]) => name === value)) {
    statuses.push([value, 0])
  }

  return (
    <div>
      <button
        type="button"
        className="tree-group-title sidebar-status-toggle"
        aria-expanded={open}
        aria-controls={groupId}
        onClick={() => setOpen((previous) => !previous)}
      >
        <span><span aria-hidden="true">{open ? '▾' : '▸'}</span> 状态筛选</span>
        {!open && value !== 'all' && <span className="sidebar-status-current">{value}</span>}
      </button>
      <div className="sidebar-status-reveal" data-open={open} inert={!open}>
        <div
          id={groupId}
          ref={groupRef}
          className={`tree-pill-group ${indicator.box ? 'has-sliding-pill' : ''}`}
        >
          {indicator.box && (
            <span
              ref={indicator.indicatorRef}
              className="sliding-pill tree-sliding-pill"
              aria-hidden="true"
              style={{
                width: indicator.box.width,
                height: indicator.box.height,
                transform: `translate3d(${indicator.box.left}px, ${indicator.box.top}px, 0)`
              }}
            />
          )}
          {statuses.map(([status, count]) => {
            const selected = value === status
            const color = argbIntToHex(watchStatuses.find(({ name }) => name === status)?.color)
            return (
              <button
                key={status}
                type="button"
                className={`tree-item ${selected ? 'active' : ''}`}
                aria-pressed={selected}
                onClick={() => onSelect(status)}
              >
                <span className="sidebar-status-label">
                  {color && <span className="sidebar-status-dot" style={{ backgroundColor: color }} aria-hidden="true" />}
                  <span className="sidebar-status-name" title={status === 'all' ? undefined : status}>
                    {status === 'all' ? '全部状态' : status}
                  </span>
                </span>
                {count !== null && <span className="tree-count">{count}</span>}
              </button>
            )
          })}
        </div>
      </div>
    </div>
  )
}
