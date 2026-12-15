import { invoke } from '@tauri-apps/api/core'
import { useMemo, useState } from 'react'
import type { CellPatch, CuratorItem } from '../types'
import { header, preview } from '../utils/followList'
import { formatCarrierLabel } from '../api'
type Receipt = { after: CuratorItem; undo: CellPatch | null }
const modes = {
  status: '状态',
  rawRating: '评分（0–100，0 清空）',
  progressPrimary: '已看集数',
  tags: '添加标签',
  remove: '移除标签',
  replace: '替换标签',
  memo: '替换备注',
  append: '追加备注',
  watchStartDate: '开始日期',
  watchFinishDate: '完成日期',
  coverUrl: '封面网址',
  studioOrCircle: '制作信息',
  releaseDate: '发行日期'
}
type Mode = keyof typeof modes
function patchFor(it: CuratorItem, field: Mode, value: string): CellPatch {
  const patch: CellPatch = { kind: it.kind, id: it.id }
  const tags = value
    .split(/[,，]/)
    .map((s) => s.trim())
    .filter(Boolean)
  if (field === 'tags') patch.tags = [...new Set([...it.tags, ...tags])]
  else if (field === 'remove') patch.tags = it.tags.filter((t) => !tags.includes(t))
  else if (field === 'replace') patch.tags = tags
  else if (field === 'append') patch.memo = [it.memo, value].filter(Boolean).join('\n')
  else if (field === 'progressPrimary' || field === 'rawRating') patch[field] = Number(value)
  else patch[field] = value
  return patch
}
export function BatchTools({
  items,
  selected,
  refresh,
  invert
}: {
  items: CuratorItem[]
  selected: CuratorItem[]
  refresh: () => Promise<void>
  invert: () => void
}) {
  const [mode, open] = useState<'import' | 'edit' | 'history' | null>(null)
  const [raw, change] = useState(''),
    [skipped, skip] = useState(new Set<number>())
  const [field, choose] = useState<Mode>('status'),
    [value, set] = useState('')
  const [busy, wait] = useState(false),
    [message, notice] = useState('')
  const [history, save] = useState<{ time: string; receipts: Receipt[] }[]>([])
  const sheet = useMemo(() => {
    try {
      return { rows: preview(raw, items), error: '' }
    } catch (e) {
      return { rows: [], error: String(e) }
    }
  }, [raw, items])
  const additions = sheet.rows.filter((r) => !r.reason && !skipped.has(r.index))
  const targets = selected.filter((it) => it.kind !== 'game' && it.kind !== 'audio')
  const jobs = targets.map((before) => ({ op: 'edit', before, patch: patchFor(before, field, value.trim()) }))
  const invalid =
    (!value.trim() && !['memo', 'replace', 'watchStartDate', 'watchFinishDate'].includes(field)) ||
    ((field === 'rawRating' || field === 'progressPrimary') && !/^\d+$/.test(value)) ||
    (field === 'rawRating' && Number(value) > 100) ||
    (field === 'coverUrl' && !/^https:\/\//.test(value)) ||
    (field === 'progressPrimary' &&
      targets.some((it) => it.kind === 'book' || (it.progressTotal && Number(value) > it.progressTotal)))
  async function apply(payload: unknown[], undo?: number) {
    if (
      busy ||
      !payload.length ||
      !window.confirm(
        (undo === undefined ? '确认提交' : '确认撤销') + '这 ' + payload.length + ' 项？若作品已变化，整批将停止。'
      )
    )
      return
    wait(true)
    notice('')
    try {
      const receipts = await invoke<Receipt[]>('collection_batch', { jobs: payload })
      if (undo === undefined) {
        save((prev) => [{ time: new Date().toLocaleString(), receipts }, ...prev].slice(0, 8))
        change('')
        skip(new Set())
        set('')
      } else save((prev) => prev.filter((_, i) => i !== undo))
      open('history')
      notice('已完成 ' + payload.length + ' 项')
      try {
        await refresh()
      } catch (e) {
        notice('修改已保存，刷新失败，请重新打开页面。' + String(e))
      }
    } catch (e) {
      notice(String(e))
    } finally {
      wait(false)
    }
  }
  async function file(f?: File) {
    if (!f) return
    if (f.size > 4000000) {
      notice('文件过大，请分批导入')
      return
    }
    try {
      const bytes = await f.arrayBuffer()
      let encoding = 'UTF-8',
        text = ''
      try {
        text = new TextDecoder('utf-8', { fatal: true }).decode(bytes)
      } catch {
        encoding = 'GB18030'
        text = new TextDecoder('gb18030', { fatal: true }).decode(bytes)
      }
      change(text)
      skip(new Set())
      notice('已按 ' + encoding + ' 读取，请核对文字与状态')
    } catch (e) {
      notice(String(e))
    }
  }
  return (
    <>
      <button className="btn" data-open-import onClick={() => open(selected.length ? 'edit' : 'import')}>
        整理与迁移
      </button>
      {mode && (
        <dialog
          ref={(el) => {
            if (el && !el.open) el.showModal()
          }}
          className="desk-dialog batch-tools"
          style={{ width: 'min(780px,94vw)' }}
          onCancel={(e) => {
            e.preventDefault()
            if (!busy) open(null)
          }}
          onKeyDown={(e) => e.stopPropagation()}
        >
          <footer>
            {(['import', 'edit', 'history'] as const).map((m, i) => (
              <button
                disabled={busy}
                key={m}
                className={'btn ' + (m === mode ? 'btn-primary' : '')}
                onClick={() => {
                  open(m)
                  notice('')
                }}
              >
                {['B 站及清单迁入', '批量编辑', '本次操作记录'][i]}
              </button>
            ))}
            <button className="btn" disabled={busy} onClick={() => open(null)}>
              关闭
            </button>
          </footer>
          <p role="status">{busy ? '正在处理…' : message}</p>
          {mode === 'import' && (
            <div
              onDragOver={(e) => e.preventDefault()}
              onDrop={(e) => {
                e.preventDefault()
                void file(e.dataTransfer.files[0])
              }}
            >
              <p>
                拖入 UTF-8 或 GB18030 编码的 TXT、CSV、TSV 或 JSON，或每行粘贴一个作品名。B
                站清单使用下方表头，按列名自动匹配。重名及进度冲突默认跳过。
              </p>
              <input
                aria-label="选择清单"
                type="file"
                accept=".csv,.tsv,.json,.txt"
                onChange={(e) => {
                  void file(e.target.files?.[0])
                  e.target.value = ''
                }}
              />
              <button className="btn" onClick={() => change(header + '\n' + raw)}>
                插入标准表头
              </button>
              <textarea
                style={{ display: 'block', width: '100%', height: 110, marginBlock: 10 }}
                placeholder={header}
                value={raw}
                onChange={(e) => {
                  change(e.target.value)
                  skip(new Set())
                }}
              />
              <p>
                {sheet.error ||
                  '共 ' +
                    sheet.rows.length +
                    ' 行，待新增 ' +
                    additions.length +
                    ' 项，跳过 ' +
                    (sheet.rows.length - additions.length) +
                    ' 项'}
              </p>
              <div style={{ maxHeight: '32vh', overflow: 'auto' }}>
                {sheet.rows.map(({ index, title, reason, job, hint }) => (
                  <div key={index}>
                    <input
                      type="checkbox"
                      style={{ width: 'auto' }}
                      aria-label={title}
                      disabled={!!reason}
                      checked={!reason && !skipped.has(index)}
                      onChange={() => {
                        const next = new Set(skipped)
                        if (!next.delete(index)) next.add(index)
                        skip(next)
                      }}
                    />
                    {index + 1}　{title} · {job.input.status} · {job.progress}/{job.input.totalEpisodes || '未知'}
                    　{reason || '新增'} {hint}
                  </div>
                ))}
              </div>
              <button
                className="btn btn-primary"
                disabled={busy || !additions.length}
                onClick={() => void apply(additions.map((a) => a.job))}
              >
                迁入已选 {additions.length} 项
              </button>
            </div>
          )}
          {mode === 'edit' && (
            <>
              <p>在律表勾选作品。当前 {targets.length} 项可编辑，游戏和音声保留原值。</p>
              <button className="btn" onClick={invert}>
                反选当前筛选范围
              </button>
              <label>
                修改字段
                <select
                  value={field}
                  onChange={(e) => {
                    choose(e.target.value as Mode)
                    set('')
                  }}
                >
                  {Object.entries(modes).map(([k, v]) => (
                    <option key={k} value={k}>
                      {v}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                新内容
                <input
                  value={value}
                  onChange={(e) => set(e.target.value)}
                  placeholder="标签用逗号分隔，日期用年-月-日"
                />
              </label>
              <div style={{ maxHeight: '36vh', overflow: 'auto' }}>
                {jobs.map(({ before, patch }) => {
                  const prop = Object.keys(patch)[2] as keyof CellPatch
                  return (
                    <p key={before.syncKey}>
                      {formatCarrierLabel(before.kind)} · {before.title}　
                      {String(before[prop as keyof CuratorItem] ?? '空')} → {String(patch[prop] || '清空')}
                    </p>
                  )
                })}
              </div>
              <button
                className="btn btn-primary"
                disabled={busy || invalid || !targets.length}
                onClick={() => void apply(jobs)}
              >
                提交 {targets.length} 项
              </button>
            </>
          )}
          {mode === 'history' && (
            <>
              <p>本次窗口保留最近 8 批操作。撤销迁入会将未修改的新作品移入回收站。</p>
              {history.map(({ time, receipts }, i) => (
                <details key={time + i}>
                  <summary>
                    {time} · {receipts.length} 项
                  </summary>
                  <button
                    className="btn"
                    disabled={busy}
                    onClick={() =>
                      void apply(
                        receipts.map(({ after, undo }) =>
                          undo ? { op: 'edit', before: after, patch: undo } : { op: 'remove', before: after }
                        ),
                        i
                      )
                    }
                  >
                    核对并撤销本批
                  </button>
                  {receipts.map((r) => (
                    <p key={r.after.syncKey}>{r.after.title}</p>
                  ))}
                </details>
              ))}
            </>
          )}
        </dialog>
      )}
    </>
  )
}
