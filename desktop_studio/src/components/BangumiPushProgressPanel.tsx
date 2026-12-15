import { useEffect, useRef } from 'react'
import { isReducedMotionPreferred } from '../utils/continuityMotion'
import type { BangumiPushIssue, BangumiPushMode, BangumiPushProgress, BangumiPushResult, BangumiPushRow } from '../utils/bangumiPushBatch'

interface Props {
  rows: readonly BangumiPushRow[]
  progress: BangumiPushProgress
  result: BangumiPushResult | null
  mode: BangumiPushMode
  refreshing: boolean
  retryDisabled: boolean
  onChangeMode: (mode: BangumiPushMode) => void
  onRetry: (issues: BangumiPushIssue[]) => void
}

function phaseLabel(mode: BangumiPushMode, current: BangumiPushRow | null, result: BangumiPushResult | null) {
  if (result) return { completed: '上报已结束', stopped: '上报已停止', blocked: '上报提前结束' }[result.ended]
  if (mode === 'stopped') return '正在停止，等待在途作品处理完成'
  if (mode === 'paused') return current ? '将在在途作品处理完成后暂停' : '上报已暂停'
  return '正在上报到 Bangumi'
}

export function BangumiPushProgressPanel({ rows, progress, result, mode, refreshing, retryDisabled, onChangeMode, onRetry }: Props) {
  const headline = useRef<HTMLDivElement>(null)
  const controlsFocused = useRef(false)
  const current = result ? null : progress.current
  const active = result ? [] : progress.active ?? []
  const { succeeded, issues } = result ?? progress
  const failed = issues.filter(issue => !issue.skipped).length
  const processed = succeeded + failed
  const remaining = rows.length - processed - active.length
  const issueById = new Map(issues.map(issue => [issue.row.subjectId, issue]))
  const percent = Math.round(processed / rows.length * 100)
  const actionLayout = { display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8 } as const

  useEffect(() => {
    if (result && controlsFocused.current && document.activeElement === document.body) {
      headline.current?.focus({ preventScroll: true })
    }
  }, [result])

  return (
    <section aria-label="Bangumi 上报进度" style={{ display: 'grid', gap: 8, border: '1px solid var(--border-subtle)', padding: '8px 10px', borderRadius: 'var(--radius-sm)' }}>
      <div style={{ ...actionLayout, justifyContent: 'space-between' }}>
        <div ref={headline} tabIndex={-1} role="status" style={{ fontWeight: 600 }}>
          {phaseLabel(mode, current, result)} · {processed} / {rows.length} 部（{percent}%）
        </div>
        {!result && (
          <div style={actionLayout} onFocusCapture={() => { controlsFocused.current = true }} onBlurCapture={event => {
            if (event.relatedTarget) controlsFocused.current = event.currentTarget.contains(event.relatedTarget)
          }}>
            <button type="button" className="btn" disabled={mode === 'stopped'}
              onClick={() => onChangeMode(mode === 'paused' ? 'running' : 'paused')}>
              {mode === 'paused' ? '继续上报' : '暂停上报'}
            </button>
            <button type="button" className="btn" aria-disabled={mode === 'stopped'}
              onClick={() => { if (mode !== 'stopped') onChangeMode('stopped') }}>停止上报</button>
          </div>
        )}
      </div>
      <div className="studio-progress-track" role="progressbar" aria-label="已处理的动画" aria-valuemin={0}
        aria-valuemax={rows.length} aria-valuenow={processed}>
        <div style={{ position: 'absolute', inset: 0, background: 'var(--accent)', transformOrigin: 'left',
          transform: `scaleX(${processed / rows.length})`, transition: isReducedMotionPreferred() ? undefined : 'transform var(--dur-base) var(--ease-continuity)' }} />
      </div>
      <div style={{ ...actionLayout, color: 'var(--text-secondary)' }}>
        <span>成功 {succeeded} 部</span>
        <span>失败 {failed} 部</span>
        <span>{result ? '未提交' : '待上报'} {remaining} 部</span>
      </div>
      {current && <div>上报中 · {active.map(row => row.title).join('、')}</div>}
      {refreshing && <div role="status">正在刷新 Bangumi 差异列表…</div>}
      <details open={issues.length > 0 ? true : undefined}>
        <summary style={{ cursor: 'pointer' }}>作品明细</summary>
        <ol style={{ maxHeight: 180, overflow: 'auto', marginBlock: 8, paddingInlineStart: 28 }} tabIndex={0} aria-label="各部作品的上报状态">
          {rows.map((row) => {
            const issue = issueById.get(row.subjectId)
            const status = issue?.message ?? (active.some(item => item.subjectId === row.subjectId) ? '上报中'
              : result || progress.completed?.has(row.subjectId) ? '已上报' : '待上报')
            return <li key={row.subjectId}>{row.title} · {status}</li>
          })}
        </ol>
      </details>
      {result && issues.length > 0 && (
        <div><button type="button" className="btn" disabled={retryDisabled} onClick={() => onRetry(issues)}>只重试核实后仍未收藏的作品</button></div>
      )}
    </section>
  )
}
