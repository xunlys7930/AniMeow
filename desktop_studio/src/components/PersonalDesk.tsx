import { useMemo, useState } from 'react'
import type { CuratorItem } from '../types'
import { formatProgressText } from './CuratorSheet'
import { studioApi, formatCarrierLabel, spinePaletteColor } from '../api'
import { BookReader } from './BookReader'
import { CoverImage } from './CoverImage'
import { isVideo } from './Rewatch'
import './desk.css'
export type Rule = {
  name: string
  kind: string
  status: string
  include: string
  exclude: string
  min: number
  max: number
  start: number
  end: number
  missing: string
}
export const emptyRule: Rule = {
  name: '',
  kind: '',
  status: '',
  include: '',
  exclude: '',
  min: 0,
  max: 10,
  start: 0,
  end: 0,
  missing: ''
}
export function matchesRule(it: CuratorItem, r: Rule) {
  const year = Number(it.releaseDate?.slice(0, 4))
  const score = it.personalScore ?? 0
  return (
    (!r.kind || r.kind === it.kind) &&
    (!r.status || it.status === r.status) &&
    (!r.start || year >= r.start) &&
    (!r.end || (year > 0 && year <= r.end)) &&
    score >= r.min &&
    score <= r.max &&
    r.include.split(/[,，]/).every((tag) => !tag.trim() || it.tags.includes(tag.trim())) &&
    !r.exclude.split(/[,，]/).some((tag) => tag.trim() && it.tags.includes(tag.trim())) &&
    (!r.missing ||
      (
        {
          cover: !it.coverUrl,
          rating: !it.rawRating,
          bgm: it.externalSource !== 'bangumi' || !it.externalId,
          review: !it.review
        } as Record<string, boolean>
      )[r.missing])
  )
}
const foldersKey = 'studio.desk.folders'
export function loadRules(): Rule[] {
  try {
    const list = JSON.parse(localStorage.getItem(foldersKey) ?? '[]')
    return Array.isArray(list)
      ? list.filter((r) => r && Object.entries(emptyRule).every(([k, v]) => typeof r[k] === typeof v))
      : []
  } catch {
    return []
  }
}
export function Folders({
  items,
  active,
  apply,
  home,
  openHome
}: {
  items: CuratorItem[]
  active: Rule | null
  apply: (v: Rule | null) => void
  home: boolean
  openHome: () => void
}) {
  const [rules, update] = useState(loadRules)
  const [draft, edit] = useState<Rule | null>(null)
  const [previous, rename] = useState('')
  const list = (next: Rule[]) => {
    localStorage.setItem(foldersKey, JSON.stringify(next))
    update(next)
  }
  return (
    <div className="desk-folders">
      <button className={'tree-item ' + (home ? 'active' : '')} onClick={openHome}>
        {home ? '返回收藏' : '我的工作台'}
      </button>
      <button
        className="tree-item"
        onClick={() => {
          rename('')
          edit({ ...emptyRule })
        }}
      >
        ＋ 智能收藏夹
      </button>
      {active && (
        <button className="tree-item active" onClick={() => apply(null)}>
          清除 · {active.name || '临时筛选'}
        </button>
      )}
      {rules.map((r, i) => (
        <div key={r.name} style={{ display: 'flex' }}>
          <button className="tree-item" style={{ flex: 1 }} onClick={() => apply(r)}>
            {r.name}
          </button>
          {i > 0 && (
            <button
              className="btn btn-ghost"
              title="置顶"
              aria-label={'置顶' + r.name}
              onClick={() => list([r, ...rules.filter((x) => x !== r)])}
            >
              ↑
            </button>
          )}
          <button
            className="btn btn-ghost"
            aria-label={'编辑' + r.name}
            onClick={() => {
              rename(rules[i].name)
              edit(r)
            }}
          >
            ···
          </button>
        </div>
      ))}
      {draft && (
        <dialog
          className="desk-dialog"
          ref={(el) => {
            if (el && !el.open) el.showModal()
          }}
          onCancel={() => edit(null)}
          onKeyDown={(e) => e.stopPropagation()}
        >
          <h2>智能收藏夹</h2>
          <p>符合以下全部条件的作品会自动加入。匹配 {items.filter((it) => matchesRule(it, draft)).length} 部</p>
          <label>
            名称
            <input maxLength={40} value={draft.name} onChange={(e) => edit({ ...draft, name: e.target.value })} />
          </label>
          <label>
            类型
            <select value={draft.kind} onChange={(e) => edit({ ...draft, kind: e.target.value })}>
              <option value="">不限</option>
              {(['anime', 'live_action', 'book', 'game', 'audio'] as const).map((k) => (
                <option key={k} value={k}>
                  {formatCarrierLabel(k)}
                </option>
              ))}
            </select>
          </label>
          <label>
            状态
            <select value={draft.status} onChange={(e) => edit({ ...draft, status: e.target.value })}>
              <option value="">不限</option>
              {[...new Set(items.map((it) => it.status))].map((v) => (
                <option key={v}>{v}</option>
              ))}
            </select>
          </label>
          {(['include', 'exclude'] as const).map((k) => (
            <label key={k}>
              {k === 'include' ? '包含标签' : '排除标签'}
              <input
                placeholder="用逗号分隔"
                value={draft[k]}
                onChange={(e) => edit({ ...draft, [k]: e.target.value })}
              />
            </label>
          ))}
          {(['min', 'max', 'start', 'end'] as const).map((k, i) => (
            <label key={k}>
              {['最低评分', '最高评分', '起始年份', '结束年份'][i]}
              <input
                type="number"
                min={0}
                max={i < 2 ? 10 : 9999}
                placeholder="不限"
                value={draft[k] || ''}
                onChange={(e) => edit({ ...draft, [k]: Number(e.target.value) })}
              />
            </label>
          ))}
          <label>
            资料缺失
            <select value={draft.missing} onChange={(e) => edit({ ...draft, missing: e.target.value })}>
              <option value="">不限</option>
              <option value="rating">未评分</option>
              <option value="cover">缺封面</option>
              <option value="bgm">未关联 Bangumi</option>
              <option value="review">未评价</option>
            </select>
          </label>
          <footer>
            {previous && (
              <button
                className="btn"
                onClick={() => {
                  if (window.confirm('仅移除收藏夹，保留全部作品？')) {
                    list(rules.filter((r) => r.name !== previous))
                    if (active?.name === previous) apply(null)
                    edit(null)
                  }
                }}
              >
                移除
              </button>
            )}
            <button className="btn" onClick={() => edit(null)}>
              取消
            </button>
            <button
              className="btn"
              onClick={() => {
                apply(draft)
                edit(null)
              }}
            >
              临时筛选
            </button>
            <button
              className="btn btn-primary"
              disabled={
                !draft.name.trim() || rules.some((r) => r.name === draft.name.trim() && r.name !== previous)
              }
              onClick={() => {
                const next = { ...draft, name: draft.name.trim() }
                list([next, ...rules.filter((r) => r.name !== previous)])
                apply(next)
                edit(null)
              }}
            >
              保存并置顶
            </button>
          </footer>
        </dialog>
      )}
    </div>
  )
}

const groups = {
  watch: '继续观看',
  read: '阅读书架',
  recent: '最近更新',
  done: '最近完成',
  later: '想看清单',
  idle: '搁置超过一个月'
}
export function PersonalDesk({
  items,
  pick,
  play,
  discover,
  add,
  settings,
  close
}: {
  items: CuratorItem[]
  pick: (it: CuratorItem) => void
  play: (it: CuratorItem) => void
  discover: () => void
  add: () => void
  settings: () => void
  close: () => void
}) {
  const [airing, schedule] = useState(''),
    [loading, wait] = useState(false)
  const recent = useMemo(() => [...items].sort((a, b) => b.lastModifiedAt - a.lastModifiedAt), [items])
  const grouped = {
    watch: recent.filter(
      (it) => isVideo(it) && it.progressPrimary > 0 && (!it.progressTotal || it.progressPrimary < it.progressTotal)
    ),
    read: recent.filter((it) => it.kind === 'book'),
    recent,
    done: recent.filter((it) => ['看完', '读完', '已玩', '听完'].includes(it.status)),
    later: recent.filter((it) => ['想看', '未看', '想读'].includes(it.status)),
    idle: recent.filter(
      (it) => it.lastModifiedAt > 0 && it.lastModifiedAt < Date.now() - 30 * 86400000 && it.status === '在看'
    )
  }
  return (
    <section className="personal-desk">
      <header className="desk-heading">
        <div>
          <small>{new Date().toLocaleDateString('zh-CN', { dateStyle: 'full' })}</small>
          <h1>我的工作台</h1>
          <span>
            {items.length} 部收藏　{grouped.watch.length} 部观看中　{grouped.read.length} 本书
          </span>
        </div>
        <div>
          <button className="btn" onClick={discover}>
            今日放送
          </button>
          <button className="btn" onClick={add}>
            添加作品
          </button>
          <button className="btn" onClick={settings}>
            偏好设置
          </button>
          <button
            className="btn btn-primary"
            disabled={!items.length}
            onClick={() => pick(items[Math.floor(Math.random() * items.length)])}
          >
            随机挑选
          </button>
          <button className="btn" onClick={close}>
            返回收藏
          </button>
        </div>
      </header>
      <label>
        <input
          type="checkbox"
          defaultChecked={localStorage.getItem('studio.startDesk') === 'yes'}
          onChange={(e) => localStorage.setItem('studio.startDesk', e.target.checked ? 'yes' : 'no')}
        />{' '}
        启动时显示工作台
      </label>
      <div className="desk-summary">
        <span>
          待整理　{items.filter((it) => !it.coverUrl).length} 部缺封面 ·{' '}
          {items.filter((it) => !it.rawRating).length} 部未评分 · {grouped.idle.length} 部长期未更新
        </span>
        <button
          className="btn"
          disabled={loading}
          onClick={async () => {
            wait(true)
            try {
              const data = await studioApi.fetchBangumiCalendar()
              const today = data.days.find((d) => d.weekdayId === (new Date().getDay() || 7))
              const ids = new Set(
                items
                  .filter((it) => it.kind === 'anime' && it.externalSource === 'bangumi')
                  .map((it) => Number(it.externalId))
              )
              const following = today?.items.filter((it) => ids.has(it.id)) ?? []
              schedule(
                (data.stale ? '缓存 · ' : '') +
                  (today
                    ? '今日放送 ' +
                      today.items.length +
                      ' 部　' +
                      (following.map((it) => it.title).join('、') || '暂无已收藏作品')
                    : '今日暂无排期')
              )
            } catch {
              schedule('放送数据暂不可用，请稍后重试')
            } finally {
              wait(false)
            }
          }}
        >
          {loading ? '加载中…' : '查询今天追番'}
        </button>
        <span role="status">{airing}</span>
      </div>
      <div className="desk-groups">
        {(Object.keys(groups) as (keyof typeof groups)[]).map((k) => (
          <section key={k} className={'desk-group desk-' + k}>
            <h2>
              {groups[k]} <small>{grouped[k].length}</small>
            </h2>
            {!grouped[k].length && <p>暂无作品</p>}
            {grouped[k].slice(0, 5).map((it) => (
              <div className="desk-row" key={it.syncKey}>
                <CoverImage
                  coverUrl={it.coverUrl}
                  alt=""
                  fallback={
                    <span className="desk-monogram" style={{ background: spinePaletteColor(it) }}>
                      {Array.from(it.title)[0]}
                    </span>
                  }
                  thumbWidth={96}
                  style={{ width: 38, height: 52, objectFit: 'cover', borderRadius: 5 }}
                />
                <button onClick={() => pick(it)}>
                  <strong>{it.title}</strong>
                  <small>
                    {formatCarrierLabel(it.kind)} · {it.status}　{formatProgressText(it)}
                  </small>
                </button>
                {k === 'read' ? (
                  <BookReader item={it} />
                ) : (
                  isVideo(it) && (
                    <button className="btn" onClick={() => play(it)}>
                      播放
                    </button>
                  )
                )}
              </div>
            ))}
          </section>
        ))}
      </div>
    </section>
  )
}
