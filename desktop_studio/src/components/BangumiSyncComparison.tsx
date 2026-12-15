import { BangumiMedia } from './BangumiMedia'
import { useEffect, useMemo, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { BangumiFieldMerge, mergeFields } from './BangumiFieldMerge'
import { autoFields, observe } from '../utils/bangumiMerge'
import { studioApi } from '../api'
import type { BangumiDiffRow, CuratorItem, PublicBangumiProfile } from '../types'
import { bangumiPushErrorMessage, createBangumiPushControl, pushBangumiRows } from '../utils/bangumiPushBatch'
import type { BangumiPushMode, BangumiPushProgress, BangumiPushResult, BangumiPushRow } from '../utils/bangumiPushBatch'
import { BangumiPushProgressPanel } from './BangumiPushProgressPanel'
import { useStudioDialog } from './StudioDialog'

interface Props {
  items: CuratorItem[]
  animeById: ReadonlyMap<number, CuratorItem>
  owner: string
  account: PublicBangumiProfile
  bindingActions: ReactNode
  busy: boolean
  runTask: (label: string, action: () => Promise<void>, showBanner?: boolean) => Promise<void>
  onNotice: (message: string) => void
  onRefreshAll: () => Promise<void>
}

const rowLabels = {
  changed: { text: '有差异', tone: 'accent' },
  only_remote: { text: '仅 Bangumi', tone: 'vault' },
  only_local: { text: '仅本机', tone: 'mobile' }
} as const

function localForPush(row: BangumiPushRow, items: ReadonlyMap<number, CuratorItem>) {
  const local = row.localAnimeId == null ? undefined : items.get(row.localAnimeId)
  return local?.externalSource === 'bangumi' && Number(local.externalId) === row.subjectId ? local : undefined
}

export function BangumiSyncComparison({ items,animeById, owner, account, bindingActions, busy,
  runTask, onNotice, onRefreshAll }: Props) {
  const scope = owner + '/' + account.id
  const dialog = useStudioDialog()
  const pendingKey='studio.bangumi.check.'+scope
  const pendingIds=():number[]=> {
    try{const a=JSON.parse(localStorage.getItem(pendingKey)??'[]');return Array.isArray(a)?a.filter(Number.isSafeInteger):[]}catch{return []}
  }
  const outstanding=pendingIds()
  const uncertain=new Set(outstanding)
  const rememberBatch=(ids:number[])=>{localStorage.setItem(pendingKey,JSON.stringify([...new Set(ids)]));if(mounted.current)bump(n=>n+1)}
  const [rows, setRows] = useState<BangumiDiffRow[] | null>(null)
  const [all, setAll] = useState<BangumiDiffRow[]>([])
  const [revision, bump] = useState(0)
  const install = (data: BangumiDiffRow[]) => {
    const next = observe(scope, data)
    setAll(data)
    setRows(next)
    bump(n => n + 1)
    return next
  }
  const [filter, setFilter] = useState<'all' | BangumiDiffRow['diffKind']>('all')
  const [pullSelected, setPullSelected] = useState(new Set<number>())
  const [pushSelected, setPushSelected] = useState(new Set<number>())
  const [pushResult, setPushResult] = useState<BangumiPushResult | null>(null)
  const [pushProgress, setPushProgress] = useState<BangumiPushProgress | null>(null)
  const [pushBatch, setPushBatch] = useState<readonly BangumiPushRow[]>([])
  const [pushMode, setPushMode] = useState<BangumiPushMode>('running')
  const [refreshingAfterPush, setRefreshingAfterPush] = useState(false)
  const [refreshError, setRefreshError] = useState<string | null>(null)
  const confirming = useRef(false)
  const mounted = useRef(false)
  const pushControl = useRef<ReturnType<typeof createBangumiPushControl> | null>(null)

  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
      pushControl.current?.setMode('stopped')
    }
  }, [])

  const changePushMode = (next: BangumiPushMode) => {
    const control = pushControl.current
    if (!control) return
    control.setMode(next)
    setPushMode(control.mode)
  }

  const [kind, setKind] = useState(0)
  const scoped = useMemo(() => rows?.filter(row => !kind || row.remoteSubjectType === kind) ?? [], [rows, kind])
  const visibleRows = useMemo(() => scoped.filter(row => filter === 'all' || row.diffKind === filter), [scoped, filter])
  const pullRows = visibleRows.filter(row => row.diffKind === 'only_remote' && pullSelected.has(row.subjectId)) ?? []
  const pushRows = visibleRows.filter(row => row.diffKind === 'only_local' && pushSelected.has(row.subjectId) && localForPush(row, animeById)) ?? []
  const visiblePullRows=visibleRows.filter(row=>row.diffKind==='only_remote')
  const visiblePushRows = visibleRows.filter(row => row.diffKind === 'only_local' && localForPush(row, animeById))
  const visibleSelectedCount = visiblePushRows.filter(row => pushSelected.has(row.subjectId)).length
  const allVisibleSelected = visiblePushRows.length > 0 && visibleSelectedCount === visiblePushRows.length
  const unlinkedCount = [...animeById.values()].filter(item => item.externalSource !== 'bangumi' || !(Number(item.externalId) > 0)).length

  const compare = (allowAutomatic = true) => runTask('正在读取 Bangumi 动画与真人影视收藏并对比差异…', async () => {
    setRows(null)
    setPushProgress(null)
    setPushResult(null)
    let data = await studioApi.previewBangumiSync(account.id)
    const pending = data.filter(r => allowAutomatic && r.remoteSubjectType===2 && !uncertain.has(r.subjectId) && r.diffKind === 'changed' && autoFields(scope,r).length)
    for (const row of pending) {
      if (!mounted.current) return
      await mergeFields(scope,row,[],autoFields(scope,row))
    }
    if (pending.length) data = await studioApi.previewBangumiSync(account.id)
    const next = install(data)
    setRefreshError(null)
    setPullSelected(new Set())
    setPushSelected(new Set())
    onNotice(`Bangumi 对比完成，共发现 ${next.length} 项差异`)
  })

  const pull = () => runTask('正在将 Bangumi 收藏合并到本机…', async () => {
    const affected = await studioApi.pullBangumiSync(pullRows, false)
    await onRefreshAll()
    install(await studioApi.previewBangumiSync(account.id))
    setPullSelected(new Set())
    setPushSelected(new Set())
    onNotice(`已合并 ${affected} 条 Bangumi 收藏记录到本机`)
  })

  const rowGrade=(id:number)=>rows?.find(r=>r.subjectId===id)?.localFields?.grade
  const push = async (chosen: readonly BangumiPushRow[], retry = false) => {
    if (retry) {
      const targets = new Map(chosen.map(row => [row.subjectId, row.localAnimeId]))
      chosen = rows?.filter(row => row.diffKind === 'only_local' && targets.get(row.subjectId) === row.localAnimeId && localForPush(row,animeById)) ?? []
      if (!chosen.length) { onNotice('当前没有确认仍未收藏的作品，请仅对比后核实结果'); return }
    }
    if (!chosen.length || busy || confirming.current) return
    confirming.current = true
    try {
      const confirmed = await dialog.confirm({
        title: retry ? '重试上报到 Bangumi' : '确认上报到 Bangumi',
        message: `将向 ${account.nickname || account.username} 上报 ${chosen.length} 部作品的状态与评分。新收藏默认为私密，字母或小数评分不上传。真人影视保留本机集数，动画按本机进度补标。已存在的远端收藏跳过并要求重新对比。本机未评分时保留 Bangumi 评分。`,
        detail: (
          <ul style={{ margin: 0, paddingInlineStart: 20, maxHeight: '28vh', overflow: 'auto' }} tabIndex={0} aria-label="待上报作品">
            {chosen.map(row => {
              const item = localForPush(row, animeById)
              return <li key={row.subjectId}>{row.title} · {item ? `${item.status} · ${item.progressPrimary} 集 · ${item.rawRating && item.rawRating%10===0 && !rowGrade(row.subjectId) ? `${Math.round(item.rawRating / 10)} 分` : '保留评分'}` : '关联已变更，无法提交'}</li>
            })}
          </ul>
        ),
        confirmText: '确认上报',
        tone: 'warning'
      })
      if (!confirmed || !mounted.current) return

      await runTask(`正在向 Bangumi 上报 ${chosen.length} 部作品…`, async () => {
        setRefreshError(null)
        setPushResult(null)
        setPushBatch(chosen)
        setPushProgress({ current: null, succeeded: 0, issues: [] })
        setPushMode('running')
        const control = createBangumiPushControl()
        pushControl.current = control
        try {
          rememberBatch([...pendingIds(),...chosen.map(r=>r.subjectId)])
          const result = await pushBangumiRows(chosen, async row => {
            const item = localForPush(row, animeById)
            if (!item) throw new Error('本机作品的 Bangumi 关联已变更，请重新对比')
            const current = rows?.find(candidate => candidate.subjectId === row.subjectId)
            if (current?.remoteSubjectType !== (item.kind === 'live_action' ? 6 : 2) || current.localFields?.status !== item.status || current.localFields.progress !== item.progressPrimary || (current.localFields.rating??0) !== (item.rawRating??0))
              throw new Error('本机收藏已变化，请重新对比')
            if (!current.localFields || current.localAnimeId!==item.id || current.diffKind!=='only_local')throw Error('收藏已变化，请重新对比')
            const {rating,grade}=current.localFields
            const fields=['status']
            if(rating&&!grade&&rating%10===0)fields.push('rating')
            if(item.kind==='anime'&&item.progressPrimary>0)fields.push('progress')
            await studioApi.pushBangumiFields(current,fields,account.id)
          }, control, progress => {
            if (mounted.current) setPushProgress(progress)
          })
          const confirmedIds=new Set(chosen.map(r=>r.subjectId))
          for(const issue of result.issues)confirmedIds.delete(issue.row.subjectId)
          rememberBatch(pendingIds().filter(id=>!confirmedIds.has(id)))
          if (!mounted.current) return
          setPushResult(result)
          setSelection(setPushSelected, chosen.map(row => row.subjectId), false)
          if (result.issues.length === chosen.length && result.issues.every(issue => issue.skipped)) return
          // 已提交的作品与刷新失败独立反馈，刷新失败时仍可查看并重试提交结果。
          setRefreshingAfterPush(true)
          try {
            const next = await studioApi.previewBangumiSync(account.id)
            if (mounted.current) install(next)
          } catch (error) {
            if (mounted.current) {
              setRows(null)
              setRefreshError(bangumiPushErrorMessage(error))
            }
          }
        } finally {
          pushControl.current = null
          if (mounted.current) setRefreshingAfterPush(false)
        }
      }, false)
    } finally {
      confirming.current = false
    }
  }

  const setSelection = (setter: typeof setPushSelected, ids: readonly number[], checked: boolean) => {
    setter(previous => {
      const next = new Set(previous)
      for (const id of ids) {
        if (checked) next.add(id)
        else next.delete(id)
      }
      return next
    })
  }

  const actionLayout = { display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8 } as const
  const wrapCell = { whiteSpace: 'normal', overflowWrap: 'anywhere' } as const

  return (
    <div style={{ display: 'grid', gap: 10, minWidth: 0 }}>
      <div style={{ ...actionLayout, justifyContent: 'space-between' }}>
        <div style={actionLayout}>
          {outstanding.length>0&&<div role="status" style={{width:'100%'}}>
            上次有 {outstanding.length} 项未完成或待核实。请先只读复查，远端已有的作品不会自动重传。
            <button className="btn" disabled={busy} onClick={()=>void compare(false)}>只读复查</button>
            {rows&&<details><summary>查看待核实编号</summary>
            {outstanding.map(id=><div key={id}>#{id} · {rows.find(r=>r.subjectId===id)?.diffKind==='only_local'?'仅本机，请核对远端后决定是否重新勾选':'对照最新收藏核实'}</div>)}
            <button className="btn" disabled={busy} onClick={()=>rememberBatch([])}>已人工核对，清除提示</button></details>}
          </div>}
          <button className="btn btn-primary" disabled={busy} onClick={() => void compare()}>对比动画与真人影视</button>
          <button className="btn" disabled={busy} onClick={() => void compare(false)}>仅对比，跳过自动上传</button>
          {rows != null && (
            <div className="segmented-group" aria-label="筛选差异">
              <select aria-label="收藏类型" value={kind} onChange={e => setKind(Number(e.target.value))}>
                <option value={0}>全部类型</option><option value={2}>动画</option><option value={6}>真人影视</option>
              </select>
              {(['all', 'changed', 'only_remote', 'only_local'] as const).map(value => (
                <button key={value} className={`segmented-btn ${filter === value ? 'active' : ''}`}
                  aria-pressed={filter === value} onClick={() => setFilter(value)}>
                  {value === 'all' ? '全部' : rowLabels[value].text} ({value === 'all' ? scoped.length : scoped.filter(row => row.diffKind === value).length})
                </button>
              ))}
            </div>
          )}
        </div>
        {bindingActions}
      </div>

      <BangumiMedia items={items} account={account.id} busy={busy} run={runTask} refresh={onRefreshAll}/>
      {pushProgress && (
        <BangumiPushProgressPanel rows={pushBatch} progress={pushProgress} mode={pushMode} result={pushResult}
          refreshing={refreshingAfterPush} retryDisabled={busy || !rows} onChangeMode={changePushMode}
          onRetry={issues => void push(issues.map(issue => issue.row), true)} />
      )}
      {refreshError && <div role="alert">上报结果已保留。差异列表刷新失败，请重新对比。{refreshError}</div>}
      {rows != null && unlinkedCount > 0 && (
        <div style={{ color: 'var(--text-secondary)' }}>有 {unlinkedCount} 部本机作品尚未关联 Bangumi，可在作品详情的「外部条目绑定」中关联后再对比。</div>
      )}
      {rows != null && rows.length === 0 && <div role="status">本机已关联的作品与 Bangumi 收藏没有差异。</div>}
      {rows && <BangumiFieldMerge key={revision} account={scope} all={all} visible={visibleRows} busy={busy}
        execute={action => runTask('正在同步所选字段…',async () => {
          try { await action() } finally {
            setRows(null)
            await onRefreshAll()
            install(await studioApi.previewBangumiSync(account.id))
          }
        })} />}
      {!!visibleRows.some(r => r.diffKind !== 'changed') && (
        <>
          <div style={{ ...actionLayout, justifyContent: 'space-between', padding: '6px 10px', background: 'var(--bg-canvas)', border: '1px solid var(--border-subtle)', borderRadius: 'var(--radius-sm)' }}>
            <span>仅本机可上报，仅 Bangumi 可拉取 · 只处理当前筛选</span>
            <div style={actionLayout}>
              <button className="btn" disabled={busy || !pullRows.length} onClick={() => void pull()}>拉取已选 {pullRows.length} 项到本机</button>
              <button className="btn btn-primary" disabled={busy || !pushRows.length} onClick={() => void push(pushRows)}>上报已选 {pushRows.length} 项到 Bangumi</button>
            </div>
          </div>
          <div style={{ maxHeight: 300, overflow: 'auto', border: '1px solid var(--border-subtle)', borderRadius: 'var(--radius-sm)' }}>
            <table className="curator-table" style={{ minWidth: 0 }}>
              <colgroup>
                <col style={{ width: '8%' }} />
                <col style={{ width: '28%' }} />
                <col style={{ width: '21%' }} />
                <col style={{ width: '21%' }} />
                <col style={{ width: '22%' }} />
              </colgroup>
              <thead>
                <tr>
                  <th scope="col" style={wrapCell}><label><input type="checkbox" disabled={busy||!visiblePullRows.length}
                    checked={visiblePullRows.length>0&&visiblePullRows.length===pullRows.length}
                    ref={el=>{if(el)el.indeterminate=pullRows.length>0&&pullRows.length<visiblePullRows.length}}
                    onChange={e=>setSelection(setPullSelected,visiblePullRows.map(r=>r.subjectId),e.target.checked)}/>全选拉取</label></th>
                  <th scope="col" style={wrapCell}>作品</th>
                  <th scope="col" style={wrapCell}>本机状态与进度</th>
                  <th scope="col" style={wrapCell}>Bangumi 记录</th>
                  <th scope="col" style={wrapCell}>
                    <label style={actionLayout}>
                      <input type="checkbox" checked={allVisibleSelected} disabled={busy || !visiblePushRows.length}
                        ref={input => { if (input) input.indeterminate = visibleSelectedCount > 0 && !allVisibleSelected }}
                        onChange={event => setSelection(setPushSelected, visiblePushRows.map(row => row.subjectId), event.target.checked)} />
                      选中当前筛选可上报项
                    </label>
                  </th>
                </tr>
              </thead>
              <tbody>
                {visibleRows.filter(row => row.diffKind !== 'changed').map(row => (
                  <tr key={row.subjectId}>
                    <td><input type="checkbox" aria-label={`拉取《${row.title}》到本机`} disabled={busy || row.diffKind === 'only_local'}
                      checked={pullSelected.has(row.subjectId)} onChange={event => setSelection(setPullSelected, [row.subjectId], event.target.checked)} /></td>
                    <td style={wrapCell}>
                      <span className={`badge badge-${rowLabels[row.diffKind].tone}`} style={{ marginRight: 6 }}>{rowLabels[row.diffKind].text}</span>
                      <strong>{row.title}</strong> <span className="mono">#{row.subjectId}</span>
                    </td>
                    <td className="mono" style={wrapCell}>{row.localSummary}</td>
                    <td className="mono" style={wrapCell}>{row.remoteSummary}</td>
                    <td style={wrapCell}>
                      {localForPush(row, animeById) ? (
                        <div style={actionLayout}>
                          <input type="checkbox" aria-label={`选中《${row.title}》进行上报`} disabled={busy}
                            checked={pushSelected.has(row.subjectId)} onChange={event => setSelection(setPushSelected, [row.subjectId], event.target.checked)} />
                          <button className="btn" disabled={busy} onClick={() => void push([row])}>单部上报</button>
                        </div>
                      ) : <span style={{ color: 'var(--text-secondary)' }}>本机暂无对应作品</span>}
                    </td>
                  </tr>
                ))}
                {visibleRows.length === 0 && <tr><td colSpan={5}>当前筛选下没有差异。</td></tr>}
              </tbody>
            </table>
          </div>
        </>
      )}
    </div>
  )
}
