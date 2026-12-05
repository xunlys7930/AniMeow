import {
  isProposalAppliedStatus,
  type AgentAttachedImportFile,
  type AgentConversationPersona,
  type AgentMessage,
  type AgentPersona,
  type AgentProfile,
  type AgentProposal,
  type AgentSession,
  type AgentStreamEnvelope,
  type AgentToolTraceItem,
  type AgentVerifyJobSummary,
  type ImportJobSummary
} from '../../types'

export interface TimelineAnchorsResult {
  importJobsAfterMsg: Map<string, ImportJobSummary[]>
  trailingImportJobs: ImportJobSummary[]
  jobsAfterMsg: Map<string, AgentVerifyJobSummary[]>
  trailingJobs: AgentVerifyJobSummary[]
  proposalsByJob: Map<string, AgentProposal[]>
  proposalsAfterMsg: Map<string, AgentProposal[]>
  trailingProposals: AgentProposal[]
}

export function filterVisibleAgentMessages(messages: AgentMessage[]): AgentMessage[] {
  return messages.filter((m) => {
    if (!m) return false
    if (m.role === 'user') return true
    if (m.role !== 'assistant') return false
    const isIntermediateToolCall =
      Boolean(m.toolCalls && m.toolCalls.length > 0) &&
      !m.content.trim() &&
      !m.diagnosticError &&
      !m.proposalId &&
      (!m.proposalIds || m.proposalIds.length === 0) &&
      m.toolTraces.length === 0
    return !isIntermediateToolCall
  })
}

export function countRevertibleProposals(proposals: Iterable<AgentProposal>): number {
  let count = 0
  for (const p of proposals) {
    if (isProposalAppliedStatus(p.status) && p.canRevert) {
      count += 1
    }
  }
  return count
}

export function appendUniqueMessage(
  messages: AgentMessage[],
  incoming: AgentMessage
): AgentMessage[] {
  return messages.some((m) => m && m.id === incoming.id) ? messages : [...messages, incoming]
}

export function upsertMessageById(
  messages: AgentMessage[],
  incoming: AgentMessage
): AgentMessage[] {
  const idx = messages.findIndex((m) => m && m.id === incoming.id)
  if (idx >= 0) {
    const next = [...messages]
    next[idx] = incoming
    return next
  }
  return [...messages, incoming]
}

export function appendUniqueTrace(
  traces: AgentToolTraceItem[],
  incoming: AgentToolTraceItem
): AgentToolTraceItem[] {
  return traces.some((t) => t.id === incoming.id) ? traces : [...traces, incoming]
}

export function bufferEarlyStreamEnvelope(
  earlyEvents: Map<string, AgentStreamEnvelope[]>,
  env: AgentStreamEnvelope,
  maxBufferedRuns = 16
): void {
  const list = earlyEvents.get(env.runId) ?? []
  list.push(env)
  earlyEvents.set(env.runId, list)
  if (earlyEvents.size > maxBufferedRuns) {
    const oldestKey = earlyEvents.keys().next().value
    if (oldestKey) earlyEvents.delete(oldestKey)
  }
}

export function takeBufferedStreamEnvelopes(
  earlyEvents: Map<string, AgentStreamEnvelope[]>,
  runId: string
): AgentStreamEnvelope[] {
  const buffered = earlyEvents.get(runId)
  if (!buffered || buffered.length === 0) return []
  earlyEvents.delete(runId)
  return buffered
}

export function computeTimelineAnchors(input: {
  visibleMessages: AgentMessage[]
  importJobs: ImportJobSummary[]
  verifyJobs: AgentVerifyJobSummary[]
  proposalsMap: Record<string, AgentProposal>
  proposalJobAnchors: Record<string, string>
}): TimelineAnchorsResult {
  const { visibleMessages, importJobs, verifyJobs, proposalsMap, proposalJobAnchors } = input

  const parseIsoMs = (iso: string | null | undefined): number => {
    if (!iso) return 0
    const ms = Date.parse(iso)
    return Number.isFinite(ms) ? ms : 0
  }

  const assistantMessages = visibleMessages.filter((m) => m.role === 'assistant')

  const findNearestMsgByTime = (targetMs: number): string | null => {
    if (targetMs <= 0 || visibleMessages.length === 0) return null
    for (let i = visibleMessages.length - 1; i >= 0; i--) {
      if (parseIsoMs(visibleMessages[i].createdAt) <= targetMs + 1000) {
        return visibleMessages[i].id
      }
    }
    return visibleMessages[0]?.id ?? null
  }

  const importJobsAfterMsg = new Map<string, ImportJobSummary[]>()
  const trailingImportJobs: ImportJobSummary[] = []
  const importJobAnchorMap = new Map<string, string>()

  const sortedImportJobs = [...importJobs].sort((a, b) => a.createdAt.localeCompare(b.createdAt))
  for (const ijob of sortedImportJobs) {
    let anchorMsgId: string | null = null
    for (const msg of assistantMessages) {
      const hitTrace = msg.toolTraces.some(
        (tr) =>
          tr.name === 'prepare_import_dry_run' &&
          ((ijob.fileId && tr.argsPreview.includes(ijob.fileId)) ||
            (ijob.id && tr.argsPreview.includes(ijob.id)))
      )
      if (hitTrace) {
        anchorMsgId = msg.id
        break
      }
    }
    if (!anchorMsgId) {
      anchorMsgId = findNearestMsgByTime(parseIsoMs(ijob.createdAt))
    }
    if (anchorMsgId) {
      importJobAnchorMap.set(ijob.id, anchorMsgId)
      const list = importJobsAfterMsg.get(anchorMsgId) ?? []
      list.push(ijob)
      importJobsAfterMsg.set(anchorMsgId, list)
    } else {
      trailingImportJobs.push(ijob)
    }
  }

  const jobsAfterMsg = new Map<string, AgentVerifyJobSummary[]>()
  const trailingJobs: AgentVerifyJobSummary[] = []

  const sortedJobs = [...verifyJobs].sort((a, b) => a.createdAt.localeCompare(b.createdAt))

  for (const job of sortedJobs) {
    let anchorMsgId: string | null = null
    // 0) 若由清单导入派生（resultId = "import:<importJobId>"），优先锚定到来源导入任务所在的回复下方
    if (job.resultId && job.resultId.startsWith('import:')) {
      const sourceImportId = job.resultId.slice('import:'.length)
      const mapped = importJobAnchorMap.get(sourceImportId)
      if (mapped) anchorMsgId = mapped
    }
    // 1) 优先通过句柄精确锚定到创建该核实任务的助手回复
    if (!anchorMsgId) {
      for (const msg of assistantMessages) {
        const hitTrace = msg.toolTraces.some(
          (tr) =>
            tr.name === 'search_remote_catalog' &&
            ((job.id && tr.argsPreview.includes(job.id)) ||
              (job.resultId && tr.argsPreview.includes(job.resultId)))
        )
        const hitAction = msg.uiActions.some(
          (act) =>
            act.action === 'library_result' &&
            typeof act.payload?.resultId === 'string' &&
            act.payload.resultId === job.resultId
        )
        if (hitTrace || hitAction) {
          anchorMsgId = msg.id
          break
        }
      }
    }
    // 2) 回退按创建时间锚定到紧邻该核实任务之前的最近一条消息（不向后吸附到新轮次）
    if (!anchorMsgId) {
      anchorMsgId = findNearestMsgByTime(parseIsoMs(job.createdAt))
    }

    if (anchorMsgId) {
      const list = jobsAfterMsg.get(anchorMsgId) ?? []
      list.push(job)
      jobsAfterMsg.set(anchorMsgId, list)
    } else {
      trailingJobs.push(job)
    }
  }

  const attachedIds = new Set<string>()
  for (const msg of visibleMessages) {
    if (msg.proposalId) attachedIds.add(msg.proposalId)
    if (msg.proposalIds) {
      for (const pid of msg.proposalIds) attachedIds.add(pid)
    }
  }

  const orphanProposals = Object.values(proposalsMap)
    .filter((p) => !attachedIds.has(p.id))
    .sort((a, b) => a.createdAt.localeCompare(b.createdAt))

  const existingJobIds = new Set(verifyJobs.map((j) => j.id))
  const proposalsByJob = new Map<string, AgentProposal[]>()
  const proposalsAfterMsg = new Map<string, AgentProposal[]>()
  const trailingProposals: AgentProposal[] = []

  for (const prop of orphanProposals) {
    const explicitJobId = proposalJobAnchors[prop.id]
    if (explicitJobId && existingJobIds.has(explicitJobId)) {
      const list = proposalsByJob.get(explicitJobId) ?? []
      list.push(prop)
      proposalsByJob.set(explicitJobId, list)
      continue
    }

    // 历史游离提案按创建时间插入到对应时间线消息下方
    const anchorMsgId = findNearestMsgByTime(parseIsoMs(prop.createdAt))

    if (anchorMsgId) {
      const list = proposalsAfterMsg.get(anchorMsgId) ?? []
      list.push(prop)
      proposalsAfterMsg.set(anchorMsgId, list)
    } else {
      trailingProposals.push(prop)
    }
  }

  return {
    importJobsAfterMsg,
    trailingImportJobs,
    jobsAfterMsg,
    trailingJobs,
    proposalsByJob,
    proposalsAfterMsg,
    trailingProposals
  }
}

export function getDefaultProfileId(profiles: AgentProfile[]): string {
  return profiles.find((p) => p.isDefault)?.id ?? profiles[0]?.id ?? ''
}

export function resolveSessionProfileId(
  session: Pick<AgentSession, 'profileId'> | null | undefined,
  profiles: AgentProfile[],
  lastUsedProfileId?: string | null
): string {
  if (profiles.length === 0) return ''
  const sessionPid = session?.profileId?.trim()
  if (sessionPid && profiles.some((p) => p.id === sessionPid)) {
    return sessionPid
  }
  const usedPid = lastUsedProfileId?.trim()
  if (usedPid && profiles.some((p) => p.id === usedPid)) {
    return usedPid
  }
  return getDefaultProfileId(profiles)
}

const LEGACY_FILE_HEADER_RE =
  /^\[已附加导入文件\]\s*file_id:\s*([^|\n]+)\s*\|\s*文件名:\s*([^|\n]+)\s*\|\s*工作表:\s*([^|\n]+)\s*\|\s*总行数:\s*(\d+)\s*\|\s*表头:\s*([^\n]*)(?:\n+)?/

export function extractMessageFileAttachment(message: AgentMessage): {
  attachment: AgentAttachedImportFile | null
  cleanContent: string
} {
  if (message.attachedFile) {
    return {
      attachment: message.attachedFile,
      cleanContent: message.content
    }
  }
  if (message.role !== 'user' || !message.content) {
    return { attachment: null, cleanContent: message.content }
  }
  const match = message.content.match(LEGACY_FILE_HEADER_RE)
  if (!match) {
    return { attachment: null, cleanContent: message.content }
  }
  const fileName = match[2].trim()
  const ext = fileName.includes('.') ? fileName.split('.').pop()?.toLowerCase() ?? '' : ''
  const sheetRaw = match[3].trim()
  const headers = match[5]
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
  const cleanContent = message.content.slice(match[0].length).trimStart()
  return {
    attachment: {
      fileId: match[1].trim(),
      fileName,
      fileExt: ext,
      sheetName: sheetRaw === '默认' ? '' : sheetRaw,
      totalRows: Number(match[4]) || 0,
      headers
    },
    cleanContent
  }
}

export type PersonaCacheNoticeReason = 'switched' | 'modified'

export function getPersonaCacheNoticeReason(input: {
  activeSessionId: string | null
  personaHistoryLoaded: boolean
  hasModelHistory: boolean
  lastUsedPersona: AgentConversationPersona | null | undefined
  currentPersonaId: string | null | undefined
  currentPersonaObj?: AgentPersona | null
  suppressedByPolicy?: boolean
}): PersonaCacheNoticeReason | null {
  if (input.suppressedByPolicy) return null
  if (!input.activeSessionId || !input.personaHistoryLoaded || !input.hasModelHistory) return null
  const last = input.lastUsedPersona
  if (!last || !last.id) return null
  const curId = (input.currentPersonaId ?? '').trim()
  if (!curId) return null
  if (curId !== last.id) return 'switched'
  if (input.currentPersonaObj) {
    // 自定义人设：只要模式或系统提示发生变化（与上次实际发送不同），也会令前置提示变化
    if (input.currentPersonaObj.mode !== last.mode) return 'modified'
    if (
      input.currentPersonaObj.fingerprint &&
      last.fingerprint &&
      input.currentPersonaObj.fingerprint !== last.fingerprint
    ) {
      return 'modified'
    }
  }
  return null
}

export function shouldShowPersonaCacheNotice(input: {
  activeSessionId: string | null
  personaHistoryLoaded: boolean
  hasModelHistory: boolean
  lastUsedPersona: AgentConversationPersona | null | undefined
  currentPersonaId: string | null | undefined
  currentPersonaObj?: AgentPersona | null
  suppressedByPolicy?: boolean
}): boolean {
  return getPersonaCacheNoticeReason(input) !== null
}

export interface ProposalItemDetailView {
  meta: string[]
  beforeTitle?: string
  beforeText?: string
  afterTitle?: string
  afterText?: string
}

function formatPersonaModeLabel(raw: unknown): string | null {
  if (typeof raw !== 'string' || !raw.trim()) return null
  const v = raw.trim()
  if (v === 'pure_roleplay' || v === 'pure') return '纯角色陪伴'
  if (v === 'assistant_roleplay' || v === 'assistant') return '角色助手'
  return v
}

export function extractProposalItemDetail(
  proposal: AgentProposal,
  diffIndex: number,
  personas?: AgentPersona[]
): ProposalItemDetailView | null {
  if (!Array.isArray(proposal.ops)) return null
  const rawOp = proposal.ops[diffIndex]
  if (!rawOp || typeof rawOp !== 'object') return null
  const op = rawOp as Record<string, unknown>
  const action = typeof op.action === 'string' ? op.action.trim() : ''

  if (proposal.kind === 'persona_mutations') {
    const previewBeforeRaw =
      op.preview_before && typeof op.preview_before === 'object'
        ? (op.preview_before as Record<string, unknown>)
        : null
    const liveBefore =
      !previewBeforeRaw && proposal.status === 'pending' && typeof op.id === 'string'
        ? personas?.find((p) => p.id === op.id) ?? null
        : null

    const beforeName =
      typeof previewBeforeRaw?.name === 'string'
        ? previewBeforeRaw.name
        : liveBefore?.name ?? null
    const beforeSummary =
      typeof previewBeforeRaw?.summary === 'string'
        ? previewBeforeRaw.summary
        : liveBefore?.summary ?? null
    const beforeMode =
      formatPersonaModeLabel(previewBeforeRaw?.mode) ??
      (liveBefore ? formatPersonaModeLabel(liveBefore.mode) : null)
    const beforePrompt =
      typeof previewBeforeRaw?.system_prompt === 'string'
        ? previewBeforeRaw.system_prompt
        : liveBefore?.systemPrompt ?? null

    const afterName = typeof op.name === 'string' && op.name.trim() ? op.name.trim() : null
    const afterSummary =
      typeof op.summary === 'string' && op.summary.trim() ? op.summary.trim() : null
    const afterMode = formatPersonaModeLabel(op.mode)
    const afterPrompt =
      typeof op.system_prompt === 'string' && op.system_prompt.trim()
        ? op.system_prompt.trim()
        : null

    const meta: string[] = []
    if (action === 'create') {
      if (afterName) meta.push(`名称：${afterName}`)
      if (afterMode) meta.push(`模式：${afterMode}`)
      if (typeof op.allow_library_read === 'boolean') {
        meta.push(`藏品库只读：${op.allow_library_read ? '允许' : '关闭'}`)
      }
      if (afterSummary) meta.push(`简介：${afterSummary}`)
      if (op.apply_to_current_session === true) meta.push('应用范围：创建后立即应用到当前对话')
    } else if (action === 'update') {
      if (afterName && beforeName && afterName !== beforeName) {
        meta.push(`名称：${beforeName} → ${afterName}`)
      } else if (afterName || beforeName) {
        meta.push(`名称：${afterName ?? beforeName}`)
      }
      if (afterMode && beforeMode && afterMode !== beforeMode) {
        meta.push(`模式：${beforeMode} → ${afterMode}`)
      } else if (afterMode || beforeMode) {
        meta.push(`模式：${afterMode ?? beforeMode}`)
      }
      if (afterSummary && beforeSummary && afterSummary !== beforeSummary) {
        meta.push(`简介：${beforeSummary} → ${afterSummary}`)
      } else if (afterSummary) {
        meta.push(`简介：${afterSummary}`)
      }
      if (typeof op.anti_spoiler_work_lock === 'boolean') {
        meta.push(`防剧透锁：${op.anti_spoiler_work_lock ? '开启' : '关闭'}`)
      }
      if (typeof op.allow_library_read === 'boolean') {
        meta.push(`藏品库只读：${op.allow_library_read ? '允许' : '关闭'}`)
      }
    } else if (action === 'delete') {
      if (beforeName) meta.push(`名称：${beforeName}`)
      if (beforeMode) meta.push(`模式：${beforeMode}`)
      if (beforeSummary) meta.push(`简介：${beforeSummary}`)
    }

    const beforeText = beforePrompt?.trim() || undefined
    const afterText = afterPrompt || undefined
    if (meta.length === 0 && !beforeText && !afterText) return null
    return {
      meta,
      beforeTitle: beforeText
        ? `${action === 'delete' ? '原设定内容' : '修改前设定'}（${beforeText.length} 字）`
        : undefined,
      beforeText,
      afterTitle: afterText
        ? `${action === 'create' ? '完整设定内容' : '修改后设定'}（${afterText.length} 字）`
        : undefined,
      afterText
    }
  }

  if (proposal.kind === 'command_mutations') {
    const previewBeforeRaw =
      op.preview_before && typeof op.preview_before === 'object'
        ? (op.preview_before as Record<string, unknown>)
        : null
    const beforeCmd =
      typeof previewBeforeRaw?.command === 'string' ? previewBeforeRaw.command : null
    const beforeLabel =
      typeof previewBeforeRaw?.label === 'string' ? previewBeforeRaw.label : null
    const beforeDesc =
      typeof previewBeforeRaw?.description === 'string' ? previewBeforeRaw.description : null
    const beforeTpl =
      typeof previewBeforeRaw?.prompt_template === 'string'
        ? previewBeforeRaw.prompt_template.trim()
        : undefined

    const afterCmd =
      typeof op.command === 'string' && op.command.trim() ? op.command.trim() : null
    const afterLabel =
      typeof op.label === 'string' && op.label.trim() ? op.label.trim() : null
    const afterDesc =
      typeof op.description === 'string' && op.description.trim()
        ? op.description.trim()
        : null
    const afterTpl =
      typeof op.prompt_template === 'string' && op.prompt_template.trim()
        ? op.prompt_template.trim()
        : undefined

    const meta: string[] = []
    if (afterCmd || beforeCmd) {
      meta.push(
        beforeCmd && afterCmd && beforeCmd !== afterCmd
          ? `指令：${beforeCmd} → ${afterCmd}`
          : `指令：${afterCmd ?? beforeCmd}`
      )
    }
    if (afterLabel || beforeLabel) {
      meta.push(
        beforeLabel && afterLabel && beforeLabel !== afterLabel
          ? `名称：${beforeLabel} → ${afterLabel}`
          : `名称：${afterLabel ?? beforeLabel}`
      )
    }
    if (afterDesc || beforeDesc) {
      meta.push(`说明：${afterDesc ?? beforeDesc}`)
    }
    if (meta.length === 0 && !beforeTpl && !afterTpl) return null
    return {
      meta,
      beforeTitle: beforeTpl ? `原指令模板（${beforeTpl.length} 字）` : undefined,
      beforeText: beforeTpl,
      afterTitle: afterTpl
        ? `${action === 'create' ? '完整指令模板' : '新指令模板'}（${afterTpl.length} 字）`
        : undefined,
      afterText: afterTpl
    }
  }

  return null
}
