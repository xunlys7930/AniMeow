import { describe, expect, it } from 'vitest'
import {
  isProposalAppliedStatus,
  type AgentMessage,
  type AgentPersona,
  type AgentProfile,
  type AgentProposal,
  type AgentStreamEnvelope,
  type AgentToolTraceItem,
  type AgentVerifyJobSummary,
  type ImportJobSummary,
  type ProposalStatus
} from '../../types'
import {
  appendUniqueMessage,
  appendUniqueTrace,
  bufferEarlyStreamEnvelope,
  computeTimelineAnchors,
  countRevertibleProposals,
  extractMessageFileAttachment,
  extractProposalItemDetail,
  filterVisibleAgentMessages,
  getDefaultProfileId,
  getPersonaCacheNoticeReason,
  resolveSessionProfileId,
  shouldShowPersonaCacheNotice,
  takeBufferedStreamEnvelopes,
  upsertMessageById
} from './agentDrawerLogic'

function makeProposal(overrides: Partial<AgentProposal> & { id: string }): AgentProposal {
  return {
    sessionId: 'sess-1',
    kind: 'work_mutations',
    title: '测试提案',
    summary: '摘要',
    status: 'pending',
    ops: [],
    diffs: [],
    canRevert: false,
    createdAt: '2026-11-25T10:00:00.000Z',
    appliedAt: null,
    ...overrides
  }
}

function makeMessage(overrides: Partial<AgentMessage> & { id: string }): AgentMessage {
  return {
    sessionId: 'sess-1',
    role: 'assistant',
    content: '正文',
    toolTraces: [],
    uiActions: [],
    memoryEvents: [],
    createdAt: '2026-11-25T10:00:00.000Z',
    ...overrides
  }
}

function makeTrace(overrides: Partial<AgentToolTraceItem> & { id: string }): AgentToolTraceItem {
  return {
    name: 'query_library',
    label: '查询藏品库',
    group: 'read',
    argsPreview: '{}',
    ok: true,
    summary: 'ok',
    durationMs: 5,
    truncated: false,
    ...overrides
  }
}

function makeImportJob(overrides: Partial<ImportJobSummary> & { id: string }): ImportJobSummary {
  return {
    sessionId: 'sess-1',
    fileId: 'file_1',
    fileName: 'list.csv',
    targetKind: 'book',
    status: 'dry_run_ready',
    summary: {
      totalRows: 10,
      newCount: 8,
      conflictCount: 2,
      ambiguousCount: 0,
      errorCount: 0
    },
    committedCount: 0,
    canRevert: false,
    canStartVerify: false,
    createdAt: '2026-11-25T10:01:00.000Z',
    updatedAt: '2026-11-25T10:01:00.000Z',
    ...overrides
  }
}

function makeVerifyJob(
  overrides: Partial<AgentVerifyJobSummary> & { id: string }
): AgentVerifyJobSummary {
  return {
    sessionId: 'sess-1',
    resultId: 'res_1',
    kind: 'anime',
    status: 'completed',
    totalCount: 10,
    processedCount: 10,
    exactCount: 8,
    probableCount: 2,
    noMatchCount: 0,
    failedCount: 0,
    readyToBindCount: 8,
    verifyIds: [],
    createdAt: '2026-11-25T10:02:00.000Z',
    updatedAt: '2026-11-25T10:02:00.000Z',
    ...overrides
  }
}

describe('提案状态与可撤销统计', () => {
  it('isProposalAppliedStatus 精确覆盖全部 8 种状态与空值', () => {
    const cases: Array<[ProposalStatus | string | null | undefined, boolean]> = [
      ['pending', false],
      ['applied', true],
      ['auto_applied', true],
      ['noop', false],
      ['rejected', false],
      ['reverted', false],
      ['unconfirmed', false],
      ['expired', false],
      [null, false],
      [undefined, false],
      ['', false]
    ]
    for (const [status, expected] of cases) {
      expect(isProposalAppliedStatus(status)).toBe(expected)
    }
  })

  it('countRevertibleProposals 仅统计已执行且可撤销的提案', () => {
    const proposals: AgentProposal[] = [
      makeProposal({ id: 'p1', status: 'pending', canRevert: false }),
      makeProposal({ id: 'p2', status: 'applied', canRevert: true }),
      makeProposal({ id: 'p3', status: 'applied', canRevert: false }),
      makeProposal({ id: 'p4', status: 'auto_applied', canRevert: true }),
      makeProposal({ id: 'p5', status: 'reverted', canRevert: false }),
      makeProposal({ id: 'p6', status: 'noop', canRevert: false }),
      makeProposal({ id: 'p7', status: 'expired', canRevert: false }),
      makeProposal({ id: 'p8', status: 'rejected', canRevert: false })
    ]
    expect(countRevertibleProposals(proposals)).toBe(2)
  })
})

describe('消息过滤、流式去重与乱序缓存', () => {
  it('filterVisibleAgentMessages 隐藏空白中间 toolCalls 节点并保留有效消息', () => {
    const userMsg = makeMessage({ id: 'm-user', role: 'user', content: '你好' })
    const toolRoleMsg = makeMessage({ id: 'm-tool', role: 'tool', content: '{}' })
    const intermediateToolCall = makeMessage({
      id: 'm-mid',
      role: 'assistant',
      content: '   ',
      toolCalls: [{ id: 'tc1', name: 'query_library', arguments: '{}' }],
      toolTraces: []
    })
    const assistantWithProposal = makeMessage({
      id: 'm-prop',
      role: 'assistant',
      content: '',
      toolCalls: [{ id: 'tc2', name: 'propose_work_mutations', arguments: '{}' }],
      proposalId: 'prop-1'
    })
    const assistantWithText = makeMessage({ id: 'm-text', role: 'assistant', content: '完成' })

    const visible = filterVisibleAgentMessages([
      userMsg,
      toolRoleMsg,
      intermediateToolCall,
      assistantWithProposal,
      assistantWithText
    ])
    expect(visible.map((m) => m.id)).toEqual(['m-user', 'm-prop', 'm-text'])
  })

  it('appendUniqueMessage 与 upsertMessageById 防止重复插入并支持按 ID 原地更新', () => {
    const m1 = makeMessage({ id: 'm1', content: '初稿' })
    const m1Dup = makeMessage({ id: 'm1', content: '重复' })
    const m1Updated = makeMessage({ id: 'm1', content: '终稿' })
    const m2 = makeMessage({ id: 'm2', content: '第二条' })

    const afterAppend = appendUniqueMessage([m1], m1Dup)
    expect(afterAppend).toHaveLength(1)
    expect(afterAppend[0].content).toBe('初稿')

    const afterUpsert = upsertMessageById(afterAppend, m1Updated)
    expect(afterUpsert).toHaveLength(1)
    expect(afterUpsert[0].content).toBe('终稿')

    const afterSecond = upsertMessageById(afterUpsert, m2)
    expect(afterSecond.map((m) => m.id)).toEqual(['m1', 'm2'])
  })

  it('appendUniqueTrace 防止重复 toolResult 叠加', () => {
    const t1 = makeTrace({ id: 't1', summary: 'first' })
    const t1Dup = makeTrace({ id: 't1', summary: 'dup' })
    const t2 = makeTrace({ id: 't2', summary: 'second' })
    const res = appendUniqueTrace(appendUniqueTrace([t1], t1Dup), t2)
    expect(res.map((t) => t.id)).toEqual(['t1', 't2'])
  })

  it('bufferEarlyStreamEnvelope 与 takeBufferedStreamEnvelopes 支持按序回放及超过 16 轮淘汰', () => {
    const buf = new Map<string, AgentStreamEnvelope[]>()
    for (let i = 0; i < 18; i++) {
      bufferEarlyStreamEnvelope(buf, {
        runId: `run-${i}`,
        sessionId: 'sess-1',
        event: { type: 'delta', text: `chunk-${i}` }
      })
    }
    expect(buf.size).toBe(16)
    expect(buf.has('run-0')).toBe(false)
    expect(buf.has('run-1')).toBe(false)
    expect(buf.has('run-2')).toBe(true)

    bufferEarlyStreamEnvelope(buf, {
      runId: 'run-17',
      sessionId: 'sess-1',
      event: { type: 'delta', text: 'chunk-17-b' }
    })
    const flushed = takeBufferedStreamEnvelopes(buf, 'run-17')
    expect(flushed).toHaveLength(2)
    expect(flushed.map((e) => (e.event.type === 'delta' ? e.event.text : ''))).toEqual([
      'chunk-17',
      'chunk-17-b'
    ])
    expect(takeBufferedStreamEnvelopes(buf, 'run-17')).toEqual([])
  })
})

describe('对话时间线归位（2.3.16 补丁锁定）', () => {
  it('导入任务、派生核实任务与游离提案准确锚定到历史消息，不向后吸附到新轮次', () => {
    const msg1 = makeMessage({
      id: 'm1',
      role: 'assistant',
      content: '已解析清单',
      createdAt: '2026-11-25T10:00:00.000Z',
      toolTraces: [
        makeTrace({
          id: 'tr-imp',
          name: 'prepare_import_dry_run',
          argsPreview: '{"file_id":"file_abc"}'
        })
      ]
    })
    const msg2 = makeMessage({
      id: 'm2',
      role: 'assistant',
      content: '普通批量核实',
      createdAt: '2026-11-25T10:05:00.000Z',
      toolTraces: [
        makeTrace({
          id: 'tr-ver',
          name: 'search_remote_catalog',
          argsPreview: '{"result_id":"res_normal"}'
        })
      ]
    })
    const msg3 = makeMessage({
      id: 'm3',
      role: 'assistant',
      content: '最新闲聊回复',
      createdAt: '2026-11-25T10:20:00.000Z',
      proposalId: 'prop-attached'
    })

    const importJob = makeImportJob({
      id: 'imp_1',
      fileId: 'file_abc',
      createdAt: '2026-11-25T10:10:00.000Z' // 时间上晚于 msg2，但轨迹命中 msg1
    })
    const derivedVerifyJob = makeVerifyJob({
      id: 'ver_from_imp',
      resultId: 'import:imp_1',
      createdAt: '2026-11-25T10:15:00.000Z'
    })
    const normalVerifyJob = makeVerifyJob({
      id: 'ver_normal',
      resultId: 'res_normal',
      createdAt: '2026-11-25T10:06:00.000Z'
    })
    const timeFallbackJob = makeVerifyJob({
      id: 'ver_time',
      resultId: 'res_other',
      createdAt: '2026-11-25T10:07:00.000Z' // 介于 msg2 与 msg3 之间，不得向后吸附到 msg3
    })

    const attachedProp = makeProposal({
      id: 'prop-attached',
      createdAt: '2026-11-25T10:20:00.000Z'
    })
    const jobOrphanProp = makeProposal({
      id: 'prop-job',
      createdAt: '2026-11-25T10:21:00.000Z'
    })
    const msgOrphanProp = makeProposal({
      id: 'prop-time',
      createdAt: '2026-11-25T10:08:00.000Z'
    })

    const anchors = computeTimelineAnchors({
      visibleMessages: [msg1, msg2, msg3],
      importJobs: [importJob],
      verifyJobs: [derivedVerifyJob, normalVerifyJob, timeFallbackJob],
      proposalsMap: {
        [attachedProp.id]: attachedProp,
        [jobOrphanProp.id]: jobOrphanProp,
        [msgOrphanProp.id]: msgOrphanProp
      },
      proposalJobAnchors: {
        [jobOrphanProp.id]: 'ver_normal'
      }
    })

    expect(anchors.importJobsAfterMsg.get('m1')?.map((j) => j.id)).toEqual(['imp_1'])
    expect(anchors.jobsAfterMsg.get('m1')?.map((j) => j.id)).toEqual(['ver_from_imp'])
    expect(anchors.jobsAfterMsg.get('m2')?.map((j) => j.id)).toEqual(['ver_normal', 'ver_time'])
    expect(anchors.jobsAfterMsg.get('m3')).toBeUndefined()
    expect(anchors.trailingImportJobs).toEqual([])
    expect(anchors.trailingJobs).toEqual([])

    expect(anchors.proposalsByJob.get('ver_normal')?.map((p) => p.id)).toEqual(['prop-job'])
    expect(anchors.proposalsAfterMsg.get('m2')?.map((p) => p.id)).toEqual(['prop-time'])
    // 已绑定在 msg3 上的提案不应重复出现在游离提案中
    expect(anchors.proposalsAfterMsg.get('m3')).toBeUndefined()
    expect(anchors.trailingProposals).toEqual([])
  })

  it('会按会话各自绑定的模型恢复且新建对话走默认模型', () => {
    const profiles: AgentProfile[] = [
      {
        id: 'p_flash',
        name: 'DeepSeek',
        providerId: 'deepseek',
        baseUrl: 'https://api.deepseek.com/v1',
        model: 'deepseek-chat',
        temperature: 0.4,
        maxSteps: 8,
        maxTurnTokens: 120000,
        supportsTools: true,
        supportsReasoning: false,
        enableWebSearch: false,
        hasApiKey: true,
        isDefault: false,
        updatedAt: '2026-11-25T00:00:00Z'
      },
      {
        id: 'p_default',
        name: '默认模型',
        providerId: 'openai',
        baseUrl: 'https://api.openai.com/v1',
        model: 'gpt-4o',
        temperature: 0.4,
        maxSteps: 8,
        maxTurnTokens: 120000,
        supportsTools: true,
        supportsReasoning: false,
        enableWebSearch: false,
        hasApiKey: true,
        isDefault: true,
        updatedAt: '2026-11-25T00:00:00Z'
      }
    ]
    expect(getDefaultProfileId(profiles)).toBe('p_default')
    // 会话绑定优先
    expect(resolveSessionProfileId({ profileId: 'p_flash' }, profiles, 'p_default')).toBe('p_flash')
    // 未绑定会话但有历史实际模型时使用历史实际模型
    expect(resolveSessionProfileId({ profileId: null }, profiles, 'p_flash')).toBe('p_flash')
    // 历史模型已删除时回退默认模型
    expect(resolveSessionProfileId({ profileId: 'deleted_id' }, profiles, 'deleted_2')).toBe(
      'p_default'
    )
    // 新空会话无历史时走默认模型
    expect(resolveSessionProfileId({ profileId: null }, profiles, null)).toBe('p_default')
  })

  it('能同时解析新版结构化附件与历史旧消息里的文件头文本', () => {
    const structured = makeMessage({
      id: 'm-att-1',
      role: 'user',
      content: '按评分降序导入',
      attachedFile: {
        fileId: 'file_1',
        fileName: '动画列表.xlsx',
        fileExt: 'xlsx',
        sheetName: 'Sheet1',
        totalRows: 520,
        headers: ['片名', '评分']
      }
    })
    const res1 = extractMessageFileAttachment(structured)
    expect(res1.attachment?.fileName).toBe('动画列表.xlsx')
    expect(res1.attachment?.totalRows).toBe(520)
    expect(res1.cleanContent).toBe('按评分降序导入')

    const legacy = makeMessage({
      id: 'm-att-2',
      role: 'user',
      content:
        '[已附加导入文件] file_id: file_legacy | 文件名: 旧清单.csv | 工作表: 默认 | 总行数: 88 | 表头: 标题, 状态, 评分\n\n帮我检查重复'
    })
    const res2 = extractMessageFileAttachment(legacy)
    expect(res2.attachment?.fileId).toBe('file_legacy')
    expect(res2.attachment?.fileName).toBe('旧清单.csv')
    expect(res2.attachment?.fileExt).toBe('csv')
    expect(res2.attachment?.sheetName).toBe('')
    expect(res2.attachment?.totalRows).toBe(88)
    expect(res2.attachment?.headers).toEqual(['标题', '状态', '评分'])
    expect(res2.cleanContent).toBe('帮我检查重复')
  })

  it('切人设缓存提醒仅在已有实际对话且人设真正变化时触发，零误报', () => {
    const basePersona = {
      id: 'curator',
      name: '温和策展官',
      mode: 'assistant_roleplay' as const,
      fingerprint: 'fp1'
    }
    // 空对话或未加载历史：不提示
    expect(
      shouldShowPersonaCacheNotice({
        activeSessionId: 's1',
        personaHistoryLoaded: false,
        hasModelHistory: true,
        lastUsedPersona: basePersona,
        currentPersonaId: 'otaku_friend'
      })
    ).toBe(false)
    expect(
      shouldShowPersonaCacheNotice({
        activeSessionId: 's1',
        personaHistoryLoaded: true,
        hasModelHistory: false,
        lastUsedPersona: basePersona,
        currentPersonaId: 'otaku_friend'
      })
    ).toBe(false)
    // 切回原人设：不误报
    expect(
      shouldShowPersonaCacheNotice({
        activeSessionId: 's1',
        personaHistoryLoaded: true,
        hasModelHistory: true,
        lastUsedPersona: basePersona,
        currentPersonaId: 'curator'
      })
    ).toBe(false)
    // 已关闭不再提醒：不提示
    expect(
      shouldShowPersonaCacheNotice({
        activeSessionId: 's1',
        personaHistoryLoaded: true,
        hasModelHistory: true,
        lastUsedPersona: basePersona,
        currentPersonaId: 'otaku_friend',
        suppressedByPolicy: true
      })
    ).toBe(false)
    // 真正切到不同人设：提示
    expect(
      shouldShowPersonaCacheNotice({
        activeSessionId: 's1',
        personaHistoryLoaded: true,
        hasModelHistory: true,
        lastUsedPersona: basePersona,
        currentPersonaId: 'otaku_friend'
      })
    ).toBe(true)

    // 同人设但内容/指纹被修改：返回 modified 并提示用新设定新开对话
    const cardBase = {
      id: 'persona_sister',
      name: '妹妹（妹妹人生）',
      mode: 'assistant_roleplay' as const,
      fingerprint: 'fp_old'
    }
    const cardObjSame: AgentPersona = {
      id: 'persona_sister',
      name: '妹妹（妹妹人生）',
      summary: '妹妹',
      mode: 'assistant_roleplay',
      systemPrompt: '叫哥哥',
      antiSpoilerWorkLock: true,
      allowLibraryRead: false,
      fingerprint: 'fp_old',
      createdAt: '2026-11-25T00:00:00Z',
      updatedAt: '2026-11-25T00:00:00Z'
    }
    expect(
      getPersonaCacheNoticeReason({
        activeSessionId: 's1',
        personaHistoryLoaded: true,
        hasModelHistory: true,
        lastUsedPersona: cardBase,
        currentPersonaId: 'persona_sister',
        currentPersonaObj: cardObjSame
      })
    ).toBeNull()

    expect(
      getPersonaCacheNoticeReason({
        activeSessionId: 's1',
        personaHistoryLoaded: true,
        hasModelHistory: true,
        lastUsedPersona: cardBase,
        currentPersonaId: 'persona_sister',
        currentPersonaObj: { ...cardObjSame, systemPrompt: '叫哥哥——', fingerprint: 'fp_new' }
      })
    ).toBe('modified')
  })

  it('extractProposalItemDetail 提取人设与快捷指令提案详情并兼容旧待确认卡片', () => {
    const liveCard: AgentPersona = {
      id: 'persona_sister',
      name: '妹妹（妹妹人生）',
      summary: '爱哭懒散的妹妹',
      mode: 'assistant_roleplay',
      systemPrompt: '原设定：叫哥哥。',
      antiSpoilerWorkLock: true,
      allowLibraryRead: false,
      fingerprint: 'fp_old',
      createdAt: '2026-11-25T00:00:00Z',
      updatedAt: '2026-11-25T00:00:00Z'
    }

    const updateWithSnapshot = makeProposal({
      id: 'p_upd_snap',
      kind: 'persona_mutations',
      ops: [
        {
          action: 'update',
          id: 'persona_sister',
          system_prompt: '新设定：叫哥哥——，可带颜文字。',
          preview_before: {
            name: '妹妹（妹妹人生）',
            summary: '爱哭懒散的妹妹',
            mode: 'assistant_roleplay',
            system_prompt: '原设定：叫哥哥。'
          }
        }
      ]
    })
    const d1 = extractProposalItemDetail(updateWithSnapshot, 0, [liveCard])
    expect(d1?.beforeText).toBe('原设定：叫哥哥。')
    expect(d1?.afterText).toBe('新设定：叫哥哥——，可带颜文字。')
    expect(d1?.meta).toContain('名称：妹妹（妹妹人生）')

    const pendingWithoutSnapshot = makeProposal({
      id: 'p_upd_legacy',
      kind: 'persona_mutations',
      status: 'pending',
      ops: [
        {
          action: 'update',
          id: 'persona_sister',
          system_prompt: '新设定：拖长音叫哥哥——'
        }
      ]
    })
    const d2 = extractProposalItemDetail(pendingWithoutSnapshot, 0, [liveCard])
    expect(d2?.beforeText).toBe('原设定：叫哥哥。')
    expect(d2?.afterText).toBe('新设定：拖长音叫哥哥——')

    const createCard = makeProposal({
      id: 'p_create',
      kind: 'persona_mutations',
      ops: [
        {
          action: 'create',
          name: '芙莉莲',
          mode: 'pure_roleplay',
          allow_library_read: false,
          summary: '千年精灵魔法使',
          system_prompt: '淡定慢半拍。',
          apply_to_current_session: true
        }
      ]
    })
    const d3 = extractProposalItemDetail(createCard, 0)
    expect(d3?.beforeText).toBeUndefined()
    expect(d3?.afterText).toBe('淡定慢半拍。')
    expect(d3?.meta).toContain('模式：纯角色陪伴')
    expect(d3?.meta).toContain('藏品库只读：关闭')
    expect(d3?.meta).toContain('应用范围：创建后立即应用到当前对话')

    const cmdUpdate = makeProposal({
      id: 'p_cmd',
      kind: 'command_mutations',
      ops: [
        {
          action: 'update',
          id: 'cmd_1',
          label: '季度盘点新版',
          prompt_template: '新模板内容',
          preview_before: {
            command: '/季度盘点',
            label: '季度盘点',
            description: '汇总本季在看',
            prompt_template: '旧模板内容'
          }
        }
      ]
    })
    const d4 = extractProposalItemDetail(cmdUpdate, 0)
    expect(d4?.beforeText).toBe('旧模板内容')
    expect(d4?.afterText).toBe('新模板内容')

    const workMut = makeProposal({
      id: 'p_work',
      kind: 'work_mutations',
      ops: [{ action: 'update', kind: 'anime', work_id: 1 }]
    })
    expect(extractProposalItemDetail(workMut, 0)).toBeNull()
  })
})
