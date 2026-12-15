import { describe, it, expect } from 'vitest'
import { adjustBudget, deviceTier, classifyFrames } from './motionBudget'
describe('device motion budget', () => {
  it('limits large windows, modest CPUs and low memory independently', () => {
    expect(deviceTier({ cores: 12, pixels: 2e6 })).toBe('full')
    expect(deviceTier({ cores: 12, pixels: 8e6 })).toBe('balanced')
    expect(deviceTier({ cores: 12, memory: 4, pixels: 2e6 })).toBe('balanced')
    expect(deviceTier({ cores: 4, pixels: 2e6 })).toBe('balanced')
    expect(deviceTier({ cores: 2, pixels: 2e6 })).toBe('lite')
    expect(deviceTier({ cores: 12, memory: 2, pixels: 2e6 })).toBe('lite')
  })
  it('ignores noise but catches stalls and sustained slow frames', () => {
    expect(classifyFrames([NaN, 0, -1, 10, 16])).toBeNull()
    expect(classifyFrames([420])?.strained).toBe(true)
    expect(classifyFrames([105, 101, 112, 119])?.strained).toBe(true)
    expect(classifyFrames([8, 9, 8, 8, 9, 8])?.smooth).toBe(true)
    expect(classifyFrames([16, 17, 16, 17, 16, 32])?.strained).toBe(false)
    expect(classifyFrames([16, 17, 16, 17, 16, 251])?.strained).toBe(true)
    expect(classifyFrames(Array(12).fill(33))?.strained).toBe(true)
  })
  it('requires two consecutive strains to step down and six smooth bursts to recover within the cap', () => {
    const bad = classifyFrames([410])!,
      good = classifyFrames(Array(24).fill(16.7))!
    expect(adjustBudget(2, 2, 0, bad)).toEqual({ level: 2, streak: -1 })
    expect(adjustBudget(2, 2, -1, good)).toEqual({ level: 2, streak: 1 })
    expect(adjustBudget(2, 2, -1, bad)).toEqual({ level: 1, streak: 0 })
    expect(adjustBudget(0, 2, -1, bad).level).toBe(0)
    expect(adjustBudget(1, 2, 4, good).level).toBe(1)
    expect(adjustBudget(1, 2, 5, good).level).toBe(2)
    expect(adjustBudget(1, 1, 5, good).level).toBe(1)
  })
})
