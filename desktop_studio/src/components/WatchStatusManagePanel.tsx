import React, { useMemo, useState } from 'react'
import { studioApi } from '../api'
import {
  PRESET_SWATCH_COLORS,
  argbIntToHex,
  buildColorPillStyle,
  hexToArgbInt,
  notifyTaxonomyChanged
} from '../utils/taxonomy'
import { useStudioDialog } from './StudioDialog'
import { StudioSelect } from './StudioSelect'
import type { WatchStatusItem } from '../types'

interface WatchStatusManagePanelProps {
  statuses: WatchStatusItem[]
  busy: boolean
  onBusy: (msg: string | null) => void
  onNotice: (msg: string) => void
  onError: (msg: string) => void
  onRefresh: () => Promise<void>
}

interface ColorPickerRowProps {
  hex: string
  onChangeHex: (hex: string) => void
  disabled?: boolean
}

const ColorPickerRow: React.FC<ColorPickerRowProps> = ({ hex, onChangeHex, disabled }) => {
  const safeHex = /^#[0-9a-fA-F]{6}$/.test(hex) ? hex : '#2f6fed'
  return (
    <div style={{ display: 'inline-flex', alignItems: 'center', gap: 5, flexWrap: 'wrap' }}>
      {PRESET_SWATCH_COLORS.map((swatch) => {
        const active = swatch.toLowerCase() === safeHex.toLowerCase()
        return (
          <button
            key={swatch}
            type="button"
            disabled={disabled}
            title={`选择颜色 ${swatch}`}
            aria-label={`选择颜色 ${swatch}`}
            onClick={() => onChangeHex(swatch)}
            style={{
              width: 18,
              height: 18,
              borderRadius: '999px',
              background: swatch,
              border: active ? '2px solid var(--text-primary)' : '1px solid rgba(0, 0, 0, 0.2)',
              cursor: 'pointer',
              padding: 0
            }}
          />
        )
      })}
      <input
        type="color"
        value={safeHex}
        disabled={disabled}
        onChange={(e) => onChangeHex(e.target.value)}
        title="自定义取色器"
        aria-label="自定义取色器"
        style={{
          width: 26,
          height: 24,
          padding: 0,
          border: '1px solid var(--border-subtle)',
          borderRadius: 'var(--radius-sm)',
          background: 'transparent',
          cursor: 'pointer'
        }}
      />
      <span className="mono" style={{ fontSize: '0.8077rem', color: 'var(--text-muted)' }}>
        {safeHex.toUpperCase()}
      </span>
    </div>
  )
}

export const WatchStatusManagePanel: React.FC<WatchStatusManagePanelProps> = ({
  statuses,
  busy,
  onBusy,
  onNotice,
  onError,
  onRefresh
}) => {
  const dialog = useStudioDialog()
  const [newName, setNewName] = useState('')
  const [newHex, setNewHex] = useState(PRESET_SWATCH_COLORS[0])

  const [editingId, setEditingId] = useState<number | null>(null)
  const [editingName, setEditingName] = useState('')
  const [editingHex, setEditingHex] = useState(PRESET_SWATCH_COLORS[0])

  const [deletingId, setDeletingId] = useState<number | null>(null)
  const [replacementId, setReplacementId] = useState<string>('')

  const orderedStatuses = useMemo(
    () =>
      [...statuses].sort((a, b) =>
        a.sortOrder !== b.sortOrder ? a.sortOrder - b.sortOrder : a.id - b.id
      ),
    [statuses]
  )

  const handleCreate = async () => {
    const clean = newName.trim()
    if (!clean) return
    const argb = hexToArgbInt(newHex) ?? 4281298925
    onBusy(`正在添加状态「${clean}」...`)
    onError('')
    try {
      await studioApi.saveWatchStatus({ name: clean, color: argb })
      setNewName('')
      await onRefresh()
      notifyTaxonomyChanged()
      onNotice(`已添加状态「${clean}」`)
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err))
    } finally {
      onBusy(null)
    }
  }

  const handleSaveEdit = async (item: WatchStatusItem) => {
    const clean = editingName.trim()
    if (!clean) return
    const argb = hexToArgbInt(editingHex) ?? item.color
    onBusy(`正在保存状态「${clean}」...`)
    onError('')
    try {
      await studioApi.saveWatchStatus({ id: item.id, name: clean, color: argb })
      setEditingId(null)
      await onRefresh()
      notifyTaxonomyChanged()
      onNotice(
        clean !== item.name
          ? `已将状态「${item.name}」更新为「${clean}」，并同步更新相关作品`
          : `已更新状态「${clean}」的颜色`
      )
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err))
    } finally {
      onBusy(null)
    }
  }

  const handleMove = async (index: number, delta: -1 | 1) => {
    const targetIdx = index + delta
    if (targetIdx < 0 || targetIdx >= orderedStatuses.length) return
    const next = [...orderedStatuses]
    const [moved] = next.splice(index, 1)
    next.splice(targetIdx, 0, moved)
    onBusy('正在调整状态顺序...')
    onError('')
    try {
      await studioApi.reorderWatchStatuses(next.map((s) => s.id))
      await onRefresh()
      notifyTaxonomyChanged()
      onNotice('已更新状态显示顺序')
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err))
    } finally {
      onBusy(null)
    }
  }

  const handleDeleteZeroUsage = async (item: WatchStatusItem) => {
    const ok = await dialog.confirm({
      title: '删除自定义状态',
      message: `确定删除状态「${item.name}」吗？`,
      detail: '当前没有在库作品使用此状态，删除后不会影响作品记录。',
      confirmText: '确认删除',
      tone: 'danger'
    })
    if (!ok) return
    onBusy(`正在删除状态「${item.name}」...`)
    onError('')
    try {
      await studioApi.deleteWatchStatus(item.id, null)
      if (deletingId === item.id) setDeletingId(null)
      if (editingId === item.id) setEditingId(null)
      await onRefresh()
      notifyTaxonomyChanged()
      onNotice(`已删除状态「${item.name}」`)
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err))
    } finally {
      onBusy(null)
    }
  }

  const handleConfirmMigrateDelete = async (item: WatchStatusItem) => {
    const repId = Number(replacementId)
    if (!Number.isFinite(repId) || repId <= 0 || repId === item.id) {
      onError('请先选择迁移的目标状态')
      return
    }
    const target = orderedStatuses.find((s) => s.id === repId)
    onBusy(`正在将作品迁移到「${target?.name ?? ''}」并删除「${item.name}」...`)
    onError('')
    try {
      const migrated = await studioApi.deleteWatchStatus(item.id, repId)
      setDeletingId(null)
      setReplacementId('')
      await onRefresh()
      notifyTaxonomyChanged()
      onNotice(
        `已删除状态「${item.name}」${migrated > 0 ? `，并将 ${migrated} 部作品迁移到「${target?.name ?? ''}」` : ''}`
      )
    } catch (err) {
      onError(err instanceof Error ? err.message : String(err))
    } finally {
      onBusy(null)
    }
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      <div
        style={{
          padding: '10px 12px',
          borderRadius: 'var(--radius-sm)',
          border: '1px solid var(--border-subtle)',
          background: 'var(--bg-surface)',
          display: 'flex',
          flexDirection: 'column',
          gap: 8
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
          <input
            className="input-field"
            style={{ width: 200, padding: '5px 10px', fontSize: '0.9615rem' }}
            value={newName}
            maxLength={24}
            onChange={(e) => setNewName(e.target.value)}
            placeholder="新增状态名称（如：二刷、收藏）"
            onKeyDown={(e) => {
              if (e.key === 'Enter' && newName.trim() && !busy) {
                void handleCreate()
              }
            }}
          />
          <button
            className="btn btn-primary"
            disabled={busy || !newName.trim()}
            onClick={() => void handleCreate()}
          >
            添加状态
          </button>
          <span style={{ fontSize: '0.8462rem', color: 'var(--text-muted)' }}>
            作用于动画与书籍；支持云端备份与手机端双向同步
          </span>
        </div>
        <ColorPickerRow hex={newHex} onChangeHex={setNewHex} disabled={busy} />
      </div>

      {orderedStatuses.length === 0 ? (
        <div className="empty-state" style={{ padding: 48 }}>
          暂无自定义状态记录。
        </div>
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
          {orderedStatuses.map((st, idx) => {
            const hex = argbIntToHex(st.color) ?? '#2f6fed'
            const isEditing = editingId === st.id
            const isDeleting = deletingId === st.id
            const pillStyle = buildColorPillStyle(st.color)
            const repOptions = orderedStatuses.filter((o) => o.id !== st.id)
            return (
              <div
                key={st.id}
                style={{
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 8,
                  padding: '8px 10px',
                  borderRadius: 'var(--radius-sm)',
                  border: `1px solid ${isEditing || isDeleting ? 'var(--accent)' : 'var(--border-subtle)'}`,
                  background: 'var(--bg-surface)'
                }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                  <span className="badge mono" style={{ minWidth: 46, textAlign: 'center' }}>
                    {st.usageCount} 部
                  </span>
                  <span
                    className="badge"
                    style={{
                      display: 'inline-flex',
                      alignItems: 'center',
                      gap: 6,
                      fontWeight: 600,
                      fontSize: '0.9231rem',
                      ...(pillStyle ?? {})
                    }}
                  >
                    <span
                      style={{
                        width: 8,
                        height: 8,
                        borderRadius: '999px',
                        background: hex,
                        display: 'inline-block'
                      }}
                    />
                    {st.name}
                  </span>

                  <div style={{ display: 'inline-flex', alignItems: 'center', gap: 5, marginLeft: 'auto' }}>
                    <button
                      className="btn"
                      style={{ padding: '3px 8px', fontSize: '0.8462rem' }}
                      disabled={busy || idx === 0}
                      onClick={() => void handleMove(idx, -1)}
                    >
                      上移
                    </button>
                    <button
                      className="btn"
                      style={{ padding: '3px 8px', fontSize: '0.8462rem' }}
                      disabled={busy || idx === orderedStatuses.length - 1}
                      onClick={() => void handleMove(idx, 1)}
                    >
                      下移
                    </button>
                    <button
                      className={`btn ${isEditing ? 'btn-primary' : ''}`}
                      style={{ padding: '3px 8px', fontSize: '0.8462rem' }}
                      disabled={busy}
                      onClick={() => {
                        if (isEditing) {
                          setEditingId(null)
                        } else {
                          setEditingId(st.id)
                          setEditingName(st.name)
                          setEditingHex(hex)
                          setDeletingId(null)
                        }
                      }}
                    >
                      {isEditing ? '收起' : '编辑'}
                    </button>
                    <button
                      className="btn"
                      style={{ padding: '3px 8px', fontSize: '0.8462rem', color: 'var(--danger)' }}
                      disabled={busy || orderedStatuses.length <= 1}
                      title={orderedStatuses.length <= 1 ? '至少需要保留 1 个状态' : '删除状态'}
                      onClick={() => {
                        if (st.usageCount === 0) {
                          void handleDeleteZeroUsage(st)
                        } else if (isDeleting) {
                          setDeletingId(null)
                        } else {
                          setDeletingId(st.id)
                          setReplacementId(repOptions[0] ? String(repOptions[0].id) : '')
                          setEditingId(null)
                        }
                      }}
                    >
                      {isDeleting ? '取消删除' : '删除'}
                    </button>
                  </div>
                </div>

                {isEditing && (
                  <div
                    style={{
                      display: 'flex',
                      flexDirection: 'column',
                      gap: 8,
                      paddingTop: 6,
                      borderTop: '1px dashed var(--border-subtle)'
                    }}
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                      <input
                        className="inline-input"
                        style={{ width: 180, height: 28, fontSize: '0.9615rem', fontWeight: 600 }}
                        value={editingName}
                        maxLength={24}
                        onChange={(e) => setEditingName(e.target.value)}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter' && editingName.trim() && !busy) {
                            void handleSaveEdit(st)
                          }
                          if (e.key === 'Escape') setEditingId(null)
                        }}
                      />
                      <button
                        className="btn btn-primary"
                        style={{ padding: '3px 10px', fontSize: '0.8846rem' }}
                        disabled={busy || !editingName.trim()}
                        onClick={() => void handleSaveEdit(st)}
                      >
                        保存修改
                      </button>
                      <button
                        className="btn"
                        style={{ padding: '3px 10px', fontSize: '0.8846rem' }}
                        onClick={() => setEditingId(null)}
                      >
                        取消
                      </button>
                    </div>
                    <ColorPickerRow hex={editingHex} onChangeHex={setEditingHex} disabled={busy} />
                  </div>
                )}

                {isDeleting && (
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
                    <span style={{ fontSize: '0.8846rem', color: 'var(--text-secondary)' }}>
                      该状态正被 {st.usageCount} 部作品使用，删除前需将作品迁移到：
                    </span>
                    <StudioSelect
                      className="studio-select-inline"
                      value={replacementId}
                      onChange={setReplacementId}
                      ariaLabel="选择迁移的目标状态"
                      minMenuWidth={150}
                      maxMenuWidth={220}
                      options={repOptions.map((o) => ({
                        value: String(o.id),
                        label: o.name,
                        dotColor: argbIntToHex(o.color) ?? undefined
                      }))}
                    />
                    <button
                      className="btn btn-primary"
                      style={{ padding: '3px 10px', fontSize: '0.8846rem', background: 'var(--danger)', borderColor: 'var(--danger)' }}
                      disabled={busy || !replacementId}
                      onClick={() => void handleConfirmMigrateDelete(st)}
                    >
                      迁移并删除
                    </button>
                  </div>
                )}
              </div>
            )
          })}
        </div>
      )}
    </div>
  )
}
