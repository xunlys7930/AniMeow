import { describe, expect, it } from 'vitest'
import type { AgentPolicyConfig, AgentStarterPrompt } from '../../types'
import {
  DEFAULT_ASSISTANT_STARTER_PROMPTS,
  DEFAULT_ROLEPLAY_STARTER_PROMPTS,
  getDefaultStarterPrompts,
  resolveStarterPrompts
} from './starterPrompts'

function makePolicy(overrides: Partial<AgentPolicyConfig> = {}): AgentPolicyConfig {
  return {
    trustMode: 'balanced',
    enabledGroups: {
      read: true,
      online: true,
      ui: true,
      write: true,
      memory: true,
      mcp: false
    },
    defaultAntiSpoiler: true,
    autoCompactTokens: 80_000,
    maxHistoryTurns: 8,
    personaId: 'curator',
    customInstructions: '',
    ...overrides
  }
}

describe('starterPrompts', () => {
  it('默认区分助手模式 6 张与纯扮演模式 4 张开场白', () => {
    const asst = resolveStarterPrompts('assistant_roleplay', makePolicy())
    expect(asst.isCustom).toBe(false)
    expect(asst.items).toHaveLength(6)
    expect(asst.items).toEqual(DEFAULT_ASSISTANT_STARTER_PROMPTS)

    const rp = resolveStarterPrompts('pure_roleplay', makePolicy())
    expect(rp.isCustom).toBe(false)
    expect(rp.items).toHaveLength(4)
    expect(rp.items).toEqual(DEFAULT_ROLEPLAY_STARTER_PROMPTS)
  })

  it('助手模式与纯扮演模式分别自定义时互不串扰', () => {
    const customAsst: AgentStarterPrompt[] = [
      { id: 'a1', tag: '自定', title: '查在看清单', desc: '快速列在看', prompt: '列出我在看的番', slash: null }
    ]
    const customRp: AgentStarterPrompt[] = [
      { id: 'r1', tag: '早安', title: '早安问候', desc: '醒来打招呼', prompt: '早安，今天也要元气满满哦。', slash: null }
    ]

    const polOnlyAsst = makePolicy({ assistantStarterPrompts: customAsst })
    expect(resolveStarterPrompts('assistant_roleplay', polOnlyAsst)).toEqual({
      items: customAsst,
      isCustom: true
    })
    expect(resolveStarterPrompts('pure_roleplay', polOnlyAsst).isCustom).toBe(false)

    const polBoth = makePolicy({
      assistantStarterPrompts: customAsst,
      roleplayStarterPrompts: customRp
    })
    expect(resolveStarterPrompts('assistant_roleplay', polBoth).items).toEqual(customAsst)
    expect(resolveStarterPrompts('pure_roleplay', polBoth).items).toEqual(customRp)
  })

  it('显式保存空数组时保持空列表并标记为已自定义，重置为 null 后恢复默认', () => {
    const polCleared = makePolicy({ roleplayStarterPrompts: [] })
    expect(resolveStarterPrompts('pure_roleplay', polCleared)).toEqual({
      items: [],
      isCustom: true
    })

    const polReset = makePolicy({ roleplayStarterPrompts: null })
    expect(resolveStarterPrompts('pure_roleplay', polReset)).toEqual({
      items: getDefaultStarterPrompts('pure_roleplay'),
      isCustom: false
    })
  })
})
