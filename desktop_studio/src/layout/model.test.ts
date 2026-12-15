import { describe, expect, it } from 'vitest'
import { clean, renderRules, resolve } from './model'
import { exportLayout, importLayout } from './share'
describe('实景编辑与样式交换', () => {
  it('限制尺寸并拒绝额外样式、账号、路径与任意颜色表达式', () => {
    const out = clean({
      global: {
        title: { x: -9999, width: 99999, color: 'url(http://invalid)', content: 'secret' },
        cover: { color: '#abc012' },
        account: { x: 7 }
      },
      'bad{}': { title: { x: 5 } }
    })
    expect(out).toEqual({ global: { title: { x: -600, width: 1600 }, cover: { color: '#abc012' } } })
    expect(renderRules(out.global)).not.toContain('url(')
    expect(() => clean(null)).toThrow()
  })
  it('独立分类按属性覆盖，重置不改其它分类', () => {
    const layout = {
      global: { title: { x: 4, y: 3 } },
      'curator/shelf': { title: { x: 7 } },
      'curator/shelf/movie': { title: { x: 10 } }
    }
    expect(resolve(layout, ['global', 'curator/shelf', 'curator/shelf/movie']).title).toEqual({ x: 10, y: 3 })
    expect(resolve(layout, ['global', 'curator/shelf', 'curator/shelf/anime']).title).toEqual({ x: 7, y: 3 })
    expect(layout.global.title.x).toBe(4)
  })
  it('手机海报墙偏移按分类转换，桌面端往返不裁切', () => {
    const value = importLayout({
      tracker: {
        showCoverRating: false,
        cardTitleSizeSp: 18,
        coverImageOpacity: 0.6,
        visualOffsets: 'anime:poster_wall.title,9,-3;all.cover,110,0;all.secret,9,9'
      }
    })
    expect(value['curator/shelf/anime'].title).toEqual({ x: 9, y: -3 })
    expect(value.global.cover).toEqual({ opacity: 60, x: 96, y: 0 })
    expect(value.global.rating.hidden).toBe(1)
    expect(importLayout(exportLayout(value))).toEqual(value)
    expect(exportLayout(value).tracker.visualOffsets).toContain('anime:poster_wall.title,9,-3')
  })
  it('隐藏覆盖行数样式，恢复后保留排版', () => {
    expect(renderRules({ title: { hidden: 1, lines: 2 } })).toMatch(/display:none!important;}/)
    expect(renderRules({ title: { hidden: 0, lines: 2 } })).not.toContain('display:none')
  })
})
