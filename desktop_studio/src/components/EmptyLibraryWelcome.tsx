import appIconUrl from '../assets/app-icon.png'
import type { StudioThemeId } from '../types'

export interface WelcomeThemeOption {
  id: StudioThemeId
  shortName: string
  name: string
  swatchBg: string
  swatchAccent: string
}

interface EmptyLibraryWelcomeProps {
  loggedIn: boolean
  username: string | null
  theme: StudioThemeId
  themes: WelcomeThemeOption[]
  onSelectTheme: (id: StudioThemeId) => void
  onOpenSyncLogin: () => void
  onImportLocalBackup: () => void
  onOpenSearchAdd: () => void
  onOpenDiscover: () => void
}

/**
 * 全库为空时在画册主页展示的新手引导卡片：
 * 突出官方品牌识别、手机端数据同步入口与快速建档入口，避免满屏无效筛选控件造成压迫感。
 */
export function EmptyLibraryWelcome({
  loggedIn,
  username,
  theme,
  themes,
  onSelectTheme,
  onOpenSyncLogin,
  onImportLocalBackup,
  onOpenSearchAdd,
  onOpenDiscover
}: EmptyLibraryWelcomeProps) {
  return (
    <div className="empty-welcome-wrap">
      <div className="empty-welcome-card">
        <div className="empty-welcome-hero">
          <img
            className="empty-welcome-icon"
            src={appIconUrl}
            alt="追番喵官方图标"
          />
          <div>
            <h2 className="heading-font empty-welcome-title">
              欢迎使用追番喵桌面版
            </h2>
            <p className="empty-welcome-subtitle">
              与追番喵手机 App 账号及数据完全互通。同步或添加作品后，这里会自动展示你的封面画册。
            </p>
          </div>
        </div>

        <div className="empty-welcome-grid">
          <section className="empty-welcome-pane is-primary">
            <div className="empty-welcome-pane-head">
              <span className="heading-font empty-welcome-pane-title">
                已有手机端记录
              </span>
              <span className={`badge ${loggedIn ? 'badge-vault' : 'badge-accent'}`}>
                {loggedIn ? `已登录 · ${username ?? '云账号'}` : '推荐'}
              </span>
            </div>
            <p className="empty-welcome-pane-desc">
              {loggedIn
                ? `当前已登录「${username ?? '云账号'}」，前往同步页下载云备份即可将手机端记录导进来。`
                : '登录同一个追番喵账号即可拉取手机端云备份，也支持直接导入手机导出的备份包。'}
            </p>
            <div className="empty-welcome-actions">
              <button className="btn btn-primary" onClick={onOpenSyncLogin}>
                {loggedIn ? '前往同步下载云备份' : '登录同步手机端数据'}
              </button>
              <button className="btn" onClick={onImportLocalBackup}>
                导入本地备份包
              </button>
            </div>
          </section>

          <section className="empty-welcome-pane">
            <div className="empty-welcome-pane-head">
              <span className="heading-font empty-welcome-pane-title">
                全新开始使用
              </span>
            </div>
            <p className="empty-welcome-pane-desc">
              直接搜索动画、书籍、游戏或音声加入藏品，也可以先逛逛新番与榜单再顺手收藏。
            </p>
            <div className="empty-welcome-actions">
              <button className="btn" onClick={onOpenSearchAdd}>
                搜索添加作品
              </button>
              <button className="btn" onClick={onOpenDiscover}>
                去「发现」逛新番
              </button>
            </div>
          </section>
        </div>

        <div className="empty-welcome-theme-bar">
          <span className="empty-welcome-theme-label">切换界面风格</span>
          <div className="empty-welcome-theme-list">
            {themes.map((t) => {
              const active = t.id === theme
              return (
                <button
                  key={t.id}
                  type="button"
                  className={`empty-welcome-theme-chip ${active ? 'active' : ''}`}
                  onClick={() => onSelectTheme(t.id)}
                  title={t.name}
                >
                  <span
                    className="empty-welcome-swatch"
                    style={{
                      background: `linear-gradient(135deg, ${t.swatchBg} 50%, ${t.swatchAccent} 50%)`
                    }}
                  />
                  <span>{t.shortName}</span>
                </button>
              )
            })}
          </div>
        </div>
      </div>
    </div>
  )
}
