import { describe, expect, it, vi } from 'vitest'
import { createBangumiPushControl, pushBangumiRows } from '../utils/bangumiPushBatch'

const rows = [1, 2, 3].map(subjectId => ({ subjectId, localAnimeId: subjectId, title: `动画 ${subjectId}` }))

describe('批量上报 Bangumi', () => {
  it('部分失败后继续提交，重试只触达失败项', async () => {
    const push = vi.fn(async (row: { subjectId: number }) => {
      if (row.subjectId === 2) throw '收藏已提交，集数同步失败'
    })
    const first = await pushBangumiRows(rows, push)
    expect(push.mock.calls.map(([row]) => row.subjectId)).toEqual([1, 2, 3])
    expect(first).toEqual({ succeeded: 2, ended: 'completed', issues: [{ row: rows[1], message: '收藏已提交，集数同步失败' }] })

    const retry = vi.fn(async () => {})
    expect(await pushBangumiRows(first.issues.map(issue => issue.row), retry)).toEqual({ succeeded: 1, issues: [], ended: 'completed' })
    expect(retry.mock.calls).toEqual([[rows[1]]])
  })

  it.each(['HTTP 429：同步请求过于频繁', '收藏已提交，集数同步失败：Bangumi 账号已变化'])('全局限制时暂缓后续作品（%s）', async message => {
    const push = vi.fn(async (row: { subjectId: number }) => {
      if (row.subjectId === 2) throw new Error(message)
    })
    const result = await pushBangumiRows(rows, push, undefined, undefined, 1)
    expect(push.mock.calls.map(([row]) => row.subjectId)).toEqual([1, 2])
    expect(result).toEqual({
      succeeded: 1,
      ended: 'blocked',
      issues: [{ row: rows[1], message }, { row: rows[2], message: '本次尚未提交', skipped: true }]
    })
  })

  it('当前作品处理完才暂停，继续后从下一部开始并保留进度', async () => {
    const control = createBangumiPushControl()
    const submit = vi.fn(async () => {
      if (submit.mock.calls.length === 1) {
        control.setMode('paused')
        await firstRequest
      }
    })
    let finishFirst!: () => void
    const firstRequest = new Promise<void>(resolve => { finishFirst = resolve })
    const report = vi.fn()
    const batch = pushBangumiRows(rows, submit, control, report, 1)
    await vi.waitFor(() => expect(report).toHaveBeenLastCalledWith(expect.objectContaining({ current: rows[0], succeeded: 0, issues: [] })))
    finishFirst()
    await vi.waitFor(() => expect(report).toHaveBeenLastCalledWith(expect.objectContaining({ current: null, succeeded: 1, issues: [] })))
    expect(submit.mock.calls).toEqual([[rows[0]]])

    control.setMode('running')
    expect(await batch).toEqual({ succeeded: 3, issues: [], ended: 'completed' })
    expect(submit.mock.calls).toEqual(rows.map(row => [row]))
  })

  it.each(['running', 'paused'] as const)('从 %s 停止后只完成正在提交的作品', async mode => {
    const control = createBangumiPushControl()
    let finishCurrent!: () => void
    const currentRequest = new Promise<void>(resolve => { finishCurrent = resolve })
    const submit = vi.fn(() => currentRequest)
    const report = vi.fn()
    const batch = pushBangumiRows(rows, submit, control, report, 1)
    await vi.waitFor(() => expect(submit.mock.calls).toEqual([[rows[0]]]))
    if (mode === 'paused') {
      control.setMode('paused')
      finishCurrent()
      await vi.waitFor(() => expect(report).toHaveBeenLastCalledWith(expect.objectContaining({ current: null, succeeded: 1, issues: [] })))
    }
    control.setMode('stopped')
    control.setMode('running')
    finishCurrent()
    expect(await batch).toEqual({
      succeeded: 1,
      ended: 'stopped',
      issues: rows.slice(1).map(row => ({ row, message: '本次尚未提交', skipped: true }))
    })
    expect(submit.mock.calls).toEqual([[rows[0]]])
  })

  it('全局错误能结束已请求暂停的批次', async () => {
    const control = createBangumiPushControl()
    const submit = vi.fn(async () => {
      control.setMode('paused')
      throw new Error('HTTP 429：同步请求过于频繁')
    })
    const result = await pushBangumiRows(rows, submit, control)
    expect(result.ended).toBe('blocked')
    expect(result.issues.map(issue => Boolean(issue.skipped))).toEqual([false, true, true])
    expect(submit.mock.calls).toEqual([[rows[0]]])
  })
})

it('最多四部并行，暂停期间收齐乱序结果，停止后不发新请求', async () => {
  const control = createBangumiPushControl()
  const work = Array.from({ length: 8 }, (_, index) => ({ ...rows[0], subjectId: index + 1 }))
  const finish: Array<() => void> = []
  const report = vi.fn()
  const batch = pushBangumiRows(work, () => new Promise<void>(resolve => finish.push(resolve)), control, report)
  expect(finish).toHaveLength(4)
  control.setMode('paused')
  finish[3]()
  await vi.waitFor(() => expect(report.mock.lastCall?.[0].completed).toEqual(new Set([4])))
  expect(finish).toHaveLength(4)
  control.setMode('stopped')
  finish.forEach(done => done())
  const result = await batch
  expect(result.succeeded).toBe(4)
  expect(result.issues.map(item => item.row)).toEqual(work.slice(4))
})

it('并行限频后只结算在途请求，重复编号不会同时写入', async () => {
  const push = vi.fn(async (row: { subjectId: number }) => {
    if (row.subjectId === 2) throw new Error('HTTP 429')
  })
  const result = await pushBangumiRows([...rows, rows[0]], push)
  expect(push).toHaveBeenCalledTimes(3)
  expect(result.ended).toBe('blocked')
  expect(result.succeeded).toBe(2)
  expect(result.issues.map(issue => issue.skipped)).toEqual([undefined, true])
})

it('73 部混合批次中一部待核实，不重放且保留其它进度',async()=>{
  const jobs=Array.from({length:73},(_,i)=>({subjectId:i+1,localAnimeId:i+1,title:'合成作品'+i}))
  const seen:number[]=[]
  const result=await pushBangumiRows(jobs,async row=>{seen.push(row.subjectId);if(row.subjectId===12)throw Error('待核实')})
  expect(result.succeeded).toBe(72)
  expect(new Set(seen).size).toBe(73)
  expect(seen).toHaveLength(73)
  expect(result.issues.map(i=>i.row.subjectId)).toEqual([12])
})
