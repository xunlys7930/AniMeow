import React, { useEffect, useState } from 'react'
import { studioApi } from '../../api'
import type {
  AgentPersona,
  AgentPersonaMode,
  AgentPolicyConfig,
  CharacterManageItem
} from '../../types'
import { IconSpark } from './AgentIcons'
import { CoverImage } from '../CoverImage'

interface AgentPersonaManagerProps {
  policy: AgentPolicyConfig
  setPolicy: React.Dispatch<React.SetStateAction<AgentPolicyConfig | null>>
  personas: AgentPersona[]
  onPersonasReloaded: (list: AgentPersona[]) => void
  onSetDefaultPersona: (personaId: string, opts?: { toastMessage?: string }) => Promise<boolean>
  onSyncDefaultPersonaAfterDelete: (deletedId: string) => Promise<void>
  onToast: (msg: string) => void
}

export const AgentPersonaManager: React.FC<AgentPersonaManagerProps> = ({
  policy,
  setPolicy,
  personas,
  onPersonasReloaded,
  onSetDefaultPersona,
  onSyncDefaultPersonaAfterDelete,
  onToast
}) => {
  const [editingId, setEditingId] = useState<string | null>(null)
  const [name, setName] = useState('')
  const [summary, setSummary] = useState('')
  const [mode, setMode] = useState<AgentPersonaMode>('assistant_roleplay')
  const [systemPrompt, setSystemPrompt] = useState('')
  const [avatarUrl, setAvatarUrl] = useState('')
  const [linkedCharacterId, setLinkedCharacterId] = useState<number | null>(null)
  const [linkedWorkKind, setLinkedWorkKind] = useState<string | null>(null)
  const [linkedWorkId, setLinkedWorkId] = useState<number | null>(null)
  const [antiSpoilerWorkLock, setAntiSpoilerWorkLock] = useState(true)
  const [allowLibraryRead, setAllowLibraryRead] = useState(false)
  const [saving, setSaving] = useState(false)
  const [settingDefaultId, setSettingDefaultId] = useState<string | null>(null)

  // AI 调研一键建卡
  const [showResearchBox, setShowResearchBox] = useState(false)
  const [researchCharName, setResearchCharName] = useState('')
  const [researchWorkTitle, setResearchWorkTitle] = useState('')
  const [researchMode, setResearchMode] = useState<AgentPersonaMode>('assistant_roleplay')
  const [researchExtra, setResearchExtra] = useState('')
  const [researching, setResearching] = useState(false)
  const [researchSources, setResearchSources] = useState<string[]>([])
  const [localCharacters, setLocalCharacters] = useState<CharacterManageItem[]>([])
  const [charFilter, setCharFilter] = useState('')

  useEffect(() => {
    if (!showResearchBox || localCharacters.length > 0) return
    studioApi
      .listCharactersManage()
      .then((list) => setLocalCharacters(list.slice(0, 200)))
      .catch((err) => {
        console.warn('[AgentPersonaManager] 读取本地角色列表失败:', err)
      })
  }, [showResearchBox, localCharacters.length])

  const resetForm = () => {
    setEditingId(null)
    setName('')
    setSummary('')
    setMode('assistant_roleplay')
    setSystemPrompt('')
    setAvatarUrl('')
    setLinkedCharacterId(null)
    setLinkedWorkKind(null)
    setLinkedWorkId(null)
    setAntiSpoilerWorkLock(true)
    setAllowLibraryRead(false)
    setResearchSources([])
  }

  const loadForEdit = (p: AgentPersona) => {
    setEditingId(p.id)
    setName(p.name)
    setSummary(p.summary)
    setMode(p.mode)
    setSystemPrompt(p.systemPrompt)
    setAvatarUrl(p.avatarUrl ?? '')
    setLinkedCharacterId(p.linkedCharacterId ?? null)
    setLinkedWorkKind(p.linkedWorkKind ?? null)
    setLinkedWorkId(p.linkedWorkId ?? null)
    setAntiSpoilerWorkLock(p.antiSpoilerWorkLock)
    setAllowLibraryRead(Boolean(p.allowLibraryRead))
    setResearchSources([])
  }

  const handleSavePersona = async () => {
    if (!name.trim()) {
      onToast('请填写人设名称')
      return
    }
    if (!systemPrompt.trim()) {
      onToast('请填写人设性格与说话风格设定')
      return
    }
    setSaving(true)
    try {
      const saved = await studioApi.agentSavePersona({
        id: editingId,
        name: name.trim(),
        summary: summary.trim() || null,
        mode,
        systemPrompt: systemPrompt.trim(),
        avatarUrl: avatarUrl.trim() || null,
        linkedCharacterId,
        linkedWorkKind,
        linkedWorkId,
        antiSpoilerWorkLock,
        allowLibraryRead: mode === 'pure_roleplay' ? allowLibraryRead : false
      })
      const fresh = await studioApi.agentListPersonas()
      onPersonasReloaded(fresh)
      if (!editingId) {
        const setOk = await onSetDefaultPersona(saved.id)
        resetForm()
        onToast(setOk ? `已保存自定义人设「${saved.name}」并设为默认` : `已保存自定义人设「${saved.name}」`)
      } else {
        resetForm()
        onToast(`已保存自定义人设「${saved.name}」`)
      }
    } catch (e) {
      onToast(e instanceof Error ? e.message : String(e))
    } finally {
      setSaving(false)
    }
  }

  const handleDeletePersona = async (p: AgentPersona) => {
    try {
      await studioApi.agentDeletePersona(p.id)
      const fresh = await studioApi.agentListPersonas()
      onPersonasReloaded(fresh)
      await onSyncDefaultPersonaAfterDelete(p.id)
      if (editingId === p.id) resetForm()
      onToast(`已删除人设「${p.name}」`)
    } catch (e) {
      onToast(e instanceof Error ? e.message : String(e))
    }
  }

  const handleSetDefault = async (p: AgentPersona) => {
    setSettingDefaultId(p.id)
    try {
      await onSetDefaultPersona(p.id, { toastMessage: `已将「${p.name}」设为默认人设` })
    } finally {
      setSettingDefaultId(null)
    }
  }

  const handleGenerateDraft = async () => {
    if (!researchCharName.trim()) {
      onToast('请输入要调研的角色名称')
      return
    }
    setResearching(true)
    try {
      const draft = await studioApi.agentGeneratePersonaCard({
        characterName: researchCharName.trim(),
        workTitle: researchWorkTitle.trim() || null,
        linkedCharacterId,
        mode: researchMode,
        extraRequirements: researchExtra.trim() || null
      })
      setEditingId(null)
      setName(draft.name)
      setSummary(draft.summary)
      setMode(draft.mode)
      setSystemPrompt(draft.systemPrompt)
      setAvatarUrl(draft.avatarUrl ?? '')
      setLinkedCharacterId(draft.linkedCharacterId ?? null)
      setLinkedWorkKind(draft.linkedWorkKind ?? null)
      setLinkedWorkId(draft.linkedWorkId ?? null)
      setAntiSpoilerWorkLock(draft.antiSpoilerWorkLock)
      setAllowLibraryRead(Boolean(draft.allowLibraryRead))
      setResearchSources(draft.sourcesUsed)
      onToast('已生成角色人设草稿，可微调后点击保存')
    } catch (e) {
      onToast(e instanceof Error ? e.message : String(e))
    } finally {
      setResearching(false)
    }
  }

  const matchedChars = charFilter.trim()
    ? localCharacters
        .filter(
          (c) =>
            c.name.toLowerCase().includes(charFilter.toLowerCase()) ||
            (c.nameCn && c.nameCn.toLowerCase().includes(charFilter.toLowerCase()))
        )
        .slice(0, 8)
    : localCharacters.slice(0, 6)

  return (
    <div className="agent-persona-custom-box" style={{ marginTop: 12 }}>
      <div className="agent-rail-head">
        <div className="agent-section-label" style={{ margin: 0 }}>
          我的自定义人设与角色卡（支持纯扮演 / 角色管库双模式）
        </div>
        <button
          type="button"
          className="btn-primary agent-btn-xs"
          onClick={() => setShowResearchBox((v) => !v)}
        >
          <IconSpark size={12} /> {showResearchBox ? '收起 AI 建卡' : 'AI 调研一键建卡'}
        </button>
      </div>

      {showResearchBox && (
        <div className="agent-draft-box" style={{ marginTop: 8 }}>
          <div className="agent-draft-head">
            <strong>根据本地角色档案与在线资料，一键生成可编辑角色卡</strong>
          </div>
          {localCharacters.length > 0 && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
              <input
                value={charFilter}
                onChange={(e) => setCharFilter(e.target.value)}
                placeholder="从我的角色库快选（输入名字筛选）…"
              />
              <div className="agent-model-chips">
                {matchedChars.map((c) => (
                  <button
                    key={c.id}
                    type="button"
                    className={`agent-chip-btn ${linkedCharacterId === c.id ? 'is-active' : ''}`}
                    onClick={() => {
                      setLinkedCharacterId(c.id)
                      setResearchCharName(c.nameCn || c.name)
                      if (c.works && c.works.length > 0) {
                        setResearchWorkTitle(c.works[0].title)
                        setLinkedWorkKind(c.works[0].kind || 'anime')
                        setLinkedWorkId(c.works[0].animeId)
                      }
                    }}
                  >
                    {c.nameCn || c.name}
                  </button>
                ))}
              </div>
            </div>
          )}
          <div className="agent-form-grid">
            <label>
              <span>角色名称 *</span>
              <input
                value={researchCharName}
                onChange={(e) => setResearchCharName(e.target.value)}
                placeholder="如：芙莉莲 / 牧濑红莉栖"
              />
            </label>
            <label>
              <span>所属作品（可选，用于防剧透定位）</span>
              <input
                value={researchWorkTitle}
                onChange={(e) => setResearchWorkTitle(e.target.value)}
                placeholder="如：葬送的芙莉莲"
              />
            </label>
          </div>
          <div className="agent-form-grid">
            <label>
              <span>角色模式</span>
              <select
                value={researchMode}
                onChange={(e) => setResearchMode(e.target.value as AgentPersonaMode)}
              >
                <option value="assistant_roleplay">角色口吻管库助手（保留查库与整理）</option>
                <option value="pure_roleplay">纯角色陪伴扮演（默认仅保留记忆，不查改藏品库）</option>
              </select>
            </label>
            <label>
              <span>额外性格或称呼要求（可选）</span>
              <input
                value={researchExtra}
                onChange={(e) => setResearchExtra(e.target.value)}
                placeholder="如：叫我阿喵，说话简短带点吐槽"
              />
            </label>
          </div>
          <div className="agent-form-footer">
            <button
              type="button"
              className="btn-primary agent-btn-sm"
              disabled={researching}
              onClick={handleGenerateDraft}
            >
              {researching ? '正在调研整理设定…' : '生成人设草稿'}
            </button>
          </div>
        </div>
      )}

      {personas.length > 0 && (
        <div className="agent-persona-list" style={{ display: 'flex', flexDirection: 'column', gap: 8, marginTop: 8 }}>
          {personas.map((p) => {
            const isDefault = policy.personaId === p.id
            return (
              <div
                key={p.id}
                className={`agent-persona-card ${isDefault ? 'is-active' : ''}`}
                style={{
                  display: 'flex',
                  flexDirection: 'row',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 10,
                  textAlign: 'left'
                }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: 10, minWidth: 0, flex: 1 }}>
                  <div className="agent-persona-avatar">
                    {p.avatarUrl ? (
                      <CoverImage
                        coverUrl={p.avatarUrl}
                        alt={p.name}
                        style={{ width: '100%', height: '100%', objectFit: 'cover', objectPosition: 'top center' }}
                        fallback={<span>{p.name.slice(0, 1)}</span>}
                      />
                    ) : (
                      <span>{p.name.slice(0, 1)}</span>
                    )}
                  </div>
                  <div style={{ minWidth: 0 }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
                      <strong>{p.name}</strong>
                      <span className="agent-tag-pill">
                        {p.mode === 'pure_roleplay'
                          ? p.allowLibraryRead
                            ? '纯扮演 · 可读库'
                            : '纯扮演'
                          : '角色助手'}
                      </span>
                      {isDefault && <span className="agent-tier-pill is-core">默认</span>}
                    </div>
                    <span style={{ display: 'block', marginTop: 2 }}>{p.summary}</span>
                  </div>
                </div>
                <div style={{ display: 'flex', gap: 6, flexShrink: 0 }}>
                  {!isDefault && (
                    <button
                      type="button"
                      className="agent-link-btn"
                      disabled={settingDefaultId !== null}
                      onClick={() => void handleSetDefault(p)}
                    >
                      {settingDefaultId === p.id ? '设置中…' : '设为默认'}
                    </button>
                  )}
                  <button type="button" className="agent-link-btn" onClick={() => loadForEdit(p)}>
                    编辑
                  </button>
                  <button
                    type="button"
                    className="agent-link-btn is-danger"
                    onClick={() => handleDeletePersona(p)}
                  >
                    删除
                  </button>
                </div>
              </div>
            )
          })}
        </div>
      )}

      <div className="agent-section-label" style={{ marginTop: 12 }}>
        {editingId ? '编辑自定义人设' : '新建自定义人设'}
      </div>
      {researchSources.length > 0 && (
        <div className="agent-muted" style={{ fontSize: '0.8462rem', marginBottom: 6 }}>
          本次草稿参考：{researchSources.join('、')}（已填入下方，可按需修改后保存）
        </div>
      )}
      <div className="agent-form-grid">
        <label>
          <span>人设名称 *</span>
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="例如：芙莉莲 · 旅伴"
          />
        </label>
        <label>
          <span>一句话简介</span>
          <input
            value={summary}
            onChange={(e) => setSummary(e.target.value)}
            placeholder="例如：淡定温柔的千年精灵旅伴"
          />
        </label>
      </div>
      <div className="agent-form-grid">
        <label>
          <span>运行模式</span>
          <select
            value={mode}
            onChange={(e) => setMode(e.target.value as AgentPersonaMode)}
          >
            <option value="assistant_roleplay">角色口吻管库助手（可查库与提交确认方案）</option>
            <option value="pure_roleplay">纯角色陪伴扮演（默认仅保留记忆，不查改藏品库）</option>
          </select>
        </label>
        <label>
          <span>头像地址（可选）</span>
          <input
            value={avatarUrl}
            onChange={(e) => setAvatarUrl(e.target.value)}
            placeholder="留空自动使用名称首字"
          />
        </label>
      </div>
      <textarea
        className="agent-textarea"
        rows={4}
        value={systemPrompt}
        onChange={(e) => setSystemPrompt(e.target.value)}
        placeholder="写下性格、说话语气、口头禅、对你的称呼及人物关系边界…"
      />
      <div className="agent-checkbox-row" style={{ marginTop: 6 }}>
        {mode === 'pure_roleplay' && (
          <label>
            <input
              type="checkbox"
              checked={allowLibraryRead}
              onChange={(e) => setAllowLibraryRead(e.target.checked)}
            />
            <span>允许该角色只读查看我的藏品库（默认关闭，仅保留记忆与沉浸对话）</span>
          </label>
        )}
        <label>
          <input
            type="checkbox"
            checked={antiSpoilerWorkLock}
            onChange={(e) => setAntiSpoilerWorkLock(e.target.checked)}
          />
          <span>绑定作品时自动按本地观看进度防剧透</span>
        </label>
        <label>
          <input
            type="checkbox"
            checked={!policy.suppressPersonaCacheNotice}
            onChange={(e) =>
              setPolicy({ ...policy, suppressPersonaCacheNotice: !e.target.checked })
            }
          />
          <span>在已有对话中切换人设时，提醒上下文缓存会重新计算</span>
        </label>
      </div>
      <div className="agent-form-footer">
        {editingId && (
          <button type="button" className="btn-ghost agent-btn-sm" onClick={resetForm}>
            取消编辑
          </button>
        )}
        <button
          type="button"
          className="btn-primary agent-btn-sm"
          disabled={saving}
          onClick={handleSavePersona}
        >
          {saving ? '保存中…' : editingId ? '保存修改' : '添加为新的人设'}
        </button>
      </div>
    </div>
  )
}
