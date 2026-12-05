import React, { useEffect, useState } from 'react'
import type { AgentPersonaMode, AgentPolicyConfig, AgentStarterPrompt } from '../../types'
import { MAX_STARTER_PROMPTS_PER_MODE, resolveStarterPrompts } from './starterPrompts'

interface AgentStarterPromptEditorProps {
  policy: AgentPolicyConfig
  onSaveStarterPrompts: (
    mode: AgentPersonaMode,
    items: AgentStarterPrompt[] | null,
    toastMessage: string
  ) => Promise<boolean>
  onToast: (msg: string) => void
  initialMode?: AgentPersonaMode
}

export const AgentStarterPromptEditor: React.FC<AgentStarterPromptEditorProps> = ({
  policy,
  onSaveStarterPrompts,
  onToast,
  initialMode = 'assistant_roleplay'
}) => {
  const [activeMode, setActiveMode] = useState<AgentPersonaMode>(initialMode)
  const [editingIdx, setEditingIdx] = useState<number | null>(null)
  const [tag, setTag] = useState('')
  const [title, setTitle] = useState('')
  const [desc, setDesc] = useState('')
  const [prompt, setPrompt] = useState('')
  const [slash, setSlash] = useState('')
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    setActiveMode(initialMode)
    setEditingIdx(null)
    setTag('')
    setTitle('')
    setDesc('')
    setPrompt('')
    setSlash('')
  }, [initialMode])

  const { items, isCustom } = resolveStarterPrompts(activeMode, policy)

  const resetForm = () => {
    setEditingIdx(null)
    setTag('')
    setTitle('')
    setDesc('')
    setPrompt('')
    setSlash('')
  }

  const switchMode = (next: AgentPersonaMode) => {
    setActiveMode(next)
    resetForm()
  }

  const loadForEdit = (idx: number, item: AgentStarterPrompt) => {
    setEditingIdx(idx)
    setTag(item.tag)
    setTitle(item.title)
    setDesc(item.desc)
    setPrompt(item.prompt)
    setSlash(item.slash ?? '')
  }

  const persistList = async (nextItems: AgentStarterPrompt[] | null, msg: string) => {
    setSaving(true)
    try {
      return await onSaveStarterPrompts(activeMode, nextItems, msg)
    } finally {
      setSaving(false)
    }
  }

  const handleMove = async (idx: number, delta: -1 | 1) => {
    const target = idx + delta
    if (target < 0 || target >= items.length) return
    const next = [...items]
    const [moved] = next.splice(idx, 1)
    next.splice(target, 0, moved)
    await persistList(next, '已调整开场白顺序')
  }

  const handleDelete = async (idx: number) => {
    const next = items.filter((_, i) => i !== idx)
    const ok = await persistList(next, '已删除该开场白')
    if (ok && editingIdx === idx) resetForm()
  }

  const handleRestoreDefaults = async () => {
    const ok = await persistList(null, '已恢复该模式默认开场白')
    if (ok) resetForm()
  }

  const handleSubmit = async () => {
    const cleanTitle = title.trim()
    const cleanPrompt = prompt.trim()
    if (!cleanTitle) {
      onToast('请填写开场白标题')
      return
    }
    if (!cleanPrompt) {
      onToast('请填写点击后发送的对话内容')
      return
    }
    if (editingIdx === null && items.length >= MAX_STARTER_PROMPTS_PER_MODE) {
      onToast(`每个模式最多保留 ${MAX_STARTER_PROMPTS_PER_MODE} 条开场白`)
      return
    }
    const fallbackTag = activeMode === 'pure_roleplay' ? '日常' : '快捷'
    const cleanSlash =
      activeMode === 'assistant_roleplay' && slash.trim()
        ? slash.trim().startsWith('/')
          ? slash.trim()
          : `/${slash.trim()}`
        : null

    const entry: AgentStarterPrompt = {
      id:
        editingIdx !== null && items[editingIdx]
          ? items[editingIdx].id
          : `${activeMode === 'pure_roleplay' ? 'rp' : 'asst'}_${Date.now()}`,
      tag: tag.trim() || fallbackTag,
      title: cleanTitle,
      desc: desc.trim(),
      prompt: cleanPrompt,
      slash: cleanSlash
    }

    const next =
      editingIdx !== null
        ? items.map((it, idx) => (idx === editingIdx ? entry : it))
        : [...items, entry]

    const ok = await persistList(next, editingIdx !== null ? '已更新开场白' : '已添加开场白')
    if (ok) resetForm()
  }

  return (
    <div className="agent-persona-custom-box" style={{ marginTop: 12 }}>
      <div className="agent-rail-head">
        <div className="agent-section-label" style={{ margin: 0 }}>
          新对话开场白（区分助手卡与角色卡）
        </div>
        {isCustom && (
          <button
            type="button"
            className="agent-link-btn"
            disabled={saving}
            onClick={() => void handleRestoreDefaults()}
          >
            恢复默认
          </button>
        )}
      </div>

      <div className="agent-model-chips" style={{ marginTop: 8 }}>
        <button
          type="button"
          className={`agent-chip-btn ${activeMode === 'assistant_roleplay' ? 'is-active' : ''}`}
          onClick={() => switchMode('assistant_roleplay')}
        >
          助手卡 / 策展官（{resolveStarterPrompts('assistant_roleplay', policy).items.length}）
        </button>
        <button
          type="button"
          className={`agent-chip-btn ${activeMode === 'pure_roleplay' ? 'is-active' : ''}`}
          onClick={() => switchMode('pure_roleplay')}
        >
          纯扮演角色卡（{resolveStarterPrompts('pure_roleplay', policy).items.length}）
        </button>
      </div>

      <div className="agent-muted" style={{ fontSize: '0.8462rem', marginTop: 6 }}>
        {isCustom
          ? `当前使用自定义配置（共 ${items.length} 条，最多 ${MAX_STARTER_PROMPTS_PER_MODE} 条）`
          : `当前使用系统默认（共 ${items.length} 条），增删或调整顺序后将自动切换为你的自定义开场白`}
      </div>

      {items.length === 0 ? (
        <div className="agent-empty-hint" style={{ marginTop: 8 }}>
          当前模式暂无开场白，可在下方添加，或点击右上角「恢复默认」。
        </div>
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginTop: 8 }}>
          {items.map((item, idx) => (
            <div
              key={`${item.id}-${idx}`}
              className="agent-persona-card"
              style={{
                display: 'flex',
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 10,
                textAlign: 'left'
              }}
            >
              <div style={{ minWidth: 0, flex: 1 }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
                  <span className="agent-tag-pill">{item.tag}</span>
                  <strong>{item.title}</strong>
                  {item.slash && <span className="agent-muted">{item.slash}</span>}
                </div>
                <span style={{ display: 'block', marginTop: 2 }}>
                  {item.desc || item.prompt}
                </span>
              </div>
              <div style={{ display: 'flex', gap: 6, flexShrink: 0 }}>
                <button
                  type="button"
                  className="agent-link-btn"
                  disabled={saving || idx === 0}
                  onClick={() => void handleMove(idx, -1)}
                >
                  上移
                </button>
                <button
                  type="button"
                  className="agent-link-btn"
                  disabled={saving || idx === items.length - 1}
                  onClick={() => void handleMove(idx, 1)}
                >
                  下移
                </button>
                <button
                  type="button"
                  className="agent-link-btn"
                  disabled={saving}
                  onClick={() => loadForEdit(idx, item)}
                >
                  编辑
                </button>
                <button
                  type="button"
                  className="agent-link-btn is-danger"
                  disabled={saving}
                  onClick={() => void handleDelete(idx)}
                >
                  删除
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      <div className="agent-section-label" style={{ marginTop: 12 }}>
        {editingIdx !== null ? '编辑开场白' : '添加开场白'}
      </div>
      <div className="agent-form-grid">
        <label>
          <span>标签（2–4 字）</span>
          <input
            value={tag}
            onChange={(e) => setTag(e.target.value)}
            placeholder={activeMode === 'pure_roleplay' ? '例如：日常 / 吐槽' : '例如：体检 / 推荐'}
          />
        </label>
        <label>
          <span>卡片标题 *</span>
          <input
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            placeholder={
              activeMode === 'pure_roleplay'
                ? '例如：下班后一起发呆'
                : '例如：整理本月新入库动画'
            }
          />
        </label>
      </div>
      <div className="agent-form-grid">
        <label>
          <span>一句话说明（可选）</span>
          <input
            value={desc}
            onChange={(e) => setDesc(e.target.value)}
            placeholder="展示在标题下方的小字提示"
          />
        </label>
        {activeMode === 'assistant_roleplay' && (
          <label>
            <span>关联快捷指令（可选）</span>
            <input
              value={slash}
              onChange={(e) => setSlash(e.target.value)}
              placeholder="例如：/整理 或 /推番"
            />
          </label>
        )}
      </div>
      <textarea
        className="agent-textarea"
        rows={2}
        value={prompt}
        onChange={(e) => setPrompt(e.target.value)}
        placeholder="点击卡片后实际发送给助手或角色的开场消息…"
      />
      <div className="agent-form-footer">
        {editingIdx !== null && (
          <button type="button" className="btn-ghost agent-btn-sm" onClick={resetForm}>
            取消编辑
          </button>
        )}
        <button
          type="button"
          className="btn-primary agent-btn-sm"
          disabled={saving}
          onClick={() => void handleSubmit()}
        >
          {saving ? '保存中…' : editingIdx !== null ? '保存修改' : '添加开场白'}
        </button>
      </div>
    </div>
  )
}
