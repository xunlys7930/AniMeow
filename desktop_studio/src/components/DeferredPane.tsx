import { Component, Suspense, type ReactNode } from 'react'

// A failed optional workspace must not tear down the library or an open draft.
export class DeferredPane extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false }
  static getDerivedStateFromError() {
    return { failed: true }
  }
  componentDidCatch(error: Error) {
    console.error('[Studio] 打开工作区失败', error)
  }
  render() {
    if (this.state.failed)
      return (
        <div className="studio-pane-wait" role="alert">
          页面加载失败，请保存其他工作后重新打开窗口。
        </div>
      )
    return (
      <Suspense
        fallback={
          <div role="status" className="studio-pane-wait">
            正在打开…
          </div>
        }
      >
        {this.props.children}
      </Suspense>
    )
  }
}
