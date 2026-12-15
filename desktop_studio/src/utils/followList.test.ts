import { expect, it } from 'vitest'
import { header, preview } from './followList'
import { chapters } from './reader'
it('B站标准表、带逗号标题和批内重复不混淆', () => {
  const result = preview(header + '\n"春,夏",md6,ss8,在看,4,12,,2024,动画\n另一个标题,md6,ss8,想看,,,,,动画', [])
  expect(result[0].job.input.externalId).toBe('ss8')
  expect(result[0].title).toBe('春,夏')
  expect(result[0].reason).toBe('')
  expect(result[1].reason).toBeTruthy()
})
it('不从模糊的观看文字推测已看集数', () => {
  const result = preview(
    JSON.stringify({
      data: {
        list: [
          { title: 'A', progress: '看到第 5 集 03:00', season_id: 1 },
          { title: 'B', total_count: 3, completed: 5 }
        ]
      }
    }),
    []
  )
  expect(result.every((r) => r.reason)).toBe(true)
})
it('纯文本清单去重并限制数量', () => {
  expect(preview('甲\n乙\n甲', []).filter((r) => !r.reason)).toHaveLength(2)
  expect(() => preview('甲\n'.repeat(5001), [])).toThrow()
})
it('书籍分章，缺正文时拒绝覆盖已有缓存', () => {
  expect(chapters({ fingerprint: 'a', text: '第一章 初遇\n甲\n第二章\n乙' }).map((c) => c.lines.length)).toEqual([
    2, 2
  ])
  expect(() => chapters({ fingerprint: 'a', text: '   ' })).toThrow()
})

it('明确看完且总集数已知才补全进度，保留弃坑状态', () => {
  const result = preview('标题,状态,总集数\n甲,看完,12\n乙,抛弃,10\n丙,自定义,4', [])
  expect(result[0].job.progress).toBe(12)
  expect(result[1].job.input.status).toBe('弃坑')
  expect(result[1].job.progress).toBe(0)
  expect(result[2].reason).toBeTruthy()
})
