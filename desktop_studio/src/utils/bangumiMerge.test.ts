import { expect, it } from 'vitest'
import { canPush, classify, differences, value } from './bangumiMerge'
import type { BangumiDiffRow } from '../types'

it('只修改短评或清空标签也能识别，顺序不影响标签', () => {
  const row = {localFields: {status:'在看',progress:1,rating:80,tags:['a','b'],comment:'旧'},
    remoteStatus:'在看',remoteWatchedEps:1,remoteRate10:8,remoteTags:['b','a'],remoteComment:'新'} as BangumiDiffRow
  expect(differences(row)).toEqual(['comment'])
  expect(differences({...row, remoteComment:'旧',remoteTags:[]})).toEqual(['tags'])
  expect(value({...row.localFields!,grade:'A'},'rating')).toBe('A')
})
it('三方比较识别删除、修改和冲突', () => {
  expect(classify('旧','','旧')).toBe('远端修改')
  expect(classify('新','旧','旧')).toBe('本机修改')
  expect(classify('新','另','旧')).toBe('双方冲突')
  expect(classify('新','另')).toBe('首次差异')
  expect(classify('新','新')).toBe('一致')
})

it('真人影视允许四项字段，保留分集进度与非整数评分', () => {
  const row = {remoteSubjectType:6,localFields:{rating:80,status:'在看'}} as BangumiDiffRow
  expect(canPush({...row,localFields:{...row.localFields!,status:'个人归档'}},'status')).toBe(false)
  for (const key of ['status','rating','tags','comment'] as const) expect(canPush(row,key)).toBe(true)
  expect(canPush(row,'progress')).toBe(false)
  expect(canPush({...row,remoteSubjectType:2},'progress')).toBe(true)
  expect(canPush({...row,remoteSubjectType:1},'status')).toBe(false)
  expect(canPush({...row,localFields:{...row.localFields!,rating:85}},'rating')).toBe(false)
})
