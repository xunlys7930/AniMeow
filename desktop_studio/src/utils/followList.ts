import type { CuratorItem } from '../types'
export const header = '标题,媒体编号,季度编号,状态,已完整看完的正片数,总集数,原进度说明,年份,类型'
const alias: Record<string, string[]> = {
  标题: ['title', 'name', '作品名', '名称'],
  媒体编号: ['media_id', 'mediaId'],
  季度编号: ['season_id', 'seasonId'],
  状态: ['status', 'follow_status'],
  已完整看完的正片数: ['completed', '已看集数', 'watchedEpisodes'],
  总集数: ['total', 'totalEpisodes', 'total_count'],
  原进度说明: ['progress', '进度说明'],
  年份: ['year'],
  类型: ['type', 'kind']
}
export function readSheet(raw: string): string[][] {
  const text = raw.trim().replace(/^\uFEFF/, '')
  if (!text) return []
  if (text.length > 4_000_000) throw Error('清单过大，请分批导入')
  if (/^[\[{]/.test(text)) {
    const obj = JSON.parse(text)
    const rows: unknown[] = Array.isArray(obj) ? obj : (obj.data?.list ?? obj.list ?? obj.items)
    if (!Array.isArray(rows)) throw Error('找不到作品列表')
    return [
      header.split(','),
      ...rows.map((r) =>
        header.split(',').map((label) => {
          if (typeof r === 'string') return label === '标题' ? r : ''
          if (!r || typeof r !== 'object') return ''
          const fields = r as Record<string, unknown>
          const key = [label, ...alias[label]].find((name) => Object.hasOwn(fields, name))
          return key ? String(fields[key] ?? '') : ''
        })
      )
    ]
  }
  const first = text.split(/\r?\n/, 1)[0]
  const sep = first.includes('\t') ? '\t' : ','
  if (!first.split(sep).some((s) => ['标题', ...alias.标题].includes(s.replaceAll('"', '').trim())))
    return [['标题'], ...text.split(/\r?\n/).map((line) => [line])]
  const rows: string[][] = []
  let line: string[] = [],
    cell = '',
    quoted = false
  for (let i = 0; i <= text.length; i++) {
    const ch = text[i] ?? '\n'
    if (ch === '"') {
      if (quoted && text[i + 1] === '"') {
        cell += '"'
        i++
      } else quoted = !quoted
    } else if (!quoted && (ch === sep || ch === '\n')) {
      line.push(cell.trim())
      cell = ''
      if (ch === '\n') {
        if (line.some(Boolean)) rows.push(line)
        line = []
      }
    } else if (ch !== '\r') cell += ch
  }
  if (quoted) throw Error('引号没有闭合，请检查清单')
  return rows
}
const normalize = (s: string) => s.normalize('NFKC').replace(/\s/g, '').toLowerCase()
export function preview(raw: string, items: CuratorItem[]) {
  const [keys, ...rows] = readSheet(raw)
  if (!keys) return []
  if (new Set(keys).size !== keys.length || keys.length > 64 || rows.length > 5000)
    throw Error('列名不能重复，最多 64 列、5000 部')
  const known = new Set(items.map((it) => normalize(it.title)))
  const linked = new Set(items.filter((it) => it.externalSource === 'bilibili').map((it) => it.externalId))
  const indices = header.split(',').map((k) => keys.findIndex((s) => [k, ...alias[k]].includes(s)))
  return rows.map((cells, index) => {
    const [title, media, season, rawStatus, done, total, hint, year, format] = indices.map(
      (i) => cells[i]?.trim() ?? ''
    )
    const status =
      ({ 1: '想看', 2: '在看', 3: '看完', 看过: '看完', 抛弃: '弃坑' } as Record<string, string>)[rawStatus] ||
      rawStatus ||
      '想看'
    const kind = ['真人影视', '电视剧', '电影', '特摄', 'live_action'].includes(format)
      ? 'live_action'
      : ['书籍', 'book', '小说', '漫画'].includes(format)
        ? 'book'
        : 'anime'
    const externalId = season ? 'ss' + season.replace(/^ss/, '') : media ? 'md' + media.replace(/^md/, '') : ''
    const count = Number(total),
      progress = done ? Number(done) : status === '看完' && !hint ? count : 0
    let reason = ''
    if (!title || title.length > 256 || /^[=]|:\/\/|[\u0000-\u001f]/.test(title) || cells.length > keys.length)
      reason = '标题或列数异常'
    else if (externalId && !/^(md|ss)[1-9]\d{0,19}$/.test(externalId)) reason = '编号格式有误'
    else if (!['想看', '在看', '看完', '搁置', '弃坑'].includes(status)) reason = '状态需核对'
    else if (
      ![done, total].every((n) => /^\d*$/.test(n) && Number(n) <= 100000) ||
      (count && progress > count) ||
      (status === '看完' && count && done && progress !== count) ||
      (progress && status === '想看')
    )
      reason = '集数需核对'
    else if (known.has(normalize(title)) || (externalId && linked.has(externalId))) reason = '已有或重名'
    else if (kind === 'book' && externalId) reason = '书籍不能关联番剧编号'
    else if (hint && !done) reason = '请填写已完整看完的正片数'
    else if (
      format &&
      ![
        '动画',
        '番剧',
        '国创',
        'anime',
        '真人影视',
        '电视剧',
        '电影',
        '特摄',
        'live_action',
        '书籍',
        'book',
        '小说',
        '漫画'
      ].includes(format)
    )
      reason = '类型需核对'
    if (!reason) {
      known.add(normalize(title))
      if (externalId) linked.add(externalId)
    }
    return {
      index,
      title,
      reason,
      hint,
      job: {
        op: 'add',
        input: {
          title,
          kind,
          status,
          totalEpisodes: count,
          releaseDate: /^\d{4}$/.test(year) ? year : undefined,
          externalSource: externalId ? 'bilibili' : undefined,
          externalId: externalId || undefined,
          mediaFormat: format || undefined
        },
        progress
      }
    }
  })
}
