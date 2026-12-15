import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { renderToStaticMarkup } from 'react-dom/server'
import type { BangumiDiffRow } from '../types'
import { autoFields, autoKey, observe, reason } from '../utils/bangumiMerge'
import { BangumiFieldMerge, mergeFields } from './BangumiFieldMerge'
import { studioApi } from '../api'

vi.mock('../api', () => ({ studioApi: { pushBangumiFields: vi.fn(), pullBangumiSync: vi.fn() } }))
vi.mock('./StudioDialog', () => ({ useStudioDialog: () => ({}) }))
const account = '1/700'
const row: BangumiDiffRow = {
  subjectId: 42, localAnimeId: 7, remoteSubjectType: 2, title: '合成作品', diffKind: 'changed',
  localFields: { status: '在看', rating: 70, progress: 3, tags: ['保留'], comment: '初稿' },
  remoteStatus: '在看', remoteRate10: 7, remoteWatchedEps: 3, remoteTags: ['保留'], remoteComment: '初稿',
  localSummary: '', remoteSummary: '', remoteCoverUrl: '', remoteTotalEps: 12, remoteAirDate: ''
}
const edited = { ...row, localFields: { ...row.localFields!, comment: '新稿' } }
beforeEach(() => {
  const values = new Map<string,string>()
  vi.stubGlobal('localStorage', {
    getItem: (k: string) => values.get(k) ?? null,
    setItem: (k: string,v: string) => values.set(k,v),
    removeItem: (k: string) => values.delete(k)
  })
  observe(account,[row])
})
afterEach(() => { vi.unstubAllGlobals(); vi.resetAllMocks() })

it('单独修改短评可见，展示方向、双方值与隐私提示', () => {
  const html = renderToStaticMarkup(<BangumiFieldMerge account={account} all={[edited]} visible={[edited]} busy={false} execute={vi.fn()} />)
  for (const message of ['新稿','初稿','本机修改','智能合并','以 Bangumi 为准','以 AniMeow 为准','公开收藏']) expect(html).toContain(message)
})
it('默认关闭，账号隔离，未核实上传不推进基线且不自动重放', async () => {
  expect(autoFields(account,edited)).toEqual([])
  localStorage.setItem(autoKey(account,'comment'),'yes')
  expect(autoFields(account,edited)).toEqual(['comment'])
  expect(autoFields('2/700',edited)).toEqual([])
  expect(autoFields(account,{...edited,localFields:{...edited.localFields,comment:''}})).toEqual([])
  vi.mocked(studioApi.pushBangumiFields).mockRejectedValueOnce(Error('待核实'))
  await expect(mergeFields(account,edited,[],['comment'])).rejects.toThrow()
  expect(reason(account,edited,'comment')).toBe('本机修改')
  expect(autoFields(account,edited)).toEqual([])
  await mergeFields(account,edited,[],['comment'])
  expect(reason(account,edited,'comment')).toBe('远端修改')
  expect(studioApi.pushBangumiFields).toHaveBeenLastCalledWith(edited,['comment'],700)
})
it('恢复本机快照后不能将私人内容自动回传', async () => {
  localStorage.setItem(autoKey(account,'comment'),'yes')
  vi.mocked(studioApi.pullBangumiSync).mockResolvedValue(1)
  await mergeFields(account,{...row,restoreRating:edited.localFields!,remoteComment:'新稿'},['comment'],[])
  expect(autoFields(account,edited)).toEqual([])
  expect(reason(account,edited,'comment')).toBe('首次差异')
})
