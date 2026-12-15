import { useState } from 'react'
import { clean, type Layout } from './model'
import { exportLayout, importLayout } from './share'
const key = 'studio.layout.schemes'
interface Scheme {
  name: string
  layout: Layout
}
function load(): Scheme[] {
  try {
    const rows = JSON.parse(localStorage.getItem(key) ?? '[]') as Scheme[]
    return rows.filter((r) => typeof r.name === 'string').map((r) => ({ name: r.name, layout: clean(r.layout) }))
  } catch {
    return []
  }
}
export function Schemes({
  draft,
  change,
  notice
}: {
  draft: Layout
  change: (value: Layout) => void
  notice: (s: string) => void
}) {
  const [list, update] = useState(load)
  const [name, rename] = useState('')
  const [index, select] = useState(-1)
  const current = list[index]
  function store(next: Scheme[]) {
    try {
      localStorage.setItem(key, JSON.stringify(next))
      update(next)
      select(-1)
      rename('')
      notice('本机方案已更新')
    } catch {
      notice('无法保存方案，请导出到文件')
    }
  }
  function add(layout: Layout) {
    if (!name.trim() || list.some((s) => s.name === name.trim())) {
      notice('请使用不重复的方案名')
      return
    }
    store([...list, { name: name.trim(), layout }])
  }
  return (
    <>
      <select
        aria-label="我的方案"
        value={index}
        onChange={(e) => {
          select(+e.target.value)
          rename(list[+e.target.value]?.name ?? '')
        }}
      >
        <option value={-1}>我的方案</option>
        {list.map(({ name }, i) => (
          <option key={name} value={i}>
            {name}
          </option>
        ))}
      </select>
      <input
        aria-label="方案名称"
        style={{ width: '100%' }}
        maxLength={40}
        value={name}
        onChange={(e) => rename(e.target.value)}
        placeholder="输入方案名称"
      />
      <div className="layout-actions">
        <button onClick={() => add(draft)}>另存为</button>
        {current && (
          <>
            <button onClick={() => change(current.layout)}>应用</button>
            <button onClick={() => add(current.layout)}>复制为</button>
            <button
              disabled={!name.trim() || list.some((s) => s.name === name.trim())}
              onClick={() => store(list.map((s) => (s === current ? { ...s, name: name.trim() } : s)))}
            >
              更名
            </button>
            <button
              onClick={() =>
                window.confirm('覆盖所选方案？') &&
                store(list.map((s) => (s === current ? { ...s, layout: draft } : s)))
              }
            >
              覆盖
            </button>
            <button onClick={() => window.confirm('删除所选方案？') && store(list.filter((s) => s !== current))}>
              删除
            </button>
          </>
        )}
      </div>
      <button
        onClick={() => {
          const url = URL.createObjectURL(
            new Blob([JSON.stringify(exportLayout(draft), null, 2)], { type: 'application/json' })
          )
          const a = document.createElement('a')
          a.href = url
          a.download = 'AniMeow-layout.json'
          a.click()
          setTimeout(() => URL.revokeObjectURL(url), 10000)
        }}
      >
        导出桌面与手机样式
      </button>
      <label>
        导入方案
        <input
          type="file"
          accept=".json"
          onChange={async (e) => {
            const file = e.target.files?.[0]
            e.target.value = ''
            if (!file) return
            try {
              if (file.size > 500000) throw Error()
              const raw = JSON.parse(await file.text())
              const next = importLayout(raw)
              if (!Object.keys(next).length && !(raw?.version === 1 && JSON.stringify(raw.desktop) === '{}'))
                throw Error()
              const scopes = [...new Set([...Object.keys(next), ...Object.keys(draft)])]
              const diff = scopes.flatMap((k) =>
                [...new Set([...Object.keys(next[k] ?? {}), ...Object.keys(draft[k] ?? {})])]
                  .filter((id) => JSON.stringify(next[k]?.[id]) !== JSON.stringify(draft[k]?.[id]))
                  .map((id) => (!next[k]?.[id] ? '重置' : draft[k]?.[id] ? '修改' : '新增'))
              )
              if (!diff.length) {
                notice('方案与当前布局一致')
                return
              }
              if (
                window.confirm(
                  ['新增', '修改', '重置']
                    .map((k) => k + ' ' + diff.filter((d) => d === k).length + ' 项')
                    .join('，') + '。导入后可撤销，继续？'
                )
              )
                change(next)
            } catch {
              notice('无法导入，请检查布局格式和大小')
            }
          }}
        />
      </label>
    </>
  )
}
