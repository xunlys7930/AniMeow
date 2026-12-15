import { expect, it } from 'vitest'
import { visibleBounds } from './useStudioWindow'
it('屏幕移除回退默认值，副屏及高缩放保留可见标题栏', () => {
  const a = { x: -100, y: 700, width: 1000, height: 620 }
  const monitor = { position: { x: -1920, y: 0 }, size: { width: 1920, height: 1080 }, scaleFactor: 1.5 }
  expect(visibleBounds(a, [])).toBeUndefined()
  expect(visibleBounds({ ...a, width: Infinity }, [monitor])).toBeUndefined()
  expect(visibleBounds(a, [monitor])).toEqual({ x: -1290, y: 240, width: 1290, height: 840 })
})
