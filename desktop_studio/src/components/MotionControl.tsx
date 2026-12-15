import { useSyncExternalStore } from 'react'
import { choices, changeMode, listenBudget, readBudget } from '../utils/motionBudget'
export function MotionControl() {
  const { mode, tier, last, system, reduced } = useSyncExternalStore(listenBudget, readBudget)
  return (
    <div className="motion-control">
      <div className="settings-row-label">动效性能 · 当前{tier === 'off' ? '已减弱' : choices[tier]}</div>
      <div className="motion-options" role="group" aria-label="动效性能">
        {(Object.keys(choices) as (keyof typeof choices)[]).map((k) => (
          <button className="btn" key={k} aria-pressed={mode === k} onClick={() => changeMode(k)}>
            {choices[k]}
          </button>
        ))}
      </div>
      <div className="settings-row-hint">
        {system
          ? '系统已要求减少动态效果。'
          : reduced
            ? '已启用减弱动画，关闭后恢复所选模式。'
            : mode === 'auto'
              ? '根据处理器、可用设备信息、窗口像素和实际帧间隔调整。只在操作后短暂采样，数据留在本机。'
              : mode === 'lite'
                ? '保留简短淡入，关闭封面飞入、重排和大范围位移。'
                : mode === 'balanced'
                  ? '缩短过渡，限制同时移动的卡片数，关闭整页快照。'
                  : '保留封面、重排和页面连续过渡。'}
      </div>
      {last && tier !== 'off' && (
        <small>
          上次交互 · 帧间隔 P95 {last.p95} ms · 慢帧 {last.slow} / {last.total}
        </small>
      )}
    </div>
  )
}
