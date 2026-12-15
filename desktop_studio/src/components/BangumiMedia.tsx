import { useMemo, useState } from 'react'
import { invoke } from '@tauri-apps/api/core'
import type { CuratorItem } from '../types'
import { useStudioDialog } from './StudioDialog'
type Remote = {
  subject_id: number
  title: string
  type: number
  rate: number
  comment: string
  vol_status: number
  ep_status: number
}
const labels = { type: '状态', rate: '评分', comment: '短评', volumes: '卷数', chapters: '章节' }
type Field = keyof typeof labels
export function BangumiMedia({
  items,
  account,
  busy,
  run,
  refresh
}: {
  items: CuratorItem[]
  account: number
  busy: boolean
  run: (label: string, action: () => Promise<void>, banner?: boolean) => Promise<void>
  refresh: () => Promise<void>
}) {
  const dialog = useStudioDialog()
  const [kind, choose] = useState(1),
    [rows, set] = useState<Remote[]>()
  const [filter, search] = useState(''),
    [selected, select] = useState<Record<number, Field[]>>({})
  const [message, notice] = useState('')
  const pairs = useMemo(() => {
    const local = new Map<number, CuratorItem>()
    for (const it of items)
      if (it.kind === (kind === 1 ? 'book' : 'game')) {
        const id = Number(it.externalSource === 'bangumi' ? it.externalId : it.secondaryBangumiId)
        if (id > 0) local.set(id, it)
      }
    const remote = new Map(rows?.map((r) => [r.subject_id, r]))
    return Array.from(new Set([...local.keys(), ...remote.keys()]))
      .map((subject) => {
        const before = local.get(subject),
          r = remote.get(subject)
        const title = before?.title ?? r?.title ?? String(subject)
        const status = (
          kind === 1 ? ['', '未看', '看完', '在看', '搁置', '弃坑'] : ['', '想玩', '已玩', '在玩', '搁置', '弃坑']
        )[r?.type ?? 0]
        const values = {
          type: [before?.status === '想看' ? '未看' : before?.status, status],
          rate: [before?.personalScore ?? 0, r?.rate ?? 0],
          comment: [before?.review ?? '', r?.comment ?? ''],
          volumes: [before?.bookVolumes, r?.vol_status],
          chapters: [before?.bookChapters, r?.ep_status]
        }
        const fields = (Object.keys(labels) as Field[]).filter(
          (k) =>
            (kind === 1 || !['volumes', 'chapters'].includes(k)) &&
            (!r || !before || values[k][0] !== values[k][1])
        )
        return { before, remote: r, subject, title, values, fields }
      })
      .filter((p) => p.fields.length && p.title.toLowerCase().includes(filter.trim().toLowerCase()))
  }, [items, kind, rows, filter])
  function read(next: number) {
    void run(
      '正在核对书籍和游戏…',
      async () => {
        choose(next)
        set(undefined)
        select({})
        notice('')
        set(await invoke<Remote[]>('bangumi_media_read', { account, kind: next }))
      },
      false
    )
  }
  async function apply(upload: boolean) {
    const work = pairs.filter((p) => selected[p.subject]?.length)
    if (!work.length) return
    if (
      work.some(
        (p) =>
          !(upload ? p.before : p.remote) || ((!p.before || !p.remote) && !selected[p.subject].includes('type'))
      )
    ) {
      notice('请检查同步方向。新增收藏需要勾选状态。')
      return
    }
    if (
      !(await dialog.confirm({
        title: upload ? '上报到 Bangumi' : '采用 Bangumi 内容',
        message: '所选字段将覆盖目标值，空值会清空原内容。新上报为私密收藏，已有公开收藏的短评可能公开。',
        tone: 'warning',
        confirmText: '确认同步',
        detail: (
          <div style={{ maxHeight: '32vh', overflow: 'auto' }}>
            {work.map((p) => (
              <p key={p.subject}>
                {p.title} · {selected[p.subject].map((k) => labels[k]).join('、')}
              </p>
            ))}
          </div>
        )
      }))
    )
      return
    await run(
      '正在逐项核实…',
      async () => {
        let n = 0
        try {
          for (const { subject, before, remote } of work) {
            await invoke('bangumi_media_apply', {
              account,
              upload,
              choice: { kind, subject, before, remote, fields: selected[subject] }
            })
            notice('已确认 ' + ++n + ' / ' + work.length + ' 项')
          }
        } catch (e) {
          notice('已确认 ' + n + ' 项，后续已停止，请重新对比。' + String(e))
        } finally {
          set(undefined)
          select({})
          await refresh()
        }
      },
      false
    )
  }
  return (
    <details>
      <summary>书籍与游戏 · 按字段核对</summary>
      <fieldset disabled={busy} style={{ border: 'none', minWidth: 0 }}>
        <button className="btn" onClick={() => read(1)}>
          对比书籍
        </button>{' '}
        <button className="btn" onClick={() => read(4)}>
          对比游戏
        </button>
        <p role="status">{message}</p>
        {rows && (
          <>
            <input
              className="inline-input"
              placeholder="筛选作品"
              value={filter}
              onChange={(e) => search(e.target.value)}
            />
            <span>
              　{kind === 1 ? '书籍' : '游戏'} · {pairs.length} 项差异（本机 → Bangumi）
            </span>
            <div style={{ maxHeight: 320, overflow: 'auto' }}>
              {pairs.map((p) => (
                <details key={p.subject}>
                  <summary>
                    {p.title} · {!p.remote ? '仅本机' : !p.before ? '仅 Bangumi' : '双方不同'}{' '}
                    {selected[p.subject]?.length ? '已选 ' + selected[p.subject].length + ' 项' : ''}
                  </summary>
                  {p.fields.map((k) => (
                    <label style={{ display: 'block', whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }} key={k}>
                      <input
                        type="checkbox"
                        checked={selected[p.subject]?.includes(k) ?? false}
                        onChange={(e) =>
                          select({
                            ...selected,
                            [p.subject]: e.target.checked
                              ? [...(selected[p.subject] ?? []), k]
                              : (selected[p.subject] ?? []).filter((x) => x !== k)
                          })
                        }
                      />
                      {labels[k]}　{p.before ? String(p.values[k][0] ?? '未知') : '未收藏'} →{' '}
                      {p.remote ? String(p.values[k][1] ?? '未知') : '未收藏'}
                    </label>
                  ))}
                </details>
              ))}
            </div>
            <button className="btn" onClick={() => void apply(false)}>
              采用当前筛选内所选字段
            </button>
            <button className="btn" onClick={() => void apply(true)}>
              上报当前筛选内所选字段
            </button>
          </>
        )}
      </fieldset>
    </details>
  )
}
