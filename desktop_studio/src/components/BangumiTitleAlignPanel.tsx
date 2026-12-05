import React, { useEffect, useMemo } from 'react'
import { formatCarrierLabel } from '../api'
import { LoadingSpinner } from './LoadingIndicator'
import { useStudioDialog } from './StudioDialog'
import {
  TITLE_ALIGN_PAGE_SIZE,
  isTitleAlignRowActionable,
  resolveTitleAlignTargetTitle,
  titleAlignItemKey,
  type TitleAlignDiffFilter,
  type TitleAlignKindFilter
} from '../hooks/titleAlignLogic'
import type { TitleAlignTaskController } from '../hooks/useTitleAlignTask'
import type { MediaCarrier, TitleAlignBatchSummary, TitleAlignPreviewRow } from '../types'

interface BangumiTitleAlignPanelProps {
  controller: TitleAlignTaskController
  busy: boolean
  onBusy: (msg: string | null) => void
  onMinimizeToBackground: () => void
}

export const BangumiTitleAlignPanel: React.FC<BangumiTitleAlignPanelProps> = ({
  controller,
  busy,
  onBusy,
  onMinimizeToBackground
}) => {
  const dialog = useStudioDialog()
  const {
    kindFilter,
    candidateList,
    loadingCandidates,
    latestRevertibleBatch,
    previewRows,
    scanStatus,
    scanProgress,
    pausePending,
    fallbackToOriginal,
    fillEmptyOriginal,
    diffFilter,
    searchText,
    selectedKeys,
    visibleLimit,
    applying,
    reverting,
    notice,
    error,
    counts,
    remainingCount,
    ensureLoaded,
    changeKindFilter,
    startFullScan,
    resumeScan,
    retryFailed,
    pauseScan,
    clearResults,
    setFallbackToOriginal,
    setFillEmptyOriginal,
    setDiffFilter,
    setSearchText,
    setVisibleLimit,
    toggleRow,
    selectRows,
    skipUserEdited,
    applySelected,
    revertBatch,
    clearNotice,
    clearError
  } = controller

  useEffect(() => {
    void ensureLoaded()
  }, [ensureLoaded])

  const scanning = scanStatus === 'scanning'

  const filteredRows = useMemo(() => {
    const q = searchText.trim().toLowerCase()
    return previewRows.filter((r) => {
      const matchTab =
        diffFilter === 'actionable'
          ? isTitleAlignRowActionable(r, fallbackToOriginal)
          : diffFilter === 'failed'
            ? r.status === 'failed'
            : r.status === 'ok' && r.diffKind === diffFilter
      if (!matchTab) return false
      if (!q) return true
      const target = resolveTitleAlignTargetTitle(r, fallbackToOriginal) ?? ''
      return (
        r.currentTitle.toLowerCase().includes(q) ||
        target.toLowerCase().includes(q) ||
        (r.remoteOriginalTitle ?? '').toLowerCase().includes(q) ||
        String(r.bangumiId).includes(q)
      )
    })
  }, [previewRows, diffFilter, searchText, fallbackToOriginal])

  const selectedActionableRows = useMemo(
    () =>
      previewRows.filter(
        (r) =>
          isTitleAlignRowActionable(r, fallbackToOriginal) &&
          Boolean(selectedKeys[titleAlignItemKey(r.kind, r.workId)])
      ),
    [previewRows, fallbackToOriginal, selectedKeys]
  )

  const handleApply = async () => {
    if (selectedActionableRows.length === 0) return
    const ok = await dialog.confirm({
      title: '确认批量更新标题',
      message: `确定将已勾选的 ${selectedActionableRows.length} 部作品标题更新为 Bangumi 对应标题吗？`,
      detail: '确认后将整批写入本地藏品库，且随时可在顶部一键完整撤销。',
      confirmText: `确认更新 (${selectedActionableRows.length})`
    })
    if (!ok) return

    onBusy(`正在批量更新 ${selectedActionableRows.length} 部作品标题...`)
    try {
      await applySelected()
    } finally {
      onBusy(null)
    }
  }

  const handleRevertBatch = async (batch: TitleAlignBatchSummary) => {
    const ok = await dialog.confirm({
      title: '撤销上次批量标题对齐',
      message: `确定要将上次对齐的 ${batch.appliedCount} 部作品恢复为修改前的原标题吗？`,
      detail: '若部分作品在批量修改后又被手动编辑过，系统会自动保护并提示冲突，不会覆盖新改动。',
      confirmText: '确认撤销',
      tone: 'danger'
    })
    if (!ok) return

    onBusy('正在整批撤销标题对齐...')
    try {
      await revertBatch(batch.id)
    } finally {
      onBusy(null)
    }
  }

  const disabledAll = busy || scanning || applying || reverting

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      <div style={{ fontSize: '0.9231rem', color: 'var(--text-secondary)', lineHeight: 1.6 }}>
        仅对在库且已绑定 Bangumi 的作品批量拉取中文译名并对比差异，未绑定作品自动跳过。支持后台继续拉取与暂停续扫，确认后整批写入并支持随时一键完整撤销。
      </div>

      {(error || notice) && (
        <div
          style={{
            padding: '8px 12px',
            borderRadius: 'var(--radius-sm)',
            border: `1px solid ${error ? 'rgba(181, 61, 47, 0.32)' : 'var(--border-subtle)'}`,
            background: error ? 'rgba(181, 61, 47, 0.1)' : 'var(--accent-soft)',
            color: error ? 'var(--danger)' : 'var(--accent)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 10,
            fontSize: '0.9231rem'
          }}
        >
          <span>{error || notice}</span>
          <button
            type="button"
            className="btn btn-ghost"
            style={{ padding: '0 6px', minHeight: 22 }}
            onClick={() => (error ? clearError() : clearNotice())}
            title="关闭提示"
          >
            ×
          </button>
        </div>
      )}

      {latestRevertibleBatch && (
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 10,
            flexWrap: 'wrap',
            padding: '8px 12px',
            borderRadius: 'var(--radius-sm)',
            border: '1px solid var(--border-strong)',
            background: 'var(--bg-surface)'
          }}
        >
          <span style={{ fontSize: '0.9231rem' }}>
            上次批量对齐了 <strong>{latestRevertibleBatch.appliedCount}</strong> 部作品标题（
            {latestRevertibleBatch.createdAt.slice(0, 16).replace('T', ' ')}）
          </span>
          <button
            type="button"
            className="btn"
            style={{ color: 'var(--danger)' }}
            disabled={disabledAll}
            onClick={() => void handleRevertBatch(latestRevertibleBatch)}
          >
            撤销上次修改
          </button>
        </div>
      )}

      {/* 范围与扫描控制 */}
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          gap: 10,
          flexWrap: 'wrap',
          padding: '10px 12px',
          borderRadius: 'var(--radius-sm)',
          border: '1px solid var(--border-subtle)',
          background: 'var(--bg-surface)'
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
          <div className="segmented-group">
            {(
              [
                ['anime', '动画'],
                ['book', '书籍'],
                ['game', '游戏'],
                ['all', '全部已绑定']
              ] as const
            ).map(([k, label]) => (
              <button
                key={k}
                type="button"
                className={`segmented-btn ${kindFilter === k ? 'active' : ''}`}
                disabled={disabledAll}
                onClick={() => void changeKindFilter(k as TitleAlignKindFilter)}
              >
                {label}
              </button>
            ))}
          </div>

          {loadingCandidates ? (
            <span
              style={{
                display: 'inline-flex',
                alignItems: 'center',
                gap: 6,
                fontSize: '0.8846rem',
                color: 'var(--text-muted)'
              }}
            >
              <LoadingSpinner size="sm" />
              正在统计范围...
            </span>
          ) : candidateList ? (
            <span style={{ fontSize: '0.8846rem', color: 'var(--text-secondary)' }}>
              已绑定 <strong>{candidateList.boundCount}</strong> 部 · 已跳过未绑定{' '}
              <strong>{candidateList.skippedUnboundCount}</strong> 部
            </span>
          ) : null}
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
          {scanning ? (
            <>
              <button
                type="button"
                className="btn"
                onClick={onMinimizeToBackground}
                title="收起弹窗，标题对齐将在后台继续拉取，可随时从顶栏回来查看"
              >
                后台运行
              </button>
              <button
                type="button"
                className="btn"
                style={{ color: 'var(--danger)' }}
                disabled={pausePending}
                onClick={pauseScan}
              >
                {pausePending
                  ? `正在暂停 (${scanProgress.done}/${scanProgress.total})...`
                  : `暂停扫描 (${scanProgress.done}/${scanProgress.total})`}
              </button>
            </>
          ) : scanStatus === 'stopped' && remainingCount > 0 ? (
            <>
              <button
                type="button"
                className="btn btn-primary"
                disabled={busy || applying || reverting || loadingCandidates}
                onClick={() => void resumeScan()}
              >
                继续拉取剩余 ({remainingCount})
              </button>
              <button
                type="button"
                className="btn"
                disabled={busy || applying || reverting || loadingCandidates}
                onClick={() => void startFullScan()}
              >
                重新全量对比
              </button>
            </>
          ) : (
            <button
              type="button"
              className="btn btn-primary"
              disabled={
                busy ||
                applying ||
                reverting ||
                loadingCandidates ||
                (candidateList?.boundCount ?? 0) === 0
              }
              onClick={() => void startFullScan()}
            >
              {previewRows.length > 0 ? '重新拉取对比' : '开始拉取对比'}
            </button>
          )}

          {!scanning && counts.failed > 0 && (
            <button
              type="button"
              className="btn"
              disabled={busy || applying || reverting}
              onClick={() => void retryFailed()}
            >
              仅重试失败项 ({counts.failed})
            </button>
          )}

          {!scanning && previewRows.length > 0 && (
            <button
              type="button"
              className="btn"
              disabled={busy || applying || reverting}
              onClick={clearResults}
            >
              清空本次结果
            </button>
          )}
        </div>
      </div>

      {/* 策略开关 */}
      <div style={{ display: 'flex', gap: 16, flexWrap: 'wrap', fontSize: '0.8846rem' }}>
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, cursor: 'pointer' }}>
          <input
            type="checkbox"
            checked={fallbackToOriginal}
            disabled={disabledAll}
            onChange={(e) => setFallbackToOriginal(e.target.checked)}
          />
          <span>Bangumi 无中文译名时改用原名（默认跳过，避免覆盖本地中文标题）</span>
        </label>
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, cursor: 'pointer' }}>
          <input
            type="checkbox"
            checked={fillEmptyOriginal}
            disabled={disabledAll}
            onChange={(e) => setFillEmptyOriginal(e.target.checked)}
          />
          <span>顺带补全空白原名（仅填空值，绝不覆盖已有原名）</span>
        </label>
      </div>

      {/* 扫描进度条与状态提示 */}
      {(scanning || scanProgress.total > 0) && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
          <div
            style={{
              height: 6,
              borderRadius: 999,
              background: 'var(--bg-canvas)',
              overflow: 'hidden'
            }}
          >
            <div
              style={{
                width: `${
                  scanProgress.total > 0
                    ? Math.min(100, Math.round((scanProgress.done / scanProgress.total) * 100))
                    : 0
                }%`,
                height: '100%',
                background: 'var(--accent)',
                transition: 'width 160ms ease'
              }}
            />
          </div>
          {scanning ? (
            <div style={{ fontSize: '0.8462rem', color: 'var(--text-muted)' }}>
              正在拉取对比（{scanProgress.done} / {scanProgress.total}）· 可随时点击「后台运行」或切换其他页面，进度不会中断
            </div>
          ) : scanStatus === 'stopped' && remainingCount > 0 ? (
            <div style={{ fontSize: '0.8462rem', color: 'var(--text-muted)' }}>
              已暂停（已对比 {previewRows.length} / {candidateList?.boundCount ?? scanProgress.total}，剩余 {remainingCount} 部未拉取）· 点击「继续拉取剩余」可接着完成
            </div>
          ) : null}
        </div>
      )}

      {/* 结果过滤与勾选工具栏 */}
      {previewRows.length > 0 && (
        <>
          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: 8,
              flexWrap: 'wrap'
            }}
          >
            <div className="segmented-group" style={{ flexWrap: 'wrap' }}>
              {(
                [
                  ['actionable', `可修改差异 (${counts.actionable})`],
                  ['title_changed', `译名差异 (${counts.titleChanged})`],
                  ['punctuation_only', `仅标点空格 (${counts.punctOnly})`],
                  ['failed', `拉取失败 (${counts.failed})`],
                  ['missing_cn', `无中文译名 (${counts.missingCn})`],
                  ['same', `已一致 (${counts.same})`]
                ] as const
              ).map(([k, lbl]) => (
                <button
                  key={k}
                  type="button"
                  className={`segmented-btn ${diffFilter === k ? 'active' : ''}`}
                  onClick={() => {
                    setDiffFilter(k as TitleAlignDiffFilter)
                    setVisibleLimit(TITLE_ALIGN_PAGE_SIZE)
                  }}
                >
                  {lbl}
                </button>
              ))}
            </div>

            <input
              type="text"
              className="input-field"
              placeholder="按标题、原名或 Bangumi 编号过滤..."
              value={searchText}
              onChange={(e) => {
                setSearchText(e.target.value)
                setVisibleLimit(TITLE_ALIGN_PAGE_SIZE)
              }}
              style={{ width: 220, fontSize: '0.8846rem' }}
            />
          </div>

          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: 8,
              flexWrap: 'wrap'
            }}
          >
            <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
              <button
                type="button"
                className="btn"
                style={{ fontSize: '0.8462rem', padding: '4px 10px' }}
                disabled={disabledAll}
                onClick={() => selectRows(filteredRows, true)}
              >
                全选当前筛选
              </button>
              <button
                type="button"
                className="btn"
                style={{ fontSize: '0.8462rem', padding: '4px 10px' }}
                disabled={disabledAll}
                onClick={() => selectRows(filteredRows, false)}
              >
                取消全选当前
              </button>
              <button
                type="button"
                className="btn"
                style={{ fontSize: '0.8462rem', padding: '4px 10px' }}
                disabled={disabledAll}
                onClick={skipUserEdited}
              >
                跳过手动改过的标题
              </button>
            </div>

            <button
              type="button"
              className="btn btn-primary"
              disabled={disabledAll || selectedActionableRows.length === 0}
              onClick={() => void handleApply()}
            >
              确认批量更新标题 ({selectedActionableRows.length})
            </button>
          </div>

          {filteredRows.length === 0 ? (
            <div className="empty-state" style={{ padding: 36 }}>
              当前筛选分组下暂无匹配作品。
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
              {filteredRows.slice(0, visibleLimit).map((row: TitleAlignPreviewRow) => {
                const k = titleAlignItemKey(row.kind, row.workId)
                const actionable = isTitleAlignRowActionable(row, fallbackToOriginal)
                const targetTitle = resolveTitleAlignTargetTitle(row, fallbackToOriginal)
                const checked = actionable && Boolean(selectedKeys[k])
                return (
                  <div
                    key={k}
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      gap: 10,
                      padding: '8px 10px',
                      borderRadius: 'var(--radius-sm)',
                      border: `1px solid ${checked ? 'var(--accent)' : 'var(--border-subtle)'}`,
                      background: 'var(--bg-surface)'
                    }}
                  >
                    <input
                      type="checkbox"
                      checked={checked}
                      disabled={!actionable || disabledAll}
                      onChange={() => toggleRow(row)}
                    />
                    <span className={`badge badge-carrier-${row.kind}`}>
                      {formatCarrierLabel(row.kind as MediaCarrier)}
                    </span>
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div
                        style={{
                          display: 'flex',
                          alignItems: 'center',
                          gap: 6,
                          flexWrap: 'wrap',
                          fontSize: '0.9615rem'
                        }}
                      >
                        <span style={{ fontWeight: 600 }}>{row.currentTitle}</span>
                        {targetTitle && targetTitle !== row.currentTitle.trim() && (
                          <>
                            <span style={{ color: 'var(--text-muted)' }}>→</span>
                            <span style={{ fontWeight: 700, color: 'var(--accent)' }}>
                              {targetTitle}
                            </span>
                          </>
                        )}
                      </div>
                      <div style={{ fontSize: '0.8462rem', color: 'var(--text-muted)', marginTop: 2 }}>
                        Bangumi #{row.bangumiId}
                        {fillEmptyOriginal && row.canFillOriginalTitle && row.remoteOriginalTitle
                          ? ` · 将补全原名：${row.remoteOriginalTitle}`
                          : row.remoteOriginalTitle
                            ? ` · 原名：${row.remoteOriginalTitle}`
                            : ''}
                        {row.errorMessage ? ` · ${row.errorMessage}` : ''}
                      </div>
                    </div>
                    <div style={{ display: 'flex', gap: 6, flexShrink: 0 }}>
                      {row.titleIsUserEdited && (
                        <span
                          className="badge"
                          style={{
                            background: 'var(--badge-amber-bg)',
                            color: 'var(--badge-amber-fg)',
                            borderColor: 'var(--badge-amber-border)'
                          }}
                        >
                          曾手动修改
                        </span>
                      )}
                      <span className="badge">
                        {row.status === 'failed'
                          ? '拉取失败'
                          : row.diffKind === 'punctuation_only'
                            ? '标点/空格差异'
                            : row.diffKind === 'title_changed'
                              ? '译名差异'
                              : row.diffKind === 'missing_cn'
                                ? '无中文译名'
                                : '已一致'}
                      </span>
                    </div>
                  </div>
                )
              })}

              {visibleLimit < filteredRows.length && (
                <div style={{ display: 'flex', justifyContent: 'center', gap: 8, padding: '8px 0' }}>
                  <button
                    type="button"
                    className="btn"
                    onClick={() => setVisibleLimit((v) => v + TITLE_ALIGN_PAGE_SIZE)}
                  >
                    加载更多 ({Math.min(visibleLimit, filteredRows.length)} / {filteredRows.length})
                  </button>
                  <button
                    type="button"
                    className="btn"
                    onClick={() => setVisibleLimit(filteredRows.length)}
                  >
                    显示全部
                  </button>
                </div>
              )}
            </div>
          )}
        </>
      )}
    </div>
  )
}
