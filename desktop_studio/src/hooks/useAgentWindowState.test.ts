import { describe, expect, it, vi } from 'vitest'
import { studioApi } from '../api'
import * as popout from '../utils/popout'
import { subscribeAgentWindowState } from './useAgentWindowState'

describe('assistant window state subscription', () => {
  it('keeps the event state when an older initial snapshot arrives late', async () => {
    let finishSnapshot!: (value: popout.AgentWindowState) => void
    const snapshot = new Promise<popout.AgentWindowState>((resolve) => {
      finishSnapshot = resolve
    })
    let emit!: (value: popout.AgentWindowState) => void
    const unlisten = vi.fn()
    const listener = vi.spyOn(popout, 'listenAgentWindowState').mockImplementation(async (handler) => {
      emit = handler
      return unlisten
    })
    const read = vi.spyOn(studioApi, 'getAgentWindowState').mockReturnValue(snapshot)
    const notify = vi.fn()
    const dispose = subscribeAgentWindowState(notify)
    try {
      await Promise.resolve()
      expect(read).toHaveBeenCalledOnce()
      emit('floating')
      finishSnapshot('closed')
      await snapshot
      expect(notify.mock.calls).toEqual([['floating']])
    } finally {
      dispose()
      listener.mockRestore()
      read.mockRestore()
    }
    expect(unlisten).toHaveBeenCalledOnce()
  })

  it('releases a late listener after disposal and skips the initial read', async () => {
    let finishListening!: (stop: () => void) => void
    const listening = new Promise<() => void>((resolve) => {
      finishListening = resolve
    })
    const listener = vi.spyOn(popout, 'listenAgentWindowState').mockReturnValue(listening)
    const read = vi.spyOn(studioApi, 'getAgentWindowState')
    const stop = vi.fn()
    try {
      const dispose = subscribeAgentWindowState(vi.fn())
      dispose()
      finishListening(stop)
      await listening
      expect(stop).toHaveBeenCalledOnce()
      expect(read).not.toHaveBeenCalled()
    } finally {
      listener.mockRestore()
      read.mockRestore()
    }
  })
})
