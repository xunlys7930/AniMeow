import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { studioApi } from '../api'
import type {
  BackfillWatchRecordsResult,
  CuratorItem,
  MediaCarrier,
  WatchRecordRow
} from '../types'
import {
  buildWatchMonthGrid,
  getWatchMonthSummary,
  groupWatchRecordsByDate,
  shiftYearMonth,
  suggestDefaultBackfillRange,
  toLocalIsoDate,
  validateBackfillEpisodeRange,
  validateWatchDateInput
} from '../utils/watchCalendarLogic'
import { CoverImage } from './CoverImage'
import { useStudioDialog } from './StudioDialog'

interface WatchFootprintCalendarProps {
  items: CuratorItem[]
  mediaBaseUrl: string
  watchRecordsRevision?: number
  onSelectWork: (kind: MediaCarrier, id: number) => void
  onDataChanged?: () => void | Promise<void>
}

interface FeedbackState {
  message: string
  tone: 'ok' | 'error'
  jumpToDate?: string
  undoPayload?: {
    animeId: number
    animeTitle: string
    result: BackfillWatchRecordsResult
  }
}

const WEEKDAY_LABELS = ['一', '二', '三', '四', '五', '六', '日']

/**
 * 年鉴内置「个人追番足迹日历」：
 * 按月查看每日作品观看记录，支持单集修改观看日期、按日期补录多集（含撤销）与删除单条记录。
 */
export function WatchFootprintCalendar({
  items,
  mediaBaseUrl,
  watchRecordsRevision,
  onSelectWork,
  onDataChanged
}: WatchFootprintCalendarProps) {
  const dialog = useStudioDialog()
  const todayIso = useMemo(() => toLocalIsoDate(new Date()), [])
  const [viewYm, setViewYm] = useState<{ year: number; month: number }>(() => {
    const now = new Date()
    return { year: now.getFullYear(), month: now.getMonth() + 1 }
  })
  const [selectedDate, setSelectedDate] = useState<string>(() => toLocalIsoDate(new Date()))
  const [records, setRecords] = useState<WatchRecordRow[]>([])
  const [loading, setLoading] = useState<boolean>(true)
  const [loadError, setLoadError] = useState<string | null>(null)
  const [feedback, setFeedback] = useState<FeedbackState | null>(null)

  // 单行「改日期」内联编辑状态
  const [editingRecordId, setEditingRecordId] = useState<number | null>(null)
  const [editingDateValue, setEditingDateValue] = useState<string>('')
  const [savingEdit, setSavingEdit] = useState<boolean>(false)
  const [deletingId, setDeletingId] = useState<number | null>(null)

  // 补录多集表单状态
  const [backfillOpen, setBackfillOpen] = useState<boolean>(false)
  const [backfillQuery, setBackfillQuery] = useState<string>('')
  const [backfillAnimeId, setBackfillAnimeId] = useState<number | null>(null)
  const [backfillDate, setBackfillDate] = useState<string>(() => toLocalIsoDate(new Date()))
  const [backfillFirst, setBackfillFirst] = useState<string>('1')
  const [backfillLast, setBackfillLast] = useState<string>('1')
  const [submittingBackfill, setSubmittingBackfill] = useState<boolean>(false)
  const [undoingBackfill, setUndoingBackfill] = useState<boolean>(false)

  const animeItems = useMemo(
    () => items.filter((it) => it.kind === 'anime' || it.kind === 'live_action'),
    [items]
  )

  const loadSequence=useRef(0)
  const loadRecords = useCallback(async () => {
    const sequence=++loadSequence.current
    setLoading(true)
    setLoadError(null)
    try {
      const list = await studioApi.listWatchRecords()
      if(sequence!==loadSequence.current)return
      const ids=new Set(animeItems.map(a=>a.id))
      setRecords(list.filter(row=>ids.has(row.animeId)))
    } catch (err) {
      if(sequence===loadSequence.current)setLoadError(err instanceof Error ? err.message : String(err))
    } finally {
      if(sequence===loadSequence.current)setLoading(false)
    }
  }, [animeItems])

  useEffect(() => {
    void loadRecords()
    const reload=()=>void loadRecords()
    window.addEventListener('studio:rewatch',reload)
    return ()=>window.removeEventListener('studio:rewatch',reload)
  }, [loadRecords, watchRecordsRevision])

  const groupedByDate = useMemo(() => groupWatchRecordsByDate(records), [records])
  const monthGrid = useMemo(
    () => buildWatchMonthGrid(viewYm.year, viewYm.month, records, todayIso),
    [viewYm.year, viewYm.month, records, todayIso]
  )
  const monthSummary = useMemo(
    () => getWatchMonthSummary(viewYm.year, viewYm.month, records),
    [viewYm.year, viewYm.month, records]
  )

  const selectedRecords = useMemo(
    () => groupedByDate.get(selectedDate) ?? [],
    [groupedByDate, selectedDate]
  )

  const latestOverallDate = useMemo(() => {
    for (const r of records) {
      if (r.normalizedDate) return r.normalizedDate
    }
    return null
  }, [records])

  const filteredAnimeChoices = useMemo(() => {
    const q = backfillQuery.trim().toLowerCase()
    const matched = q
      ? animeItems.filter(
          (a) =>
            a.title.toLowerCase().includes(q) ||
            a.originalTitle.toLowerCase().includes(q)
        )
      : animeItems
    return matched.slice(0, 80)
  }, [animeItems, backfillQuery])

  const selectedBackfillAnime = useMemo(
    () => animeItems.find((a) => a.id === backfillAnimeId) ?? null,
    [animeItems, backfillAnimeId]
  )

  const openBackfillForDate = (targetDate: string) => {
    const safeDate = targetDate > todayIso ? todayIso : targetDate
    setBackfillDate(safeDate)
    const candidate =
      selectedBackfillAnime ??
      animeItems.find((a) => a.status === '在看') ??
      animeItems[0] ??
      null
    if (candidate) {
      setBackfillAnimeId(candidate.id)
      const range = suggestDefaultBackfillRange(candidate.progressPrimary, candidate.progressTotal)
      setBackfillFirst(String(range.first))
      setBackfillLast(String(range.last))
    }
    setBackfillOpen(true)
  }

  const handleBackfillAnimeChange = (nextId: number) => {
    setBackfillAnimeId(nextId)
    const found = animeItems.find((a) => a.id === nextId)
    if (found) {
      const range = suggestDefaultBackfillRange(found.progressPrimary, found.progressTotal)
      setBackfillFirst(String(range.first))
      setBackfillLast(String(range.last))
    }
  }

  const jumpToDate = (dateIso: string) => {
    const [yStr, mStr] = dateIso.split('-')
    const y = Number(yStr)
    const m = Number(mStr)
    if (Number.isFinite(y) && Number.isFinite(m) && m >= 1 && m <= 12) {
      setViewYm({ year: y, month: m })
    }
    setSelectedDate(dateIso)
  }

  const handleStartEditDate = (row: WatchRecordRow) => {
    setEditingRecordId(row.id)
    setEditingDateValue(row.normalizedDate ?? todayIso)
  }

  const handleConfirmEditDate = async (row: WatchRecordRow) => {
    const dateErr = validateWatchDateInput(editingDateValue, todayIso)
    if (dateErr) {
      setFeedback({ message: dateErr, tone: 'error' })
      return
    }
    const targetDate = editingDateValue.trim()
    if (targetDate === row.normalizedDate) {
      setEditingRecordId(null)
      return
    }

    setSavingEdit(true)
    try {
      const updated = await studioApi.changeWatchRecordDate({
        recordId: row.id,
        expectedAnimeId: row.animeId,
        expectedEpisode: row.episode,
        expectedRecordDate: row.recordDate,
        expectedRecordDateEditedAt: row.recordDateEditedAt,
        newDate: targetDate
      })
      setRecords((prev) => prev.map((r) => (r.id === updated.id ? updated : r)))
      setEditingRecordId(null)
      setFeedback({
        message: `已将《${row.animeTitle}》第 ${row.episode} 集观看日期改为 ${targetDate}`,
        tone: 'ok',
        jumpToDate: targetDate !== selectedDate ? targetDate : undefined
      })
    } catch (err) {
      setFeedback({
        message: `修改观看日期失败：${err instanceof Error ? err.message : String(err)}`,
        tone: 'error'
      })
    } finally {
      setSavingEdit(false)
    }
  }

  const handleDeleteRecord = async (row: WatchRecordRow) => {
    const ok = await dialog.confirm({
      title: '删除观看记录',
      message: `确定删除《${row.animeTitle}》第 ${row.episode} 集在 ${row.normalizedDate ?? '未知日期'} 的观看记录吗？不会扣减作品当前总集数。`,
      confirmText: '删除记录',
      cancelText: '取消',
      tone: 'danger'
    })
    if (!ok) return

    setDeletingId(row.id)
    try {
      const deleted = await studioApi.deleteWatchRecord(row.id,row)
      if (deleted) {
        setRecords((prev) => prev.filter((r) => r.id !== row.id))
        if (editingRecordId === row.id) setEditingRecordId(null)
        setFeedback({
          message: `已删除《${row.animeTitle}》第 ${row.episode} 集观看记录`,
          tone: 'ok'
        })
      }
    } catch (err) {
      setFeedback({
        message: `删除观看记录失败：${err instanceof Error ? err.message : String(err)}`,
        tone: 'error'
      })
    } finally {
      setDeletingId(null)
    }
  }

  const handleSubmitBackfill = async () => {
    if (!selectedBackfillAnime) {
      setFeedback({ message: '请先选择一部作品', tone: 'error' })
      return
    }
    const dateErr = validateWatchDateInput(backfillDate, todayIso)
    if (dateErr) {
      setFeedback({ message: dateErr, tone: 'error' })
      return
    }
    const firstEp = Number(backfillFirst)
    const lastEp = Number(backfillLast)
    const rangeErr = validateBackfillEpisodeRange(
      firstEp,
      lastEp,
      selectedBackfillAnime.progressTotal
    )
    if (rangeErr) {
      setFeedback({ message: rangeErr, tone: 'error' })
      return
    }

    setSubmittingBackfill(true)
    try {
      const targetDate = backfillDate.trim()
      const res = await studioApi.backfillWatchRecords({
        animeId: selectedBackfillAnime.id,
        date: targetDate,
        firstEpisode: firstEp,
        lastEpisode: lastEp
      })
      if (res.insertedCount === 0) {
        setFeedback({
          message: `所选集数在 ${targetDate} 均已存在记录，未新增`,
          tone: 'ok',
          jumpToDate: targetDate !== selectedDate ? targetDate : undefined
        })
      } else {
        await loadRecords()
        if (res.progressUpdated) {
          await onDataChanged?.()
        }
        jumpToDate(targetDate)
        setBackfillOpen(false)
        setFeedback({
          message: res.progressUpdated
            ? `已为《${selectedBackfillAnime.title}》补录 ${res.insertedCount} 集（进度更新至第 ${res.newWatchedEpisodes} 集 · ${res.newStatus}）`
            : `已为《${selectedBackfillAnime.title}》在 ${targetDate} 补录 ${res.insertedCount} 集记录`,
          tone: 'ok',
          undoPayload: {
            animeId: selectedBackfillAnime.id,
            animeTitle: selectedBackfillAnime.title,
            result: res
          }
        })
      }
    } catch (err) {
      setFeedback({
        message: `补录观看记录失败：${err instanceof Error ? err.message : String(err)}`,
        tone: 'error'
      })
    } finally {
      setSubmittingBackfill(false)
    }
  }

  const handleUndoBackfill = async () => {
    const payload = feedback?.undoPayload
    if (!payload) return
    setUndoingBackfill(true)
    try {
      const ok = await studioApi.undoBackfillWatchRecords({
        animeId: payload.animeId,
        insertedRecordIds: payload.result.insertedRecordIds,
        progressUpdated: payload.result.progressUpdated,
        previousWatchedEpisodes: payload.result.previousWatchedEpisodes,
        expectedWatchedEpisodes: payload.result.newWatchedEpisodes,
        previousStatus: payload.result.previousStatus,
        expectedStatus: payload.result.newStatus,
        previousWatchStartDate: payload.result.previousWatchStartDate,
        previousWatchFinishDate: payload.result.previousWatchFinishDate,
        previousStatusChangedAt: payload.result.previousStatusChangedAt
      })
      if (!ok) {
        setFeedback({
          message: '作品进度或记录已被后续修改，无法撤销本次补录',
          tone: 'error'
        })
        return
      }
      await loadRecords()
      if (payload.result.progressUpdated) {
        await onDataChanged?.()
      }
      setFeedback({
        message: `已撤销《${payload.animeTitle}》的本次补录`,
        tone: 'ok'
      })
    } catch (err) {
      setFeedback({
        message: `撤销补录失败：${err instanceof Error ? err.message : String(err)}`,
        tone: 'error'
      })
    } finally {
      setUndoingBackfill(false)
    }
  }

  const backfillPreviewWillAdvance = useMemo(() => {
    if (!selectedBackfillAnime) return false
    const f = Number(backfillFirst)
    const l = Number(backfillLast)
    if (!Number.isInteger(f) || !Number.isInteger(l) || f <= 0 || l < f) return false
    return f <= selectedBackfillAnime.progressPrimary + 1 && l > selectedBackfillAnime.progressPrimary
  }, [selectedBackfillAnime, backfillFirst, backfillLast])

  const monthLabel = `${viewYm.year} 年 ${String(viewYm.month).padStart(2, '0')} 月`
  const canGoNextMonth = (() => {
    const now = new Date()
    return (
      viewYm.year < now.getFullYear() ||
      (viewYm.year === now.getFullYear() && viewYm.month < now.getMonth() + 1)
    )
  })()

  return (
    <section className="card-box layout-diary" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      {/* 顶栏 */}
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 8 }}>
        <div>
          <div className="heading-font" style={{ fontSize: '1.1538rem', fontWeight: 700 }}>
            追番足迹日历 · 单集观看日期管理
          </div>
          <div style={{ fontSize: '0.8846rem', color: 'var(--text-muted)', marginTop: 2 }}>
            按日浏览并修改单集观看日期、按日期补录多集，改动会随备份与手机端双向互通
          </div>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
          <span className="badge mono">
            本月 {monthSummary.episodeCount} 集 / {monthSummary.activeDays} 天 / {monthSummary.animeCount} 部
          </span>
          <button
            type="button"
            className={`btn ${backfillOpen ? 'btn-primary' : ''}`}
            onClick={() => {
              if (backfillOpen) {
                setBackfillOpen(false)
              } else {
                openBackfillForDate(selectedDate)
              }
            }}
            disabled={animeItems.length === 0}
          >
            {backfillOpen ? '收起补录' : '+ 补录观看记录'}
          </button>
        </div>
      </div>

      {/* 反馈与撤销条 */}
      {feedback && (
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 8,
            flexWrap: 'wrap',
            padding: '7px 10px',
            borderRadius: 'var(--radius-sm)',
            background: 'var(--bg-canvas)',
            border: `1px solid ${feedback.tone === 'error' ? 'var(--danger)' : 'var(--positive)'}`,
            color: feedback.tone === 'error' ? 'var(--danger)' : 'var(--positive)',
            fontSize: '0.8846rem'
          }}
        >
          <span>{feedback.message}</span>
          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            {feedback.jumpToDate && (
              <button
                type="button"
                className="btn"
                style={{ height: 24, padding: '0 8px', fontSize: '0.8462rem' }}
                onClick={() => jumpToDate(feedback.jumpToDate!)}
              >
                跳到 {feedback.jumpToDate}
              </button>
            )}
            {feedback.undoPayload && (
              <button
                type="button"
                className="btn btn-primary"
                style={{ height: 24, padding: '0 8px', fontSize: '0.8462rem' }}
                disabled={undoingBackfill}
                onClick={() => void handleUndoBackfill()}
              >
                {undoingBackfill ? '撤销中...' : '撤销本次补录'}
              </button>
            )}
            <button
              type="button"
              className="btn btn-ghost"
              style={{ height: 24, padding: '0 6px' }}
              onClick={() => setFeedback(null)}
              aria-label="关闭提示"
            >
              ×
            </button>
          </div>
        </div>
      )}

      {loadError && (
        <div style={{ color: 'var(--danger)', fontSize: '0.8846rem' }}>
          读取观看记录失败：{loadError}
        </div>
      )}

      {/* 补录多集展开面板 */}
      {backfillOpen && (
        <div
          style={{
            padding: 12,
            background: 'var(--bg-canvas)',
            border: '1px solid var(--border-subtle)',
            borderRadius: 'var(--radius-sm)',
            display: 'flex',
            flexDirection: 'column',
            gap: 10
          }}
        >
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
            <span style={{ fontWeight: 700, fontSize: '0.9615rem' }}>按日期补录多集观看记录</span>
            <span style={{ fontSize: '0.8462rem', color: 'var(--text-muted)' }}>
              同日期已存在的集数会自动跳过，不重复入账
            </span>
          </div>

          <div
            style={{
              display: 'grid',
              gridTemplateColumns: 'minmax(200px, 1.4fr) minmax(140px, 0.8fr) 90px 90px auto',
              gap: 8,
              alignItems: 'end'
            }}
          >
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              <label style={{ fontSize: '0.8462rem', color: 'var(--text-secondary)' }}>
                选择作品（输入关键词筛选）
              </label>
              <div style={{ display: 'flex', gap: 6 }}>
                <input
                  className="inline-input"
                  style={{ width: 110, height: 28 }}
                  value={backfillQuery}
                  onChange={(e) => setBackfillQuery(e.target.value)}
                  placeholder="筛片名..."
                />
                <select
                  className="inline-input"
                  style={{ flex: 1, height: 28 }}
                  value={backfillAnimeId ?? ''}
                  onChange={(e) => handleBackfillAnimeChange(Number(e.target.value))}
                >
                  {filteredAnimeChoices.length === 0 ? (
                    <option value="">无匹配作品</option>
                  ) : (
                    filteredAnimeChoices.map((a) => (
                      <option key={a.id} value={a.id}>
                        {a.title}（{a.progressPrimary}/{a.progressTotal > 0 ? a.progressTotal : '?'} 集 · {a.status}）
                      </option>
                    ))
                  )}
                </select>
              </div>
            </div>

            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              <label style={{ fontSize: '0.8462rem', color: 'var(--text-secondary)' }}>观看日期</label>
              <input
                type="date"
                className="inline-input"
                style={{ height: 28 }}
                value={backfillDate}
                max={todayIso}
                onChange={(e) => setBackfillDate(e.target.value)}
              />
            </div>

            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              <label style={{ fontSize: '0.8462rem', color: 'var(--text-secondary)' }}>起始集</label>
              <input
                type="number"
                min={1}
                max={selectedBackfillAnime && selectedBackfillAnime.progressTotal > 0 ? selectedBackfillAnime.progressTotal : undefined}
                className="inline-input mono"
                style={{ height: 28 }}
                value={backfillFirst}
                onChange={(e) => setBackfillFirst(e.target.value)}
              />
            </div>

            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              <label style={{ fontSize: '0.8462rem', color: 'var(--text-secondary)' }}>结束集</label>
              <input
                type="number"
                min={1}
                max={selectedBackfillAnime && selectedBackfillAnime.progressTotal > 0 ? selectedBackfillAnime.progressTotal : undefined}
                className="inline-input mono"
                style={{ height: 28 }}
                value={backfillLast}
                onChange={(e) => setBackfillLast(e.target.value)}
              />
            </div>

            <button
              type="button"
              className="btn btn-primary"
              style={{ height: 28 }}
              disabled={submittingBackfill || !selectedBackfillAnime}
              onClick={() => void handleSubmitBackfill()}
            >
              {submittingBackfill ? '保存中...' : '确认补录'}
            </button>
          </div>

          {selectedBackfillAnime && (
            <div style={{ fontSize: '0.8462rem', color: 'var(--text-secondary)' }}>
              当前进度：{selectedBackfillAnime.progressPrimary}
              {selectedBackfillAnime.progressTotal > 0 ? ` / ${selectedBackfillAnime.progressTotal}` : ''} 集（{selectedBackfillAnime.status}）
              {' · '}
              {backfillPreviewWillAdvance
                ? `本次起止与当前进度衔接，将同步把进度推进至第 ${backfillLast} 集`
                : '仅补写对应日期单集足迹，不修改当前总观看集数'}
            </div>
          )}
        </div>
      )}

      {/* 主体：左侧月历网格 + 右侧当日单集列表 */}
      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'minmax(300px, 1.05fr) minmax(0, 1.25fr)',
          gap: 14,
          alignItems: 'start'
        }}
      >
        {/* 左侧月历 */}
        <div
          style={{
            padding: 12,
            background: 'var(--bg-canvas)',
            border: '1px solid var(--border-subtle)',
            borderRadius: 'var(--radius-sm)',
            display: 'flex',
            flexDirection: 'column',
            gap: 8
          }}
        >
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 6 }}>
            <button
              type="button"
              className="btn"
              style={{ height: 26, padding: '0 9px' }}
              onClick={() => setViewYm((prev) => shiftYearMonth(prev.year, prev.month, -1))}
            >
              上月
            </button>
            <span className="heading-font mono" style={{ fontWeight: 700, fontSize: '1rem' }}>
              {monthLabel}
            </span>
            <div style={{ display: 'flex', gap: 4 }}>
              <button
                type="button"
                className="btn btn-ghost"
                style={{ height: 26, padding: '0 8px', fontSize: '0.8462rem' }}
                onClick={() => jumpToDate(todayIso)}
              >
                今天
              </button>
              <button
                type="button"
                className="btn"
                style={{ height: 26, padding: '0 9px' }}
                disabled={!canGoNextMonth}
                onClick={() => setViewYm((prev) => shiftYearMonth(prev.year, prev.month, 1))}
              >
                下月
              </button>
            </div>
          </div>

          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(7, 1fr)', gap: 4, textAlign: 'center' }}>
            {WEEKDAY_LABELS.map((w) => (
              <div
                key={w}
                style={{ fontSize: '0.8077rem', color: 'var(--text-muted)', padding: '2px 0' }}
              >
                周{w}
              </div>
            ))}
          </div>

          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(7, 1fr)', gap: 4 }}>
            {monthGrid.map((cell) => {
              const isSelected = cell.date === selectedDate
              const levelBg =
                cell.level === 0
                  ? 'transparent'
                  : cell.level === 1
                    ? 'color-mix(in srgb, var(--accent) 16%, transparent)'
                    : cell.level === 2
                      ? 'color-mix(in srgb, var(--accent) 30%, transparent)'
                      : cell.level === 3
                        ? 'color-mix(in srgb, var(--accent) 48%, transparent)'
                        : 'color-mix(in srgb, var(--accent) 68%, transparent)'
              return (
                <button
                  key={cell.date}
                  type="button"
                  onClick={() => setSelectedDate(cell.date)}
                  title={
                    cell.episodeCount > 0
                      ? `${cell.date} · ${cell.episodeCount} 集（${cell.animeCount} 部）`
                      : cell.date
                  }
                  style={{
                    minHeight: 42,
                    padding: '4px 3px',
                    borderRadius: 'var(--radius-sm)',
                    border: isSelected
                      ? '1.5px solid var(--accent)'
                      : cell.isToday
                        ? '1px dashed var(--accent)'
                        : '1px solid var(--border-subtle)',
                    background: levelBg,
                    color: cell.inCurrentMonth ? 'var(--text-primary)' : 'var(--text-muted)',
                    opacity: cell.inCurrentMonth ? (cell.isFuture ? 0.55 : 1) : 0.48,
                    display: 'flex',
                    flexDirection: 'column',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    cursor: 'pointer'
                  }}
                >
                  <span className="mono" style={{ fontSize: '0.8462rem', fontWeight: isSelected || cell.isToday ? 700 : 500 }}>
                    {cell.dayOfMonth}
                  </span>
                  <span
                    className="mono"
                    style={{
                      fontSize: '0.7308rem',
                      color: cell.episodeCount > 0 ? 'var(--accent)' : 'transparent',
                      fontWeight: 700
                    }}
                  >
                    {cell.episodeCount > 0 ? `${cell.episodeCount}集` : '·'}
                  </span>
                </button>
              )
            })}
          </div>
        </div>

        {/* 右侧当日单集记录明细 */}
        <div
          style={{
            padding: 12,
            background: 'var(--bg-canvas)',
            border: '1px solid var(--border-subtle)',
            borderRadius: 'var(--radius-sm)',
            display: 'flex',
            flexDirection: 'column',
            gap: 8,
            minHeight: 300
          }}
        >
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 6 }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
              <span className="heading-font mono" style={{ fontWeight: 700, fontSize: '1rem' }}>
                {selectedDate}
              </span>
              <span className="badge mono">{selectedRecords.length} 条记录</span>
            </div>
            <div style={{ display: 'flex', gap: 6 }}>
              {selectedRecords.length === 0 && latestOverallDate && latestOverallDate !== selectedDate && (
                <button
                  type="button"
                  className="btn btn-ghost"
                  style={{ height: 24, padding: '0 8px', fontSize: '0.8462rem' }}
                  onClick={() => jumpToDate(latestOverallDate)}
                >
                  跳到最近记录 ({latestOverallDate})
                </button>
              )}
              {selectedDate <= todayIso && animeItems.length > 0 && (
                <button
                  type="button"
                  className="btn"
                  style={{ height: 24, padding: '0 8px', fontSize: '0.8462rem' }}
                  onClick={() => openBackfillForDate(selectedDate)}
                >
                  + 补录到此日
                </button>
              )}
            </div>
          </div>

          {loading ? (
            <div style={{ padding: 28, textAlign: 'center', color: 'var(--text-muted)' }}>
              正在读取单集观看记录...
            </div>
          ) : selectedRecords.length === 0 ? (
            <div
              style={{
                padding: '32px 16px',
                textAlign: 'center',
                color: 'var(--text-muted)',
                fontSize: '0.9231rem'
              }}
            >
              {selectedDate > todayIso
                ? '这一天还在未来，暂无观看记录。'
                : '这一天还没有记录过作品集数；可点击右上角「补录到此日」或在其他日期修改记录日期。'}
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8, maxHeight: 360, overflowY: 'auto' }}>
              {selectedRecords.map((row) => {
                if(row.id<0)return <div className="card-box" key={row.id} style={{padding:10}}>
                  <strong>{row.animeTitle}</strong> · {row.status} · 第 {row.episode} 集
                  <small>　可在作品详情管理重看轮次</small>
                </div>
                const isEditing = editingRecordId === row.id
                const origShort = row.originalRecordDate
                  ? row.originalRecordDate.trim().slice(0, 10)
                  : null
                const wasDateEdited =
                  Boolean(row.recordDateEditedAt) &&
                  Boolean(origShort) &&
                  origShort !== row.normalizedDate

                return (
                  <div
                    key={row.id}
                    style={{
                      display: 'flex',
                      flexDirection: 'column',
                      gap: 6,
                      padding: 8,
                      borderRadius: 'var(--radius-sm)',
                      background: 'var(--bg-surface)',
                      border: '1px solid var(--border-subtle)'
                    }}
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                      <div
                        style={{
                          width: 34,
                          height: 46,
                          flexShrink: 0,
                          borderRadius: 'var(--radius-sm)',
                          overflow: 'hidden',
                          background: 'var(--bg-canvas)',
                          cursor: 'pointer'
                        }}
                        onClick={() => onSelectWork(animeItems.find(a=>a.id===row.animeId)?.kind??'anime', row.animeId)}
                        title={`查看《${row.animeTitle}》详情`}
                      >
                        {row.animeCoverUrl ? (
                          <CoverImage
                            coverUrl={row.animeCoverUrl}
                            mediaBaseUrl={mediaBaseUrl}
                            alt={row.animeTitle}
                            style={{ width: '100%', height: '100%', objectFit: 'cover' }}
                          />
                        ) : null}
                      </div>

                      <div style={{ flex: 1, minWidth: 0 }}>
                        <div
                          className="heading-font"
                          style={{
                            fontWeight: 600,
                            cursor: 'pointer',
                            overflow: 'hidden',
                            textOverflow: 'ellipsis',
                            whiteSpace: 'nowrap'
                          }}
                          onClick={() => onSelectWork(animeItems.find(a=>a.id===row.animeId)?.kind??'anime', row.animeId)}
                          title={`点击打开《${row.animeTitle}》详情`}
                        >
                          {row.animeTitle}
                        </div>
                        <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap', marginTop: 2, fontSize: '0.8462rem', color: 'var(--text-secondary)' }}>
                          <span className="mono" style={{ fontWeight: 700, color: 'var(--accent)' }}>
                            第 {row.episode} 集
                          </span>
                          {row.animeTotalEpisodes > 0 && (
                            <span className="mono" style={{ color: 'var(--text-muted)' }}>
                              / 共 {row.animeTotalEpisodes} 集
                            </span>
                          )}
                          {wasDateEdited && origShort && (
                            <span className="badge" title={`原记录日期为 ${origShort}`}>
                              改自 {origShort}
                            </span>
                          )}
                        </div>
                      </div>

                      <div style={{ display: 'flex', alignItems: 'center', gap: 4, flexShrink: 0 }}>
                        <button
                          type="button"
                          className={`btn ${isEditing ? 'btn-primary' : ''}`}
                          style={{ height: 26, padding: '0 8px', fontSize: '0.8462rem' }}
                          onClick={() =>
                            isEditing ? setEditingRecordId(null) : handleStartEditDate(row)
                          }
                        >
                          {isEditing ? '收起' : '改日期'}
                        </button>
                        <button
                          type="button"
                          className="btn btn-ghost"
                          style={{ height: 26, padding: '0 8px', fontSize: '0.8462rem', color: 'var(--danger)' }}
                          disabled={deletingId === row.id}
                          onClick={() => void handleDeleteRecord(row)}
                        >
                          {deletingId === row.id ? '删除中' : '删除'}
                        </button>
                      </div>
                    </div>

                    {isEditing && (
                      <div
                        style={{
                          display: 'flex',
                          alignItems: 'center',
                          gap: 8,
                          flexWrap: 'wrap',
                          paddingTop: 6,
                          borderTop: '1px dashed var(--border-subtle)'
                        }}
                      >
                        <span style={{ fontSize: '0.8462rem', color: 'var(--text-secondary)' }}>
                          新观看日期：
                        </span>
                        <input
                          type="date"
                          className="inline-input"
                          style={{ height: 26 }}
                          value={editingDateValue}
                          max={todayIso}
                          onChange={(e) => setEditingDateValue(e.target.value)}
                        />
                        <button
                          type="button"
                          className="btn btn-primary"
                          style={{ height: 26, padding: '0 10px', fontSize: '0.8462rem' }}
                          disabled={savingEdit}
                          onClick={() => void handleConfirmEditDate(row)}
                        >
                          {savingEdit ? '保存中...' : '保存日期'}
                        </button>
                        <button
                          type="button"
                          className="btn btn-ghost"
                          style={{ height: 26, padding: '0 8px', fontSize: '0.8462rem' }}
                          disabled={savingEdit}
                          onClick={() => setEditingRecordId(null)}
                        >
                          取消
                        </button>
                      </div>
                    )}
                  </div>
                )
              })}
            </div>
          )}
        </div>
      </div>
    </section>
  )
}
