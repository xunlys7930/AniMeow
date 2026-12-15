import { Schemes } from './Schemes'
import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import {
  align,
  clean,
  colors,
  nodes,
  presets,
  ranges,
  renderRules,
  resolve,
  type Layout,
  type Style
} from './model'
import './layout.css'

const storage = 'studio.layout.v1'
const draftPrefix = storage + '.draft.'
function read(key: string): Layout {
  try {
    return clean(JSON.parse(localStorage.getItem(key) ?? '{}'))
  } catch {
    return {}
  }
}
const entries = Object.entries(nodes)
function pick(target: Element) {
  for (let el: Element | null = target; el && !el.matches('.studio-shell'); el = el.parentElement) {
    for (const [id, [, selector]] of entries) if (el.matches(selector)) return { id, el }
  }
}
const snap = (n: number, free: boolean) => Math.round(n / (free ? 1 : 4)) * (free ? 1 : 4)
export function LayoutEditor({ page, view, category }: { page: string; view: string; category: string }) {
  const draftKey = draftPrefix + (page === 'search' ? 'search' : 'main')
  const live = useRef<HTMLStyleElement>(null)
  const [saved, save] = useState(() => read(storage))
  const [open, show] = useState(false)
  const [draft, set] = useState(saved)
  const [index, scope] = useState(0)
  const [selection, select] = useState(['title'])
  const [original, compare] = useState(false)
  const [left, dock] = useState(false)
  const [message, notice] = useState('')
  const [rect, mark] = useState<DOMRect>()
  const [tab, switchTab] = useState('属性')
  const [hints, setHints] = useState<Record<string, string>>({})
  const [query, search] = useState('')
  const hovered = useRef<Element | null>(null)
  const outline = useRef<HTMLDivElement>(null)
  const handle = useRef<HTMLButtonElement>(null)
  const vertical = useRef<HTMLDivElement>(null)
  const horizontal = useRef<HTMLDivElement>(null)
  const handlers = useRef<Record<string, EventListener>>({})
  const [warning, warn] = useState('')
  const [hover, highlight] = useState<DOMRect>()
  const target = useRef<Element | null>(null)
  const panel = useRef<HTMLElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  const past = useRef<Layout[]>([]),
    future = useRef<Layout[]>([])
  const clipboard = useRef<Style | undefined>(undefined)
  const drag = useRef<{
    start: Layout
    box: DOMRect
    axes: number[][]
    ids: string[]
    x: number
    y: number
    w: number
    h: number
    resize: boolean
    moved: boolean
    frame?: number
    next?: Layout
    restore: () => void
    element: HTMLElement
  } | null>(null)
  const scopes = [
    'global',
    page,
    ...(page === 'curator' ? [page + '/' + view, page + '/' + view + '/' + category] : [])
  ]
  const key = scopes[index] ?? 'global'
  const id = selection[0]
  const effective = resolve(open ? draft : saved, scopes)
  const current = effective[id] ?? {}
  const displayed = original ? resolve(saved, scopes) : effective
  const css = renderRules(displayed)
  // Only row height and column order affect virtual table geometry.
  const columns = JSON.stringify(
    Object.fromEntries(
      Object.entries(displayed)
        .filter(([k, v]) => (k === 'row' ? v.height != null : k.startsWith('col') && v.order != null))
        .map(([k, v]) => [k, k === 'row' ? { height: v.height } : { order: v.order }])
    )
  )
  useLayoutEffect(() => {
    const detail = JSON.parse(columns)
    if (live.current) Object.assign(live.current, { rulesPage: detail })
    window.dispatchEvent(new CustomEvent('studio:columns', { detail }))
  }, [columns])
  useEffect(() => {
    const refresh = (e: StorageEvent) => {
      if (e.key === storage && !open) save(read(storage))
    }
    window.addEventListener('storage', refresh)
    return () => window.removeEventListener('storage', refresh)
  }, [open])
  function record(before: Layout) {
    past.current = [...past.current.slice(-79), before]
    future.current = []
  }
  function change(next: Layout) {
    record(draft)
    set(clean(next))
    notice('')
  }
  function patch(fields: Style) {
    const updated = { ...draft[key] }
    for (const name of selection) updated[name] = { ...updated[name], ...fields }
    change({ ...draft, [key]: updated })
  }
  function history(redo = false) {
    const entry = (redo ? future : past).current.pop()
    if (entry) {
      ;(redo ? past : future).current.push(draft)
      set(entry)
    }
  }
  function choose(name: string, multi: boolean, el: Element | null = null) {
    target.current = el
    if (el) switchTab('属性')
    select(multi ? [name, ...selection.filter((v) => v !== name)] : [name])
  }
  function close(commit: boolean) {
    if (!commit && JSON.stringify(draft) !== JSON.stringify(saved) && !window.confirm('放弃这次布局修改？'))
      return
    try {
      const latest = read(storage)
      if (commit && JSON.stringify(latest) !== JSON.stringify(saved)) {
        notice('另一窗口已更新布局，请另存方案后取消并重新打开')
        return
      }
      if (commit) {
        localStorage.setItem(storage, JSON.stringify(draft))
        save(draft)
      } else save(latest)
      localStorage.removeItem(draftKey)
    } catch {
      notice('无法保存，请先导出方案')
      return
    }
    drag.current?.restore()
    drag.current = null
    hovered.current = null
    show(false)
    compare(false)
    mark(undefined)
    highlight(undefined)
    ;(
      document.querySelector<HTMLButtonElement>('dialog.book-reader header button') ?? trigger.current
    )?.focus()
  }
  function start(e: { clientX: number; clientY: number }, ids: string[], box: DOMRect, resize: boolean) {
    if (!(target.current instanceof HTMLElement) || drag.current) return
    hovered.current = null
    highlight(undefined)
    const element = target.current
    const props = resize ? ['width', 'height', 'min-width'] : ['translate']
    const savedStyles = props.map((p) => [
      p,
      element.style.getPropertyValue(p),
      element.style.getPropertyPriority(p)
    ])
    const peers = Array.from(target.current?.parentElement?.children ?? [])
      .slice(0, 60)
      .filter((el) => el !== target.current && el.getClientRects().length)
      .map((el) => el.getBoundingClientRect())
    const axes = [
      peers.flatMap((r) => [r.left, r.right, (r.left + r.right) / 2]),
      peers.flatMap((r) => [r.top, r.bottom, (r.top + r.bottom) / 2])
    ]
    drag.current = {
      element,
      restore() {
        if (this.frame) cancelAnimationFrame(this.frame)
        if (this.moved) for (const [p, v, priority] of savedStyles) element.style.setProperty(p, v, priority)
        if (outline.current) {
          outline.current.style.translate = ''
          outline.current.style.width = box.width + 'px'
          outline.current.style.height = box.height + 'px'
        }
        if (handle.current) handle.current.style.translate = ''
        for (const line of [vertical.current, horizontal.current]) if (line) line.hidden = true
      },
      start: draft,
      box,
      axes,
      ids,
      x: e.clientX,
      y: e.clientY,
      w: box.width,
      h: box.height,
      resize,
      moved: false
    }
  }
  useEffect(() => {
    if (!open) return
    try {
      localStorage.setItem(draftKey, JSON.stringify(draft))
    } catch {
      notice('无法保存草稿，请导出备份')
    }
  }, [draft, open])
  useLayoutEffect(() => {
    if (!open) return
    document.documentElement.toggleAttribute('data-editing', true)
    const update = (refreshHints = true) => {
      const selector = nodes[id][1]
      let el = target.current
      if (!el?.isConnected || !el.matches(selector) || !el.getClientRects().length)
        el =
          Array.from(document.querySelectorAll(':is(.studio-shell,.studio-popup-root) ' + selector)).find(
            (e) => e.getClientRects().length
          ) ?? null
      target.current = el
      const box = el?.getBoundingClientRect()
      mark(box)
      if (!box || !el) {
        warn('')
        if (refreshHints) setHints({})
        return
      }
      if (refreshHints) {
        const style = getComputedStyle(el)
        const font = parseFloat(style.fontSize)
        const values: Record<string, string> = {
          x: '0',
          y: '0',
          width: String(Math.round(box.width)),
          height: String(Math.round(box.height))
        }
        for (const k of [
          'font-size',
          'font-weight',
          'letter-spacing',
          'gap',
          'padding',
          'margin',
          'border-width',
          'border-radius',
          'opacity',
          'line-height',
          'z-index'
        ]) {
          const raw = style.getPropertyValue(k)
          if (!/^-?[\d.]+(?:px)?$/.test(raw)) continue
          const n = parseFloat(raw)
          values[k] = String(
            Math.round(k === 'line-height' ? (100 * n) / font : k === 'opacity' ? 100 * n : n)
          )
        }
        setHints(values)
      }
      const covered = Array.from(el.parentElement?.children ?? [])
        .slice(0, 60)
        .some((other) => {
          if (other === el) return false
          const b = other.getBoundingClientRect()
          return (
            Math.min(box.right, b.right) - Math.max(box.left, b.left) > 4 &&
            Math.min(box.bottom, b.bottom) - Math.max(box.top, b.top) > 4
          )
        })
      warn(
        covered
          ? '与相邻元素重叠，请检查遮挡'
          : box.width < 16 || box.height < 12
            ? '尺寸较小，请检查可读性'
            : ''
      )
    }
    update()
    let frame = 0
    const schedule = (e: Event) => {
      if (frame || drag.current || panel.current?.contains(e.target instanceof Node ? e.target : null)) return
      hovered.current = null
      highlight(undefined)
      frame = requestAnimationFrame(() => {
        frame = 0
        update(false)
      })
    }
    window.addEventListener('scroll', schedule, true)
    const resize = () => update()
    window.addEventListener('resize', resize)
    return () => {
      cancelAnimationFrame(frame)
      window.removeEventListener('scroll', schedule, true)
      window.removeEventListener('resize', resize)
    }
  }, [open, css, selection, id])
  useLayoutEffect(() => {
    if (!open) return
    const inside = (ev: Event) => ev.target instanceof Node && panel.current?.contains(ev.target)
    function block(ev: Event) {
      if (!inside(ev)) {
        ev.preventDefault()
        ev.stopImmediatePropagation()
      }
    }
    function down(e: PointerEvent) {
      if (inside(e) || !(e.target instanceof Element)) return
      block(e)
      if (original || e.button !== 0 || drag.current) return
      const item = pick(e.target)
      if (!item) return
      const multi = e.shiftKey || e.ctrlKey
      choose(item.id, multi, item.el)
      start(
        e,
        multi ? [...new Set([item.id, ...selection])] : [item.id],
        item.el.getBoundingClientRect(),
        false
      )
    }
    function move(e: PointerEvent) {
      const d = drag.current
      if (!d) {
        const el = !inside(e) && e.target instanceof Element ? (pick(e.target)?.el ?? null) : null
        if (hovered.current !== el) {
          hovered.current = el
          highlight(el?.getBoundingClientRect())
        }
        return
      }
      block(e)
      const guides: (number | undefined)[] = []
      function axis(index: number, delta: number, a: number, b: number) {
        if (e.altKey || !d || !delta) return Math.round(delta)
        const edges = d.resize ? [b] : [a, b, (a + b) / 2]
        let best = 4,
          offset = snap(delta, false)
        for (const p of d.axes[index])
          for (const edge of edges) {
            const diff = Math.abs(edge + delta - p)
            if (diff < best) {
              best = diff
              guides[index] = p
              offset = Math.round(p - edge)
            }
          }
        return offset
      }
      const dx = axis(0, e.clientX - d.x, d.box.left, d.box.right),
        dy = axis(1, e.clientY - d.y, d.box.top, d.box.bottom)

      if (!d.moved) {
        if (!dx && !dy) return
        d.moved = true
      }
      const page = resolve(d.start, scopes)
      const updated = { ...d.start[key] }
      for (const name of d.ids) {
        const old = page[name] ?? {}
        updated[name] = {
          ...updated[name],
          ...(d.resize
            ? { width: d.w + dx, height: d.h + dy }
            : { x: Number(old.x ?? 0) + dx, y: Number(old.y ?? 0) + dy })
        }
      }
      // Preview one instance per frame. Commit all selected styles only on release.
      d.next = { ...d.start, [key]: updated }
      if (d.frame) cancelAnimationFrame(d.frame)
      d.frame = requestAnimationFrame(() => {
        d.frame = 0
        const style = updated[d.ids[0]]
        const clamp = (k: string) =>
          Math.round(Math.min(ranges[k][2], Math.max(ranges[k][1], Number(style[k]))))
        let x = dx,
          y = dy
        if (d.resize) {
          const w = clamp('width'),
            h = clamp('height')
          d.element.style.setProperty('min-width', '0', 'important')
          for (const el of [d.element, outline.current]) {
            el?.style.setProperty('width', w + 'px', 'important')
            el?.style.setProperty('height', h + 'px', 'important')
          }
          x = w - d.w
          y = h - d.h
        } else {
          const a = clamp('x'),
            b = clamp('y')
          d.element.style.setProperty('translate', a + 'px ' + b + 'px', 'important')
          x += a - Number(style.x)
          y += b - Number(style.y)
          if (outline.current) outline.current.style.translate = x + 'px ' + y + 'px'
        }
        if (handle.current) handle.current.style.translate = x + 'px ' + y + 'px'
        if (vertical.current) {
          vertical.current.hidden = guides[0] == null
          vertical.current.style.left = guides[0] + 'px'
        }
        if (horizontal.current) {
          horizontal.current.hidden = guides[1] == null
          horizontal.current.style.top = guides[1] + 'px'
        }
      })
    }
    function up(e: Event) {
      if (e.type === 'blur' && e.target !== window) return
      const d = drag.current
      if (d) {
        d.restore()
        drag.current = null
        if (d.next && e.type !== 'pointercancel') {
          record(d.start)
          set(clean(d.next))
          notice('')
        }
      }
    }
    function keyboard(e: KeyboardEvent) {
      if (e.isComposing || drag.current) return
      if (e.key === 'Escape') {
        e.preventDefault()
        e.stopImmediatePropagation()
        close(false)
        return
      }
      if (
        e.key !== 'Tab' &&
        inside(e) &&
        e.target instanceof Element &&
        e.target.matches('input,select,textarea')
      )
        return
      if (e.key === 'Tab') {
        const buttons = Array.from(
          panel.current!.querySelectorAll<HTMLElement>(
            'button:not(:disabled),select:not(:disabled),input:not(:disabled)'
          )
        ).filter((el) => !el.closest('[inert]'))
        const pos = buttons.indexOf(document.activeElement as HTMLElement)
        e.preventDefault()
        buttons[(pos + (e.shiftKey ? -1 : 1) + buttons.length) % buttons.length]?.focus()
        return
      }
      if (original) return
      if (e.ctrlKey && ['z', 'y'].includes(e.key.toLowerCase()))
        history(e.key.toLowerCase() === 'y' || e.shiftKey)
      else if (e.key.startsWith('Arrow')) {
        const field = ['ArrowUp', 'ArrowDown'].includes(e.key) ? 'y' : 'x'
        patch({
          [field]:
            Number(current[field] ?? 0) * 1 +
            (e.shiftKey ? 10 : 1) * (['ArrowLeft', 'ArrowUp'].includes(e.key) ? -1 : 1)
        })
      } else if (inside(e)) return
      e.preventDefault()
      e.stopImmediatePropagation()
    }
    const hooks: Record<string, EventListener> = {
      pointerdown: down as EventListener,
      pointermove: move as EventListener,
      pointerup: up,
      pointercancel: up,
      blur: up,
      keydown: keyboard as EventListener,
      click: block,
      dblclick: block,
      contextmenu: block,
      mousedown: block,
      mouseup: block,
      dragstart: block
    }
    handlers.current = hooks
  })
  useLayoutEffect(() => {
    if (!open) return
    const dispatch = (e: Event) => handlers.current[e.type]?.(e)
    const names = Object.keys(handlers.current)
    for (const n of names) window.addEventListener(n, dispatch, true)
    return () => {
      document.documentElement.removeAttribute('data-editing')
      for (const n of names) window.removeEventListener(n, dispatch, true)
      drag.current?.restore()
      drag.current = null
    }
  }, [open])
  const box = (r: DOMRect) => ({ left: r.left, top: r.top, width: r.width, height: r.height })
  return (
    <>
      <style ref={live} data-live-layout>
        {css}
      </style>
      <button
        className="btn"
        data-open-layout
        ref={trigger}
        onClick={() => {
          let resume = false
          try {
            resume = !!localStorage.getItem(draftKey) && window.confirm('上次编辑未完成，恢复草稿？')
          } catch {
            /* 文件导出仍可使用 */
          }
          set(resume ? read(draftKey) : saved)
          past.current = []
          future.current = []
          scope(0)
          notice('')
          switchTab('属性')
          search('')
          show(true)
          requestAnimationFrame(() => panel.current?.focus())
        }}
      >
        编辑布局
      </button>
      {open &&
        createPortal(
          <>
            <div
              hidden
              ref={vertical}
              className="layout-guide"
              style={{ top: 0, width: 1, height: '100vh' }}
            />
            <div
              hidden
              ref={horizontal}
              className="layout-guide"
              style={{ left: 0, height: 1, width: '100vw' }}
            />
            {!original && hover && <div className="layout-hit" style={box(hover)} />}
            {!original && rect && <div ref={outline} className="layout-hit selected" style={box(rect)} />}
            <aside
              ref={panel}
              className={'layout-panel' + (left ? ' left' : '')}
              role="dialog"
              aria-label="实景布局编辑"
              data-tool={tab}
              aria-modal="true"
              tabIndex={-1}
            >
              {!original && rect && (
                <button
                  aria-label="拖动调整宽高"
                  ref={handle}
                  className="layout-handle"
                  style={{ left: rect.right - 7, top: rect.bottom - 7 }}
                  onPointerDown={(e) => {
                    e.preventDefault()
                    start(e, selection, rect, true)
                  }}
                />
              )}
              <div className="layout-heading">
                <svg
                  width="21"
                  height="21"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="1.7"
                  strokeLinejoin="round"
                  aria-hidden="true"
                >
                  <path d="M3 7l9-4 9 4-9 4zM3 12l9 4 9-4M3 17l9 4 9-4" />
                </svg>
                <strong>实景编辑</strong>
                <button onClick={() => dock(!left)}>换边</button>
                <button onClick={() => close(false)}>取消</button>
                <button className="btn btn-primary" onClick={() => close(true)}>
                  保存
                </button>
              </div>
              <div className="layout-actions layout-tools">
                <button title="Ctrl + Z" disabled={!past.current.length} onClick={() => history()}>
                  撤销
                </button>
                <button title="Ctrl + Y" disabled={!future.current.length} onClick={() => history(true)}>
                  重做
                </button>
                <button aria-pressed={original} onClick={() => compare(!original)}>
                  {original ? '返回编辑' : '对比原样'}
                </button>
              </div>
              <label>
                作用范围
                <select value={index} onChange={(e) => scope(+e.target.value)}>
                  {scopes.map((s, i) => (
                    <option key={s} value={i}>
                      {['全局默认', '当前页面', '当前视图', '当前视图及分类'][i]}
                    </option>
                  ))}
                </select>
              </label>
              <div className="layout-tabs" role="group" aria-label="编辑工具">
                {['属性', '组件', '方案'].map((t) => (
                  <button key={t} aria-pressed={tab === t} onClick={() => switchTab(t)}>
                    {t}
                  </button>
                ))}
              </div>
              <div className="layout-body" inert={original} key={tab}>
                {tab === '组件' ? (
                  <>
                    <input
                      type="search"
                      aria-label="搜索组件"
                      placeholder="搜索组件名称"
                      value={query}
                      onChange={(e) => search(e.target.value)}
                    />
                    <div className="layout-tree">
                      {entries
                        .filter(([, [label]]) => label.includes(query.trim()))
                        .map(([name, [label]]) => (
                          <button
                            key={name}
                            aria-pressed={selection.includes(name)}
                            style={{ paddingLeft: 10 + (label.length - label.trimStart().length) * 14 }}
                            onClick={(e) => choose(name, e.shiftKey || e.ctrlKey)}
                          >
                            {label.trim()}
                            <small>
                              {effective[name]?.hidden
                                ? '已隐藏'
                                : selection.includes(name)
                                  ? '已选'
                                  : effective[name]
                                    ? '已调整'
                                    : ''}
                            </small>
                          </button>
                        ))}
                      {!entries.some(([, [label]]) => label.includes(query.trim())) && (
                        <small>找不到匹配的组件</small>
                      )}
                    </div>
                    <button className="layout-go" onClick={() => switchTab('属性')}>
                      调整{nodes[id][0].trim()}属性
                    </button>
                  </>
                ) : tab === '属性' ? (
                  <>
                    <div className="layout-selection">
                      <strong>
                        {nodes[id][0].trim()} {selection.length > 1 ? '等 ' + selection.length + ' 项' : ''}
                      </strong>
                      <small>
                        {rect
                          ? Math.round(rect.width) +
                            ' × ' +
                            Math.round(rect.height) +
                            (rect.left < 0 ||
                            rect.top < 0 ||
                            rect.right > innerWidth ||
                            rect.bottom > innerHeight
                              ? ' · 超出窗口'
                              : '')
                          : '当前未显示，可先设置样式'}
                      </small>
                    </div>
                    {warning && <strong role="status">{warning}</strong>}
                    <div className="layout-actions">
                      <button onClick={() => patch({ hidden: current.hidden ? 0 : 1 })}>
                        {current.hidden ? '显示' : '隐藏'}
                      </button>
                      <button
                        onClick={() => {
                          clipboard.current = { ...current }
                          notice('样式已复制')
                        }}
                      >
                        复制
                      </button>
                      <button onClick={() => clipboard.current && patch(clipboard.current)}>粘贴</button>
                      <button
                        onClick={() =>
                          change({
                            ...draft,
                            [key]: Object.fromEntries(
                              Object.entries(draft[key] ?? {}).filter(([n]) => !selection.includes(n))
                            )
                          })
                        }
                      >
                        重置组件
                      </button>
                    </div>
                    {id === 'rating' && (
                      <label>
                        评分图标
                        <select
                          value={current.symbol ?? 'none'}
                          onChange={(e) => patch({ symbol: e.target.value })}
                        >
                          <option value="none">无</option>
                          <option value="star">星形</option>
                          <option value="diamond">菱形</option>
                          <option value="circle">圆形</option>
                        </select>
                      </label>
                    )}
                    {[
                      ['位置与尺寸', 'x', 'y', 'width', 'height'],
                      ['文字', 'font-size', 'font-weight', 'line-height', 'letter-spacing', 'lines'],
                      [
                        '间距与外观',
                        'padding',
                        'margin',
                        'gap',
                        'border-radius',
                        'border-width',
                        'opacity',
                        'shadow'
                      ],
                      ['层级与顺序', 'order', 'z-index']
                    ].map(([group, ...fields]) => (
                      <section key={group} className="layout-group">
                        <strong>{group}</strong>
                        <div className="layout-props">
                          {fields.map((k) => {
                            const [name, min, max, unit] = ranges[k]
                            return (
                              <label key={k}>
                                {name}
                                <input
                                  key={id + key + String(current[k])}
                                  title={name + ' · ' + min + ' – ' + max + ' ' + unit}
                                  type="number"
                                  min={min}
                                  max={max}
                                  placeholder={hints[k] != null ? hints[k] + unit : '默认'}
                                  defaultValue={current[k] ?? ''}
                                  onKeyDown={(e) => {
                                    if (e.key === 'Enter') e.currentTarget.blur()
                                  }}
                                  onBlur={(e) => {
                                    const value = e.target.value === '' ? '' : Number(e.target.value)
                                    if (value !== (current[k] ?? '')) patch({ [k]: value })
                                  }}
                                />
                              </label>
                            )
                          })}
                        </div>
                      </section>
                    ))}
                    <label>
                      文字对齐
                      <select
                        value={current['text-align'] ?? ''}
                        onChange={(e) => patch({ 'text-align': e.target.value })}
                      >
                        <option value="">默认</option>
                        {align.map((v, i) => (
                          <option key={v} value={v}>
                            {['左', '中', '右'][i]}
                          </option>
                        ))}
                      </select>
                    </label>
                    {colors.map((k, i) => (
                      <label key={k}>
                        {['文字', '背景', '边框'][i]}
                        <input
                          type="color"
                          value={String(current[k] ?? '#777777')}
                          onChange={(e) => patch({ [k]: e.target.value })}
                        />
                        <button onClick={() => patch({ [k]: '' })}>重置</button>
                      </label>
                    ))}
                    <button onClick={() => change({ ...draft, [key]: {} })}>重置当前范围</button>
                  </>
                ) : (
                  <>
                    <strong>布局预设</strong>
                    <div className="layout-actions">
                      {Object.entries(presets).map(([name, layout]) => (
                        <button key={name} onClick={() => change({ ...draft, [key]: layout.global ?? {} })}>
                          {name}
                        </button>
                      ))}
                    </div>
                    <Schemes draft={draft} change={change} notice={notice} />
                  </>
                )}
              </div>
              <div className="layout-tips" role="status">
                {message ||
                  (original
                    ? '正在预览已保存的布局'
                    : tab === '组件'
                      ? '按住 Shift 多选，再进入属性统一调整'
                      : tab === '方案'
                        ? '预设应用于当前范围，可撤销'
                        : '拖动移动 · 右下角缩放 · Alt 取消吸附 · 方向键微调')}
              </div>
            </aside>
          </>,
          document.querySelector('dialog.book-reader[open]') ?? document.body
        )}
    </>
  )
}
