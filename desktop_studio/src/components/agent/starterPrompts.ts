import type { AgentPersonaMode, AgentPolicyConfig, AgentStarterPrompt } from '../../types'

export const MAX_STARTER_PROMPTS_PER_MODE = 12

export const DEFAULT_ASSISTANT_STARTER_PROMPTS: AgentStarterPrompt[] = [
  {
    id: 'default_asst_tidy',
    tag: '体检整理',
    title: '整理重复与同系列作品',
    desc: '扫描疑似重复条目、可归并的同系列与待补全资料',
    prompt: '/整理',
    slash: '/整理'
  },
  {
    id: 'default_asst_fill',
    tag: '补全资料',
    title: '批量补全封面与简介',
    desc: '筛出缺封面、缺开播日或标签的作品并一键在线补全',
    prompt: '帮我筛出藏品库里缺封面、缺少开播日期或标签的作品，列成清单并按需在线补全',
    slash: null
  },
  {
    id: 'default_asst_rec',
    tag: '个性推荐',
    title: '按我的口味推 5 部新作',
    desc: '结合高分记录与偏好避开已看，推荐合胃口的作品',
    prompt: '/推番',
    slash: '/推番'
  },
  {
    id: 'default_asst_char',
    tag: '角色档案',
    title: '补全角色资料与关系网',
    desc: '为常看作品拉取角色、声优并整理人物关系图谱',
    prompt: '看看我常看的高分作品里哪些还没整理角色档案，帮我补全主要角色、声优和人物关系',
    slash: null
  },
  {
    id: 'default_asst_card',
    tag: '建角色卡',
    title: '创建专属聊天卡或助手卡',
    desc: '结合本地角色档案定制纯扮演聊天卡或带人设的管库助手',
    prompt: '我想新建一张自定义人设卡，先问问我要做纯扮演聊天卡还是带人设的管库助手卡，以及想选哪位角色',
    slash: null
  },
  {
    id: 'default_asst_import',
    tag: '清单导入',
    title: '整理本地表格与追番清单',
    desc: '上传表格或文本清单，自动去重匹配并批量预览入库',
    prompt: '我想把本地表格或追番清单整理入库，请告诉我怎么上传文件以及会如何自动去重匹配',
    slash: null
  }
]

export const DEFAULT_ROLEPLAY_STARTER_PROMPTS: AgentStarterPrompt[] = [
  {
    id: 'default_rp_greet',
    tag: '打个招呼',
    title: '先打个招呼吧',
    desc: '自然开场，直接进入角色对话',
    prompt: '嘿，在忙吗？过来陪我聊会儿天吧。',
    slash: null
  },
  {
    id: 'default_rp_daily',
    tag: '聊聊近况',
    title: '说说今天发生的事',
    desc: '轻松分享日常，看看对方会怎么回应',
    prompt: '今天忙完总算闲下来了，你那边怎么样？',
    slash: null
  },
  {
    id: 'default_rp_vent',
    tag: '随口吐槽',
    title: '陪我一起吐槽两句',
    desc: '找个懂你的角色一起吐槽解闷',
    prompt: '刚遇到一件有点无语的事，想找你吐槽两句。',
    slash: null
  },
  {
    id: 'default_rp_story',
    tag: '聊点剧情',
    title: '无剧透聊聊你的故事',
    desc: '围绕当前已看进度聊聊角色与名场面',
    prompt: '最近又想起你们的故事了，咱们不剧透后面的发展，聊聊你印象最深的事吧。',
    slash: null
  }
]

export function getDefaultStarterPrompts(mode: AgentPersonaMode): AgentStarterPrompt[] {
  return mode === 'pure_roleplay'
    ? DEFAULT_ROLEPLAY_STARTER_PROMPTS.map((item) => ({ ...item }))
    : DEFAULT_ASSISTANT_STARTER_PROMPTS.map((item) => ({ ...item }))
}

export function resolveStarterPrompts(
  mode: AgentPersonaMode,
  policy: AgentPolicyConfig | null | undefined
): { items: AgentStarterPrompt[]; isCustom: boolean } {
  const customList =
    mode === 'pure_roleplay' ? policy?.roleplayStarterPrompts : policy?.assistantStarterPrompts
  if (Array.isArray(customList)) {
    return { items: customList, isCustom: true }
  }
  return { items: getDefaultStarterPrompts(mode), isCustom: false }
}
