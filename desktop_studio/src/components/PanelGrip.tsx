import { useLayoutEffect, useRef, useState } from 'react'

export function PanelGrip({ detail = false }: { detail?: boolean }) {
  const key = detail ? 'studio.width.detail' : 'studio.width.sidebar'
  const min = detail ? 300 : 160,
    max = detail ? 680 : 340
  const limiter = (n: number) => Math.max(min, Math.min(max, Math.round(n)))
  const ref = useRef<HTMLDivElement>(null)
  const drag = useRef<{ x: number; width: number } | undefined>(undefined)
  const [value, set] = useState(() => Number(localStorage.getItem(key)) || 0)
  useLayoutEffect(() => {
    const el = ref.current?.parentElement
    if (!el) return
    const prop = detail ? 'width' : '--sidebar-width'
    if (value)
      el.style.setProperty(prop, 'min(' + limiter(value) + 'px,' + (detail ? 'calc(100vw - 32px)' : '40vw') + ')')
    else el.style.removeProperty(prop)
  }, [value, detail])
  function change(n: number) {
    set(n)
    localStorage.setItem(key, String(n))
  }
  return (
    <div
      ref={ref}
      className="studio-panel-grip"
      tabIndex={0}
      role="separator"
      aria-label={detail ? '详情宽度' : '侧栏宽度'}
      aria-orientation="vertical"
      aria-valuemin={min}
      aria-valuemax={max}
      aria-valuenow={value || (detail ? 356 : 214)}
      title="拖动调整宽度，双击复位"
      onDoubleClick={() => change(0)}
      onKeyDown={(e) => {
        if (e.key === 'Home') change(0)
        else if (e.key === 'ArrowLeft' || e.key === 'ArrowRight')
          change(
            limiter(
              e.currentTarget.parentElement!.offsetWidth + (e.key === 'ArrowRight' ? 8 : -8) * (detail ? -1 : 1)
            )
          )
        else return
        e.preventDefault()
        e.stopPropagation()
      }}
      onPointerDown={(e) => {
        if (e.button !== 0) return
        e.currentTarget.setPointerCapture(e.pointerId)
        drag.current = { x: e.clientX, width: e.currentTarget.parentElement!.offsetWidth }
        e.currentTarget.parentElement!.classList.add('panel-resizing')
      }}
      onPointerMove={(e) => {
        const d = drag.current
        if (d) set(limiter(d.width + (e.clientX - d.x) * (detail ? -1 : 1)))
      }}
      onLostPointerCapture={(e) => {
        drag.current = undefined
        e.currentTarget.parentElement!.classList.remove('panel-resizing')
        change(value)
      }}
    />
  )
}
