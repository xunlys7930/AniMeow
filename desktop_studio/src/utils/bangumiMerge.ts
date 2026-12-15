import type { BangumiDiffRow, BangumiFields } from '../types'

export const labels = { status: '状态', rating: '评分', progress: '集数', tags: '标签', comment: '短评' }
export type Field = keyof typeof labels
export const keys = Object.keys(labels) as Field[]
export type Direction = 'pull' | 'push' | 'skip'
export type Decisions = Record<string, Direction>
export function remote(row: BangumiDiffRow): BangumiFields {
  return { status: row.remoteStatus, rating: row.remoteRate10 ? row.remoteRate10 * 10 : null,
    progress: row.remoteWatchedEps, tags: row.remoteTags, comment: row.remoteComment }
}
export function value(data: BangumiFields, field: Field) {
  if (field === 'tags') return JSON.stringify([...data.tags].sort())
  if (field === 'rating') return data.grade || (data.rating ? String(data.rating / 10) : '')
  if (field === 'status' && data.status === '想看') return '未看'
  return String(data[field])
}
export function classify(local: string, other: string, base?: string) {
  if (local === other) return '一致'
  if (base === undefined) return '首次差异'
  if (local === base) return '远端修改'
  if (other === base) return '本机修改'
  return '双方冲突'
}
export function differences(row: BangumiDiffRow) {
  return keys.filter(k => row.localFields && value(row.localFields, k) !== value(remote(row), k))
}
export function id(row: BangumiDiffRow, k: Field) {
  return [row.subjectId, row.localAnimeId, k].join('/')
}
export function canPush(row: BangumiDiffRow, k: Field) {
  const local = row.localFields!
  return !!local && (k!=='status'||['未看','想看','在看','看完','搁置','弃坑','抛弃'].includes(local.status)) && (row.remoteSubjectType === 2 || (row.remoteSubjectType === 6 && k !== 'progress')) && (k !== 'rating' || (!local.grade && (local.rating ?? 0) % 10 === 0))
}
export function reason(account: string, row: BangumiDiffRow, k: Field) {
  const base = localStorage.getItem('bgm.base.' + account + '/' + id(row, k))
  return classify(value(row.localFields!, k), value(remote(row), k), base ?? undefined)
}
export function observe(account: string, rows: BangumiDiffRow[]) {
  for (const row of rows) {
    if (!row.localFields || row.diffKind !== 'changed') continue
    for (const k of keys) {
      const current = value(row.localFields, k)
      if (current === value(remote(row), k)) {
        localStorage.setItem('bgm.base.' + account + '/' + id(row, k), current)
        localStorage.removeItem('bgm.pending.' + account + '/' + id(row,k))
      }
    }
  }
  return rows.filter(row => row.diffKind !== 'changed' || differences(row).length)
}
export function smart(account: string, row: BangumiDiffRow, k: Field): Direction {
  const change = reason(account, row, k)
  if (row.remoteSubjectType === 6 && k === 'progress') return 'skip'
  if (change === '远端修改') return 'pull'
  if (change === '本机修改' && canPush(row, k)) return 'push'
  return 'skip'
}
export function autoKey(account: string, k: Field) { return 'bgm.auto.' + account + '/' + k }
export function autoFields(account: string, row: BangumiDiffRow) {
  return differences(row).filter(k => (k === 'comment' || k === 'tags') &&
    localStorage.getItem(autoKey(account, k)) === 'yes' && smart(account, row, k) === 'push' &&
    !!row.localFields![k].length && localStorage.getItem('bgm.pending.' + account + '/' + id(row,k)) === null)
}
