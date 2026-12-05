import { describe, expect, it, vi } from 'vitest'
import { studioApi } from '../api'
import type { UniverseGraph, UniverseMode } from '../types'
import { createUniverseGraphLoader } from './universeGraphLoader'

function pendingGraph(mode: UniverseMode) {
  let finish!: () => void
  const value = { mode, nodes: [], edges: [] } satisfies UniverseGraph
  const promise = new Promise<UniverseGraph>((resolve) => {
    finish = () => resolve(value)
  })
  return { value, finish, promise }
}

describe('universe graph loading', () => {
  it('keeps the newer mode when the previous mode replies last', async () => {
    const previous = pendingGraph('ip')
    const current = pendingGraph('seiyuu')
    const query = vi.spyOn(studioApi, 'queryUniverseGraph')
      .mockReturnValueOnce(previous.promise)
      .mockReturnValueOnce(current.promise)
    const custom = { nodes: [], edges: [] }
    const readCustom = vi.spyOn(studioApi, 'loadCanvasCustom').mockResolvedValue(custom)
    const setLoading = vi.fn()
    const publish = vi.fn()
    let mode: UniverseMode = 'ip'
    const load = createUniverseGraphLoader(setLoading, publish, () => mode)
    try {
      const oldRequest = load('ip')
      mode = 'seiyuu'
      const currentRequest = load('seiyuu')
      await load('ip')
      expect(query).toHaveBeenCalledTimes(2)
      current.finish()
      await currentRequest
      previous.finish()
      await oldRequest
      expect(publish.mock.calls).toEqual([[current.value, custom]])
      expect(setLoading.mock.calls).toEqual([[true], [true], [false]])
    } finally {
      query.mockRestore()
      readCustom.mockRestore()
    }
  })
})
