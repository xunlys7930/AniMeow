import type { PublicCloudSessionInfo } from '../types'

export const CLOUD_SESSION_CHANGED_EVENT = 'animeow:cloud-session-changed'

/** 在主窗口内广播云端会话状态变更，让顶栏与同步页保持一致。 */
export function emitCloudSessionChanged(session: PublicCloudSessionInfo): void {
  window.dispatchEvent(
    new CustomEvent<PublicCloudSessionInfo>(CLOUD_SESSION_CHANGED_EVENT, {
      detail: session
    })
  )
}
