import { studioApi } from '../api'
import type { CanvasCustomState, UniverseGraph, UniverseMode } from '../types'

export function createUniverseGraphLoader(
  setLoading: (loading: boolean) => void,
  publish: (graph: UniverseGraph, custom: CanvasCustomState) => void,
  getActiveMode: () => UniverseMode
) {
  let latestRequest = 0
  return async (targetMode: UniverseMode) => {
    if (targetMode !== getActiveMode()) return
    const request = ++latestRequest
    const isCurrent = () => request === latestRequest && targetMode === getActiveMode()
    setLoading(true)
    try {
      const [g, custom] = await Promise.all([
        studioApi.queryUniverseGraph(targetMode),
        studioApi.loadCanvasCustom(targetMode).catch(() => ({ nodes: [], edges: [] }))
      ])
      if (isCurrent()) publish(g, custom)
    } finally {
      if (isCurrent()) setLoading(false)
    }
  }
}
