import { useEffect, useState } from 'react'
import { studioApi } from '../api'
import { listenAgentWindowState, type AgentWindowState } from '../utils/popout'

export function subscribeAgentWindowState(setAgentWindowState: (state: AgentWindowState) => void) {
  let unlisten: (() => void) | null = null
  let disposed = false
  let eventRevision = 0
  void listenAgentWindowState((state) => {
    eventRevision += 1
    if (!disposed) setAgentWindowState(state)
  }).then(async (stopListening) => {
    if (disposed) {
      stopListening()
      return
    }
    unlisten = stopListening
    const requestedAt = eventRevision
    const state = await studioApi.getAgentWindowState()
    if (!disposed && eventRevision === requestedAt) setAgentWindowState(state)
  }).catch((err) => {
    if (!disposed) console.warn('[App] 获取 AI 窗口状态失败:', err)
  })
  return () => {
    disposed = true
    unlisten?.()
  }
}

export function useAgentWindowState(): AgentWindowState {
  const [state, setState] = useState<AgentWindowState>('closed')
  useEffect(() => subscribeAgentWindowState(setState), [])
  return state
}
