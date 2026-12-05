import { describe, expect, it } from 'vitest'
import { reachedWatchThreshold } from './useAutoMarkEpisode'

function ranges(...values: [number, number][]): TimeRanges {
  return { length: values.length, start: i => values[i][0], end: i => values[i][1] }
}

describe('播放覆盖自动记集', () => {
  it('仅在实际播过 90% 时达到阈值，忽略拖动造成的空档', () => {
    expect(reachedWatchThreshold(ranges([0, 10], [96, 100]), 100)).toBe(false)
    expect(reachedWatchThreshold(ranges([0, 45], [50, 95]), 100)).toBe(true)
    expect(reachedWatchThreshold(ranges([0, 89.5]), 100)).toBe(false)
  })
  it('忽略太短及没有完整时长的片段', () => {
    expect(reachedWatchThreshold(ranges([0, 15]), 15)).toBe(false)
    expect(reachedWatchThreshold(ranges([0, 100]), Infinity)).toBe(false)
  })
})
