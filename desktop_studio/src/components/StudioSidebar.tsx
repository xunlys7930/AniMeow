import React, { memo, useEffect, useMemo, useRef, useState } from 'react'
import appIconUrl from '../assets/app-icon.png'
import { useSlidingIndicator } from '../hooks/useSlidingIndicator'
import type { DesktopSettings } from '../types'
import {
  selectSidebarSeries,
  type CarrierFilter,
  type LibraryCountsSummary,
  type SmartFilter
} from '../utils/curatorFilters'
import type { MaintenanceSection } from './LibraryMaintenanceModal'

interface StudioSidebarProps {
  showSidebar: boolean
  hasBootstrapped: boolean
  activeTab: string
  carrierFilter: CarrierFilter
  smartFilter: SmartFilter
  seriesFilter: string | null
  counts: LibraryCountsSummary
  shortcuts: DesktopSettings['shortcuts']
  feedbackOpen: boolean
  settingsOpen: boolean
  onDragMouseDown: (e: React.MouseEvent<HTMLElement>) => void
  onCollapseSidebar: () => void
  onSelectCarrier: (carrier: CarrierFilter) => void
  onToggleSmartFilter: (filter: Exclude<SmartFilter, 'none'>) => void
  onResetSmartFilter: () => void
  onToggleSeriesFilter: (seriesName: string) => void
  onClearSeriesFilter: () => void
  onOpenMaintenance: (section: MaintenanceSection) => void
  onOpenQuickCapture: () => void
  onOpenManual: () => void
  onOpenFeedback: () => void
  onOpenSettings: () => void
}

/** 左侧藏品筛选侧栏：承载载体分类树、快捷筛选、系列列表及底部固定管理与工具入口。 */
export const StudioSidebar: React.FC<StudioSidebarProps> = memo(function StudioSidebar({
  showSidebar,
  hasBootstrapped,
  activeTab,
  carrierFilter,
  smartFilter,
  seriesFilter,
  counts,
  shortcuts,
  feedbackOpen,
  settingsOpen,
  onDragMouseDown,
  onCollapseSidebar,
  onSelectCarrier,
  onToggleSmartFilter,
  onResetSmartFilter,
  onToggleSeriesFilter,
  onClearSeriesFilter,
  onOpenMaintenance,
  onOpenQuickCapture,
  onOpenManual,
  onOpenFeedback,
  onOpenSettings
}) {
  const [seriesSearch, setSeriesSearch] = useState<string>('')
  const [seriesSectionOpen, setSeriesSectionOpen] = useState<boolean>(true)
  const [smartSectionOpen, setSmartSectionOpen] = useState<boolean>(false)
  const smartSectionUserToggledRef = useRef<boolean>(false)
  const hasAutoExpandedSidebarRef = useRef<boolean>(false)
  const [bookSubmenuOpen, setBookSubmenuOpen] = useState<boolean>(false)
  const [seriesSidebarLimit, setSeriesSidebarLimit] = useState<number>(8)
  const carrierGroupRef = useRef<HTMLDivElement | null>(null)
  const smartGroupRef = useRef<HTMLDivElement | null>(null)

  const carrierIndicator = useSlidingIndicator(
    carrierGroupRef,
    '.tree-item.active',
    [activeTab, carrierFilter, seriesFilter, bookSubmenuOpen, counts.total],
    { axis: 'y', stretchOnMove: true }
  )
  const smartIndicator = useSlidingIndicator(
    smartGroupRef,
    '.tree-item.active',
    [smartSectionOpen, smartFilter],
    { axis: 'y', stretchOnMove: true }
  )

  useEffect(() => {
    if (!hasBootstrapped || hasAutoExpandedSidebarRef.current) return
    hasAutoExpandedSidebarRef.current = true
    if (counts.total > 0 && !smartSectionUserToggledRef.current) {
      setSmartSectionOpen(true)
    }
  }, [hasBootstrapped, counts.total])

  const { matched: matchedSidebarSeries, visible: visibleSidebarSeries } = useMemo(
    () =>
      selectSidebarSeries(
        counts.allSeries,
        seriesSearch,
        seriesSidebarLimit,
        seriesFilter
      ),
    [counts.allSeries, seriesSearch, seriesSidebarLimit, seriesFilter]
  )

  return (
    <aside
      className={`studio-sidebar ${showSidebar ? 'is-open' : 'is-collapsed'}`}
      aria-hidden={!showSidebar}
    >
      <div className="studio-sidebar-inner">
        <div
          className="sidebar-masthead"
          onMouseDown={onDragMouseDown}
          title="按住可拖动窗口 · 双击切换最大化"
        >
          <div className="brand-lockup">
            <img className="brand-app-icon" src={appIconUrl} alt="追番喵" />
            <div className="brand-titles">
              <span className="brand-cn">追番喵</span>
              <span className="brand-en">ANIMEOW</span>
            </div>
          </div>
          <button
            className="sidebar-collapse-btn"
            onClick={onCollapseSidebar}
            title="折叠侧边栏 (Ctrl+B)"
          >
            «
          </button>
        </div>

        <div className="sidebar-scroll">
          <div>
            <div className="tree-group-title">
              <span>藏品分类</span>
            </div>
            <div
              ref={carrierGroupRef}
              className={`tree-pill-group ${carrierIndicator.box ? 'has-sliding-pill' : ''}`}
            >
              {carrierIndicator.box && (
                <span
                  ref={carrierIndicator.indicatorRef}
                  className="sliding-pill tree-sliding-pill"
                  aria-hidden="true"
                  style={{
                    width: carrierIndicator.box.width,
                    height: carrierIndicator.box.height,
                    transform: `translate3d(${carrierIndicator.box.left}px, ${carrierIndicator.box.top}px, 0)`
                  }}
                />
              )}
              {(
                [
                  ['all', '全部藏品', counts.total, false],
                  ['anime', '动画番剧', counts.anime, false],
                  ['book', '轻小说与漫画', counts.book, false],
                  ['book:novel', '小说 / 轻小说', counts.bookNovel, true],
                  ['book:manga', '漫画', counts.bookManga, true],
                  ['book:other', '其他', counts.bookOther, true],
                  ['game', 'Galgame 与游戏', counts.game, false],
                  ['audio', '音声与 ASMR', counts.audio, false]
                ] as const
              )
                .filter(([, , , indented]) => !indented || bookSubmenuOpen || carrierFilter.startsWith('book:'))
                .map(([key, label, cnt, indented]) => (
                  <button
                    key={key}
                    className={`tree-item ${activeTab === 'curator' && carrierFilter === key && !seriesFilter ? 'active' : ''}`}
                    style={
                      indented
                        ? { paddingLeft: 24, fontSize: '0.9231rem', opacity: 0.92 }
                        : undefined
                    }
                    onClick={() => onSelectCarrier(key)}
                  >
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
                      {key === 'book' && (
                        <span
                          className="tree-sub-toggle"
                          role="button"
                          tabIndex={0}
                          title={bookSubmenuOpen || carrierFilter.startsWith('book:') ? '收起书籍细分' : '展开小说 / 漫画细分'}
                          onClick={(e) => {
                            e.stopPropagation()
                            setBookSubmenuOpen((v) => !v)
                          }}
                          onKeyDown={(e) => {
                            if (e.key === 'Enter' || e.key === ' ') {
                              e.preventDefault()
                              e.stopPropagation()
                              setBookSubmenuOpen((v) => !v)
                            }
                          }}
                        >
                          {bookSubmenuOpen || carrierFilter.startsWith('book:') ? '▾' : '▸'}
                        </span>
                      )}
                      <span>{indented ? `└ ${label}` : label}</span>
                    </span>
                    <span className="tree-count">{cnt}</span>
                  </button>
                ))}
            </div>
          </div>

          <div>
            <div className="tree-group-title">
              <span
                style={{ cursor: 'pointer', userSelect: 'none' }}
                onClick={() => {
                  smartSectionUserToggledRef.current = true
                  setSmartSectionOpen((v) => !v)
                }}
                title={smartSectionOpen ? '折叠快捷筛选' : '展开快捷筛选'}
              >
                {smartSectionOpen ? '▾' : '▸'} 快捷筛选
              </span>
              {smartFilter !== 'none' && (
                <span
                  style={{ cursor: 'pointer', color: 'var(--accent)' }}
                  onClick={onResetSmartFilter}
                >
                  重置
                </span>
              )}
            </div>
            {smartSectionOpen && (
              <div
                ref={smartGroupRef}
                className={`tree-pill-group ${smartIndicator.box ? 'has-sliding-pill' : ''}`}
              >
                {smartIndicator.box && (
                  <span
                    ref={smartIndicator.indicatorRef}
                    className="sliding-pill tree-sliding-pill"
                    aria-hidden="true"
                    style={{
                      width: smartIndicator.box.width,
                      height: smartIndicator.box.height,
                      transform: `translate3d(${smartIndicator.box.left}px, ${smartIndicator.box.top}px, 0)`
                    }}
                  />
                )}
                {(
                  [
                    ['active', '正在追看 / 游玩 / 收听', counts.active],
                    ['with_vault', '已关联本机媒体', counts.withVault],
                    ['with_review', '已写长评', counts.withReview],
                    ['delta', '个人评分与均分差异大', counts.delta]
                  ] as const
                ).map(([key, label, cnt]) => (
                  <button
                    key={key}
                    className={`tree-item ${smartFilter === key ? 'active' : ''}`}
                    onClick={() => onToggleSmartFilter(key)}
                  >
                    <span>{label}</span>
                    <span className="tree-count">{cnt}</span>
                  </button>
                ))}
              </div>
            )}
          </div>

          {(counts.allSeries.length > 0 || counts.total > 0) && (
            <div>
              <div className="tree-group-title">
                <span
                  style={{ cursor: 'pointer', userSelect: 'none' }}
                  onClick={() => setSeriesSectionOpen((v) => !v)}
                  title={seriesSectionOpen ? '折叠系列列表' : '展开系列列表'}
                >
                  {seriesSectionOpen ? '▾' : '▸'} 系列 ({counts.allSeries.length})
                </span>
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                  <span
                    style={{ cursor: 'pointer', color: 'var(--accent)' }}
                    title="自动扫描全库，将同系列多季/剧场版/原作轻小说一键归类或合并拆分系列"
                    onClick={() => onOpenMaintenance('series')}
                  >
                    归类
                  </span>
                  {seriesFilter && (
                    <span
                      style={{ cursor: 'pointer', color: 'var(--text-muted)' }}
                      onClick={onClearSeriesFilter}
                    >
                      清除
                    </span>
                  )}
                </span>
              </div>
              {seriesSectionOpen && (
                <>
                  {counts.allSeries.length > 6 && (
                    <div style={{ padding: '2px 4px 6px' }}>
                      <input
                        className="inline-input"
                        style={{ width: '100%', height: 24, fontSize: '0.8846rem' }}
                        value={seriesSearch}
                        onChange={(e) => {
                          setSeriesSearch(e.target.value)
                          setSeriesSidebarLimit(8)
                        }}
                        placeholder={`搜全部 ${counts.allSeries.length} 个系列...`}
                      />
                    </div>
                  )}
                  {visibleSidebarSeries.map(([sName, cnt]) => (
                    <button
                      key={sName}
                      className={`tree-item ${seriesFilter === sName ? 'active' : ''}`}
                      onClick={() => onToggleSeriesFilter(sName)}
                    >
                      <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                        {sName}
                      </span>
                      <span className="tree-count">{cnt}</span>
                    </button>
                  ))}
                  {seriesSearch.trim() && visibleSidebarSeries.length === 0 && (
                    <div style={{ padding: '4px 10px', fontSize: '0.8846rem', color: 'var(--text-muted)' }}>
                      未匹配到系列「{seriesSearch.trim()}」
                    </div>
                  )}
                  {!seriesSearch.trim() && matchedSidebarSeries.length > seriesSidebarLimit && (
                    <div style={{ display: 'flex', gap: 4, padding: '4px 4px 0' }}>
                      <button
                        className="sidebar-tool-btn"
                        style={{ flex: 1, fontSize: '0.8462rem' }}
                        onClick={() => setSeriesSidebarLimit((v) => v + 20)}
                      >
                        展开更多 ({visibleSidebarSeries.length}/{matchedSidebarSeries.length})
                      </button>
                      <button
                        className="sidebar-tool-btn"
                        style={{ fontSize: '0.8462rem', padding: '0 6px' }}
                        onClick={() => onOpenMaintenance('series_manage')}
                        title="打开系列管理面板查看与编辑全部系列"
                      >
                        全部
                      </button>
                    </div>
                  )}
                  {!seriesSearch.trim() && seriesSidebarLimit > 8 && (
                    <button
                      className="sidebar-tool-btn"
                      style={{ width: '100%', fontSize: '0.8462rem', marginTop: 2 }}
                      onClick={() => setSeriesSidebarLimit(8)}
                    >
                      收起列表
                    </button>
                  )}
                </>
              )}
            </div>
          )}
        </div>

        {/* 固定底部快捷坞：无论系列多少，管理入口与设置永远一键触达、无需滚动 */}
        <div className="sidebar-footer">
          <div className="sidebar-dock-grid">
            <button
              className="sidebar-dock-btn"
              onClick={() => onOpenMaintenance('series_manage')}
              title="管理全部系列：重命名、合并、解散、成员定位与增删作品"
            >
              系列管理
            </button>
            <button
              className="sidebar-dock-btn"
              onClick={() => onOpenMaintenance('tags_manage')}
              title="统一管理全库标签：重命名、合并、屏蔽与清理未使用标签"
            >
              标签管理
            </button>
            <button
              className="sidebar-dock-btn"
              onClick={() => onOpenMaintenance('characters_manage')}
              title="管理角色档案、角色与作品关联及角色间关系"
            >
              角色管理
            </button>
            <button
              className="sidebar-dock-btn"
              onClick={() => onOpenMaintenance('duplicates')}
              title="智能查重、同系列归类、回收站还原与 CSV 批量导入"
            >
              查重 / 整理
            </button>
          </div>
          <div className="sidebar-tool-row">
            <button
              className="sidebar-tool-btn"
              onClick={onOpenQuickCapture}
              title={`随时记录追番笔记或灵感 (${shortcuts.quickCapture})`}
            >
              速记
            </button>
            <button
              className="sidebar-tool-btn"
              onClick={onOpenManual}
              title={`查看动态使用手册与快捷键速查 (${shortcuts.manual})`}
            >
              手册
            </button>
            <button
              className={`sidebar-tool-btn ${feedbackOpen ? 'active' : ''}`}
              onClick={onOpenFeedback}
              title="问题反馈 · 复制 QQ 群号、点击链接或扫码加入追番喵用户交流群"
            >
              反馈
            </button>
            <button
              className={`sidebar-tool-btn ${settingsOpen ? 'active' : ''}`}
              onClick={onOpenSettings}
              title={`偏好设置：外观、开机自启、快捷键、超分与云同步 (${shortcuts.settings})`}
            >
              设置
            </button>
          </div>
        </div>
      </div>
    </aside>
  )
})
