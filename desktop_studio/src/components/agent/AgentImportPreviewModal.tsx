import React, { useCallback, useEffect, useMemo, useState } from 'react'
import { studioApi } from '../../api'
import {
  isImportJobCommittedStatus,
  isImportJobReadyStatus,
  type AgentProposal,
  type AgentVerifyJobSummary,
  type ImportItemCategory,
  type ImportJobItem,
  type ImportJobSummary
} from '../../types'
import { useDraggablePanel, useFloatingLayer } from '../../utils/floatingLayer'

interface AgentImportPreviewModalProps {
  open: boolean
  sessionId: string | null
  job: ImportJobSummary | null
  onClose: () => void
  onChanged: () => Promise<void> | void
  onDomainsChanged: (domains: string[]) => void
  onVerifyStarted: (vjob: AgentVerifyJobSummary) => Promise<void> | void
  onProposalCreated?: (proposal: AgentProposal) => void
  onToast?: (msg: string) => void
}

type FilterTab = ImportItemCategory | 'all'

const PAGE_SIZE = 100

const CATEGORY_LABELS: Record<FilterTab, string> = {
  new: '新增',
  conflict: '冲突',
  ambiguous: '疑似重名',
  error: '异常',
  all: '全部'
}

const KIND_LABELS: Record<string, string> = {
  anime: '动画',
  book: '书籍',
  game: '游戏',
  audio: '音频'
}

function formatKindLabel(kind: string): string {
  return KIND_LABELS[kind] ?? kind
}

export const AgentImportPreviewModal: React.FC<AgentImportPreviewModalProps> = ({
  open,
  sessionId,
  job,
  onClose,
  onChanged,
  onDomainsChanged,
  onVerifyStarted,
  onProposalCreated,
  onToast
}) => {
  const { zIndex: layerZ, bringToFront } = useFloatingLayer(open, 'modal')
  const { offset: dragOffset, dragHandlers } = useDraggablePanel({
    open,
    resetOnOpen: true,
    minY: -220
  })

  const [activeTab, setActiveTab] = useState<FilterTab>('new')
  const [search, setSearch] = useState('')
  const [offset, setOffset] = useState(0)
  const [loading, setLoading] = useState(false)
  const [items, setItems] = useState<ImportJobItem[]>([])
  const [totalFiltered, setTotalFiltered] = useState(0)
  const [selectedRows, setSelectedRows] = useState<Set<number>>(new Set())
  const [conflictStrategy, setConflictStrategy] = useState<string>('')
  const [busyAction, setBusyAction] = useState<
    'commit' | 'revert' | 'verify' | 'rehydrate' | 'select_all' | null
  >(null)

  const jobId = job?.id ?? null
  const ready = isImportJobReadyStatus(job?.status)
  const committed = isImportJobCommittedStatus(job?.status)

  // 打开新任务时默认切到首个非空分组并清空旧勾选
  useEffect(() => {
    if (!open || !job) return
    const nextTab: FilterTab =
      job.summary.newCount > 0
        ? 'new'
        : job.summary.conflictCount > 0
          ? 'conflict'
          : job.summary.ambiguousCount > 0
            ? 'ambiguous'
            : job.summary.errorCount > 0
              ? 'error'
              : 'all'
    setActiveTab(nextTab)
    setSearch('')
    setOffset(0)
    setSelectedRows(new Set())
    setConflictStrategy('')
  }, [open, jobId])

  const loadPage = useCallback(
    async (tab: FilterTab, query: string, pageOffset: number, autoCheckNewConflict: boolean) => {
      if (!jobId) return
      setLoading(true)
      try {
        const res = await studioApi.agentQueryImportJobItems({
          jobId,
          category: tab,
          search: query.trim() || null,
          offset: pageOffset,
          limit: PAGE_SIZE
        })
        setItems(res.items)
        setTotalFiltered(res.totalFilteredCount)
        if (autoCheckNewConflict) {
          setSelectedRows((prev) => {
            if (prev.size > 0) return prev
            const next = new Set<number>()
            for (const it of res.items) {
              if (it.category === 'new' || it.category === 'conflict') {
                next.add(it.rowIndex)
              }
            }
            return next
          })
        }
      } catch (e) {
        onToast?.(e instanceof Error ? e.message : String(e))
      } finally {
        setLoading(false)
      }
    },
    [jobId, onToast]
  )

  useEffect(() => {
    if (!open || !jobId) return
    void loadPage(activeTab, search, offset, ready && offset === 0 && search.trim() === '')
  }, [open, jobId, activeTab, search, offset, ready, loadPage])

  const selectableOnPage = useMemo(
    () => items.filter((it) => it.category !== 'error').map((it) => it.rowIndex),
    [items]
  )

  const allOnPageSelected =
    selectableOnPage.length > 0 && selectableOnPage.every((idx) => selectedRows.has(idx))

  const toggleRow = (rowIndex: number) => {
    setSelectedRows((prev) => {
      const next = new Set(prev)
      if (next.has(rowIndex)) next.delete(rowIndex)
      else next.add(rowIndex)
      return next
    })
  }

  const togglePageAll = () => {
    setSelectedRows((prev) => {
      const next = new Set(prev)
      if (allOnPageSelected) {
        for (const idx of selectableOnPage) next.delete(idx)
      } else {
        for (const idx of selectableOnPage) next.add(idx)
      }
      return next
    })
  }

  const handleSelectAllInCategory = async (category: 'new' | 'conflict' | 'both') => {
    if (!jobId || busyAction) return
    setBusyAction('select_all')
    try {
      const cats: Array<'new' | 'conflict'> =
        category === 'both' ? ['new', 'conflict'] : [category]
      const collected = new Set<number>(selectedRows)
      for (const cat of cats) {
        let curOffset = 0
        while (true) {
          const page = await studioApi.agentQueryImportJobItems({
            jobId,
            category: cat,
            offset: curOffset,
            limit: 200
          })
          for (const it of page.items) {
            collected.add(it.rowIndex)
          }
          curOffset += page.items.length
          if (page.items.length === 0 || curOffset >= page.totalFilteredCount) break
        }
      }
      setSelectedRows(collected)
      onToast?.(`已勾选 ${collected.size} 条待导入记录`)
    } catch (e) {
      onToast?.(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(null)
    }
  }

  const handleCommit = async () => {
    if (!sessionId || !jobId || busyAction) return
    const indices = Array.from(selectedRows).sort((a, b) => a - b)
    if (indices.length === 0) {
      onToast?.('请至少勾选 1 条待导入记录')
      return
    }
    setBusyAction('commit')
    try {
      const res = await studioApi.agentCommitImportJob({
        sessionId,
        jobId,
        selectedRowIndices: indices,
        conflictStrategy: conflictStrategy || null
      })
      onDomainsChanged(res.changedDomains)
      await onChanged()
      onToast?.(
        `本地事务落库完成：新增 ${res.createdCount} 条，更新 ${res.updatedCount} 条，跳过 ${res.skippedCount} 条`
      )
    } catch (e) {
      onToast?.(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(null)
    }
  }

  const handleRevert = async () => {
    if (!sessionId || !jobId || busyAction) return
    setBusyAction('revert')
    try {
      const res = await studioApi.agentRevertImportJob(sessionId, jobId)
      onDomainsChanged(res.changedDomains)
      await onChanged()
      onToast?.(`已整批撤销 ${res.revertedCount} 条导入变更`)
    } catch (e) {
      onToast?.(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(null)
    }
  }

  const handleStartVerify = async () => {
    if (!sessionId || !jobId || busyAction) return
    setBusyAction('verify')
    try {
      const vjob = await studioApi.agentStartVerifyFromImportJob(sessionId, jobId, 'all')
      await onVerifyStarted(vjob)
      await onChanged()
      onToast?.(`已启动 Bangumi 后台核实（共 ${vjob.totalCount} 部）`)
      try {
        await studioApi.agentRunVerifyJobStep(vjob.id, 20, false)
        await onVerifyStarted(vjob)
      } catch (stepErr) {
        onToast?.(
          `核实任务已创建，可在对话区核实卡片继续：${
            stepErr instanceof Error ? stepErr.message : String(stepErr)
          }`
        )
      }
      onClose()
    } catch (e) {
      onToast?.(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(null)
    }
  }

  const handleRehydrateBound = async () => {
    if (!sessionId || !jobId || busyAction) return
    setBusyAction('rehydrate')
    try {
      const res = await studioApi.agentRehydrateFromImportJob(sessionId, jobId)
      if (res.proposal) {
        onProposalCreated?.(res.proposal)
        onToast?.(
          `已拉取 ${res.filledCount} 部作品的缺失资料与封面，请在对话区变更方案卡片确认落库`
        )
      } else {
        onToast?.('已绑定条目的资料与封面均已完整，无需补全')
      }
      await onChanged()
      onClose()
    } catch (e) {
      onToast?.(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(null)
    }
  }

  if (!open || !job) return null

  const totalPages = Math.max(1, Math.ceil(totalFiltered / PAGE_SIZE))
  const currentPage = Math.floor(offset / PAGE_SIZE) + 1
  const boundCount = job.boundRehydrateCount ?? 0
  const unboundCount = job.unboundVerifyCount ?? 0
  const canRehydrateBound = Boolean(job.canRehydrateBound)

  const tabCounts: Record<FilterTab, number> = {
    new: job.summary.newCount,
    conflict: job.summary.conflictCount,
    ambiguous: job.summary.ambiguousCount,
    error: job.summary.errorCount,
    all: job.summary.totalRows
  }

  return (
    <div
      className="modal-backdrop agent-modal-backdrop"
      style={{ zIndex: layerZ }}
      onMouseDown={bringToFront}
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose()
      }}
    >
      <div
        className="agent-config-modal"
        style={{
          width: 'min(960px, 94vw)',
          maxHeight: '88vh',
          transform: `translate3d(${dragOffset.x}px, ${dragOffset.y}px, 0)`
        }}
      >
        <div className="agent-config-header" {...dragHandlers}>
          <div>
            <h3>分组导入预览确认 · {job.fileName}</h3>
            <p className="agent-muted" style={{ margin: '4px 0 0', fontSize: 12 }}>
              任务 {job.id} · 先本地事务落库（支持整批撤销），再按需补全已绑定条目的资料封面或核实未绑定条目
            </p>
          </div>
          <button
            type="button"
            className="agent-mini-btn"
            onClick={onClose}
            aria-label="关闭"
            style={{ flexShrink: 0 }}
          >
            关闭
          </button>
        </div>

        {/* 分组标签栏 + 搜索 */}
        <div
          style={{
            display: 'flex',
            flexWrap: 'wrap',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 10,
            padding: '10px 18px',
            borderBottom: '1px solid var(--border-subtle, rgba(255,255,255,0.08))'
          }}
        >
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
            {(['new', 'conflict', 'ambiguous', 'error', 'all'] as FilterTab[]).map((tab) => (
              <button
                key={tab}
                type="button"
                className={`agent-mini-btn ${activeTab === tab ? 'is-active' : ''}`}
                style={
                  activeTab === tab
                    ? {
                        background: 'var(--accent, #5b8cff)',
                        color: '#fff',
                        borderColor: 'transparent'
                      }
                    : undefined
                }
                onClick={() => {
                  setActiveTab(tab)
                  setOffset(0)
                }}
              >
                {CATEGORY_LABELS[tab]} ({tabCounts[tab]})
              </button>
            ))}
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <input
              type="text"
              value={search}
              onChange={(e) => {
                setSearch(e.target.value)
                setOffset(0)
              }}
              placeholder="按标题筛选…"
              style={{
                padding: '5px 10px',
                fontSize: 12.5,
                borderRadius: 6,
                border: '1px solid var(--border-subtle, rgba(255,255,255,0.14))',
                background: 'var(--bg-input, rgba(0,0,0,0.18))',
                color: 'inherit',
                width: 190
              }}
            />
          </div>
        </div>

        {/* 快捷勾选栏 */}
        {ready && (
          <div
            style={{
              display: 'flex',
              flexWrap: 'wrap',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: 8,
              padding: '8px 18px',
              fontSize: 12,
              background: 'rgba(128,128,128,0.06)',
              borderBottom: '1px solid var(--border-subtle, rgba(255,255,255,0.06))'
            }}
          >
            <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8 }}>
              <button
                type="button"
                className="agent-mini-btn"
                disabled={selectableOnPage.length === 0}
                onClick={togglePageAll}
              >
                {allOnPageSelected ? '取消本页勾选' : '全选本页'}
              </button>
              <button
                type="button"
                className="agent-mini-btn"
                disabled={busyAction !== null || job.summary.newCount === 0}
                onClick={() => handleSelectAllInCategory('new')}
              >
                全选全部新增 ({job.summary.newCount})
              </button>
              <button
                type="button"
                className="agent-mini-btn"
                disabled={
                  busyAction !== null ||
                  job.summary.newCount + job.summary.conflictCount === 0
                }
                onClick={() => handleSelectAllInCategory('both')}
              >
                全选新增+冲突 ({job.summary.newCount + job.summary.conflictCount})
              </button>
              {selectedRows.size > 0 && (
                <button
                  type="button"
                  className="agent-mini-btn"
                  onClick={() => setSelectedRows(new Set())}
                >
                  清空已选
                </button>
              )}
            </div>

            <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
              <span className="agent-muted">冲突处理策略：</span>
              <select
                value={conflictStrategy}
                onChange={(e) => setConflictStrategy(e.target.value)}
                style={{
                  padding: '4px 8px',
                  fontSize: 12,
                  borderRadius: 6,
                  border: '1px solid var(--border-subtle, rgba(255,255,255,0.14))',
                  background: 'var(--bg-input, rgba(0,0,0,0.22))',
                  color: 'inherit'
                }}
              >
                <option value="">沿用规则默认</option>
                <option value="fill_missing">仅补全库内空字段</option>
                <option value="overwrite_non_user">覆盖非手填字段（保护手填）</option>
                <option value="prefer_import">导入值优先覆盖</option>
                <option value="skip_existing">跳过所有冲突条目</option>
              </select>
            </div>
          </div>
        )}

        {/* 明细列表 */}
        <div style={{ flex: 1, overflowY: 'auto', padding: '10px 18px' }}>
          {loading ? (
            <div className="agent-muted" style={{ padding: 24, textAlign: 'center' }}>
              正在加载明细…
            </div>
          ) : items.length === 0 ? (
            <div className="agent-muted" style={{ padding: 24, textAlign: 'center' }}>
              当前筛选条件下暂无记录
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {items.map((item) => {
                const isError = item.category === 'error'
                const checked = selectedRows.has(item.rowIndex)
                return (
                  <div
                    key={item.rowIndex}
                    style={{
                      display: 'flex',
                      alignItems: 'flex-start',
                      gap: 10,
                      padding: '10px 12px',
                      borderRadius: 8,
                      border: '1px solid var(--border-subtle, rgba(255,255,255,0.09))',
                      background: checked ? 'rgba(91, 140, 255, 0.08)' : 'rgba(128,128,128,0.04)'
                    }}
                  >
                    {ready && (
                      <input
                        type="checkbox"
                        checked={checked}
                        disabled={isError}
                        onChange={() => toggleRow(item.rowIndex)}
                        style={{ marginTop: 3 }}
                        aria-label={`勾选第 ${item.rowIndex} 行`}
                      />
                    )}
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div
                        style={{
                          display: 'flex',
                          flexWrap: 'wrap',
                          alignItems: 'center',
                          gap: 8
                        }}
                      >
                        <span className="agent-muted" style={{ fontSize: 11.5 }}>
                          #{item.rowIndex}
                        </span>
                        <strong style={{ fontSize: 13.5 }}>{item.payload.title || '（空标题）'}</strong>
                        <span
                          style={{
                            fontSize: 11,
                            padding: '1px 6px',
                            borderRadius: 4,
                            background: 'rgba(128,128,128,0.16)'
                          }}
                        >
                          {formatKindLabel(item.payload.kind)}
                        </span>
                        <span
                          style={{
                            fontSize: 11,
                            padding: '1px 6px',
                            borderRadius: 4,
                            background:
                              item.category === 'new'
                                ? 'rgba(56, 189, 120, 0.18)'
                                : item.category === 'conflict'
                                  ? 'rgba(245, 158, 11, 0.18)'
                                  : item.category === 'ambiguous'
                                    ? 'rgba(168, 85, 247, 0.18)'
                                    : 'rgba(239, 68, 68, 0.18)'
                          }}
                        >
                          {CATEGORY_LABELS[item.category]}
                        </span>
                        {item.payload.status && (
                          <span className="agent-muted" style={{ fontSize: 12 }}>
                            状态：{item.payload.status}
                          </span>
                        )}
                        {item.payload.progress != null && (
                          <span className="agent-muted" style={{ fontSize: 12 }}>
                            进度：{item.payload.progress}
                          </span>
                        )}
                        {item.payload.score != null && (
                          <span className="agent-muted" style={{ fontSize: 12 }}>
                            评分：{item.payload.score}
                          </span>
                        )}
                        {item.payload.externalId && (
                          <span
                            style={{
                              fontSize: 11,
                              padding: '1px 6px',
                              borderRadius: 4,
                              background: 'rgba(56, 189, 120, 0.16)',
                              color: 'var(--text-primary)'
                            }}
                          >
                            Bangumi #{item.payload.externalId}
                          </span>
                        )}
                        {item.payload.originalTitle && (
                          <span className="agent-muted" style={{ fontSize: 12 }}>
                            原名：{item.payload.originalTitle}
                          </span>
                        )}
                        {item.payload.tags && item.payload.tags.length > 0 && (
                          <span className="agent-muted" style={{ fontSize: 12 }}>
                            标签：{item.payload.tags.join(' / ')}
                          </span>
                        )}
                        {item.payload.notes && (
                          <span className="agent-muted" style={{ fontSize: 12 }}>
                            含备注
                          </span>
                        )}
                      </div>

                      {item.diff && (
                        <div
                          className="agent-muted"
                          style={{ fontSize: 12, marginTop: 4, lineHeight: 1.5 }}
                        >
                          命中库内：《{item.diff.existingTitle || item.payload.title}》
                          {item.matchReason ? `（${item.matchReason}）` : ''}
                          {' · '}
                          状态 {item.diff.existingStatus || '未设'} →{' '}
                          {item.diff.importStatus || '保持'}
                          {' · '}
                          进度 {item.diff.existingProgress ?? 0} →{' '}
                          {item.diff.importProgress ?? '保持'}
                          {' · '}
                          评分{' '}
                          {item.diff.existingRating != null
                            ? (item.diff.existingRating / 10).toFixed(1).replace(/\.0$/, '')
                            : '无'}{' '}
                          → {item.diff.importScore != null ? item.diff.importScore : '保持'}
                        </div>
                      )}

                      {item.edgeReason && (
                        <div style={{ fontSize: 12, marginTop: 4, color: '#f59e0b' }}>
                          提示：{item.edgeReason}
                        </div>
                      )}
                    </div>
                  </div>
                )
              })}
            </div>
          )}
        </div>

        {/* 分页 + 底部执行栏 */}
        <div
          style={{
            display: 'flex',
            flexWrap: 'wrap',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 10,
            padding: '12px 18px',
            borderTop: '1px solid var(--border-subtle, rgba(255,255,255,0.08))'
          }}
        >
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 12 }}>
            <button
              type="button"
              className="agent-mini-btn"
              disabled={offset === 0 || loading}
              onClick={() => setOffset((o) => Math.max(0, o - PAGE_SIZE))}
            >
              上一页
            </button>
            <span className="agent-muted">
              第 {currentPage} / {totalPages} 页（当前筛选共 {totalFiltered} 条）
            </span>
            <button
              type="button"
              className="agent-mini-btn"
              disabled={offset + PAGE_SIZE >= totalFiltered || loading}
              onClick={() => setOffset((o) => o + PAGE_SIZE)}
            >
              下一页
            </button>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            {ready && (
              <button
                type="button"
                className="btn-primary agent-btn-sm"
                disabled={busyAction !== null || selectedRows.size === 0}
                onClick={handleCommit}
              >
                {busyAction === 'commit'
                  ? '正在本地事务落库…'
                  : `确认本地落库（已选 ${selectedRows.size} 条）`}
              </button>
            )}

            {committed && canRehydrateBound && (
              <button
                type="button"
                className="btn-primary agent-btn-sm"
                disabled={busyAction !== null}
                onClick={handleRehydrateBound}
              >
                {busyAction === 'rehydrate'
                  ? '正在拉取缺失资料与封面…'
                  : boundCount > 0
                    ? `补全已绑定资料与封面（${boundCount} 部）`
                    : '补全已绑定资料与封面'}
              </button>
            )}

            {committed && job.canStartVerify && (
              <button
                type="button"
                className={canRehydrateBound ? 'agent-mini-btn' : 'btn-primary agent-btn-sm'}
                disabled={busyAction !== null}
                onClick={handleStartVerify}
              >
                {busyAction === 'verify'
                  ? '正在启动核实…'
                  : unboundCount > 0
                    ? `核实未绑定条目（${unboundCount} 部）`
                    : '一键核实 Bangumi'}
              </button>
            )}

            {committed && job.canRevert && (
              <button
                type="button"
                className="agent-mini-btn is-danger"
                disabled={busyAction !== null}
                onClick={handleRevert}
              >
                {busyAction === 'revert' ? '正在整批撤销…' : '整批撤销'}
              </button>
            )}

            <button type="button" className="agent-mini-btn" onClick={onClose}>
              关闭
            </button>
          </div>
        </div>
      </div>
    </div>
  )
}
