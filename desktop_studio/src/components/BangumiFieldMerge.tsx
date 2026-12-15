import { useState } from 'react'
import { studioApi } from '../api'
import type { BangumiDiffRow } from '../types'
import { autoKey, canPush, differences, id, keys, labels, reason, remote, smart, value } from '../utils/bangumiMerge'
import type { Decisions, Direction, Field } from '../utils/bangumiMerge'
import { useStudioDialog } from './StudioDialog'

type Entry = { row: BangumiDiffRow, at: string, pull: Field[], push: Field[], result: string }
function historyKey(account: string) { return 'bgm.history.' + account }
function historyFor(account: string): Entry[] {
  try{
    const entries=JSON.parse(localStorage.getItem(historyKey(account))||'[]')
    return Array.isArray(entries)?entries.filter(e=>e?.row?.localFields&&Array.isArray(e.pull)&&Array.isArray(e.push)):[]
  }catch{return []}
}
export async function mergeFields(account: string, row: BangumiDiffRow, pull: Field[], push: Field[]) {
  const entry: Entry = { row, at: new Date().toLocaleString(), pull, push, result: '待核实' }
  const history = [entry, ...historyFor(account)].slice(0, 100)
  const save = () => localStorage.setItem(historyKey(account), JSON.stringify(history))
  save()
  if (push.length) {
    for (const k of push) localStorage.setItem('bgm.pending.' + account + '/' + id(row,k),'yes')
    await studioApi.pushBangumiFields(row, push, Number(account.split('/').at(-1)))
    for (const k of push) localStorage.removeItem('bgm.pending.' + account + '/' + id(row,k))
    for (const k of push) localStorage.setItem('bgm.base.' + account + '/' + id(row,k),value(row.localFields!,k))
    entry.result = '上传已核实'
    save()
  }
  if (pull.length) {
    if (await studioApi.pullBangumiSync([{ ...row, pullFields: pull }], true) !== 1) throw Error('本机写入未确认，请重新对比')
    for (const k of pull) {
      const key = 'bgm.base.' + account + '/' + id(row,k)
      if (row.restoreRating) localStorage.removeItem(key)
      else localStorage.setItem(key,value(remote(row),k))
    }
    entry.result = row.restoreRating ? '已恢复本机' : push.length ? '双向合并完成' : '已采用'
    save()
  }
}

type Props = {
  account: string
  all: BangumiDiffRow[]
  visible: BangumiDiffRow[]
  busy: boolean
  execute: (action: () => Promise<void>) => Promise<void>
}
export function BangumiFieldMerge({ account, all, visible, busy, execute }: Props) {
  const dialog = useStudioDialog()
  const [choices, set] = useState<Decisions>({})
  const [options, update] = useState(() => new Set(keys.filter(k => localStorage.getItem(autoKey(account, k)) === 'yes')))
  const items = visible.filter(r => r.diffKind === 'changed')
  function choose(mode: Direction | 'smart', field?: Field) {
    const next = { ...choices }
    for (const row of items) for (const k of differences(row)) {
      if (field && k !== field) continue
      next[id(row,k)] = mode === 'smart' ? smart(account,row,k) : mode === 'push' && !canPush(row,k) ? 'skip' : mode
    }
    set(next)
  }
  const plan = items.map(row => {
    const fields = differences(row)
    return { row, pull: fields.filter(k => choices[id(row,k)] === 'pull'), push: fields.filter(k => choices[id(row,k)] === 'push') }
  }).filter(x => x.pull.length || x.push.length)
  async function submit() {
    if (!await dialog.confirm({ title: '确认同步所选字段', tone: 'warning', confirmText: '确认同步',
      message: '所选内容会替换目标值，空值将清空记录，集数可能回退。公开收藏上的短评和标签可能公开。遇到失败将停止，请重新对比。',
      detail: <div style={{maxHeight:'32vh',overflow:'auto'}}>{plan.map(({row,pull,push}) =>
        <p key={row.subjectId}>{row.title}　{pull.length > 0 && '采用 ' + pull.map(k => labels[k]).join('、')}　{push.length > 0 && '上传 ' + push.map(k => labels[k]).join('、')}</p>)}</div> })) return
    await execute(async () => {
      for (const {row,pull,push} of plan) await mergeFields(account,row,pull,push)
    })
  }
  async function restore(entry: Entry) {
    const before = entry.row.localFields!
    const now = all.find(r => r.subjectId === entry.row.subjectId && r.localAnimeId === entry.row.localAnimeId)
    if (!now?.localFields || now.remoteSubjectType!==entry.row.remoteSubjectType || now.diffKind==='only_local') {
      await dialog.alert({title:'无法恢复',message:'关联已变化，请重新对比。'})
      return
    }
    if (!await dialog.confirm({ title: '恢复本机快照', tone:'warning',confirmText:'恢复',
      message: '将覆盖《' + entry.row.title + '》本机的以下字段，不改动 Bangumi。' + entry.pull.map(k => labels[k] + ' ' + (value(now.localFields!,k)||'空') + ' → ' + (value(before,k)||'空')).join('，') })) return
    await execute(async () => {
      await mergeFields(account, { ...now, remoteStatus:before.status, remoteComment:before.comment,
        remoteTags:before.tags, remoteWatchedEps:before.progress, restoreRating:before }, entry.pull, [])
    })
  }
  return <fieldset disabled={busy} style={{display:'grid',gap:8,minWidth:0,border:'1px solid var(--border-subtle)'}}>
    <legend>Bangumi 收藏同步 · 已关联作品</legend>
    <div>仅处理当前筛选内的差异，切换筛选前请先提交当前选择。智能合并只选单边修改，首次差异和冲突请逐项选择。真人影视可同步状态、评分、标签和短评。集数仅可手动选择采用 Bangumi。</div>
    <div>{(['smart','pull','push','skip'] as const).map((mode,i) =>
      <button key={mode} className="btn" onClick={() => choose(mode)}>{['智能合并','以 Bangumi 为准','以 AniMeow 为准','逐项选择（清空）'][i]}</button>)}</div>
    <div>{keys.map(k => <label key={k}>{labels[k]}
      <select aria-label={'批量'+labels[k]} value="" onChange={e => choose(e.target.value as Direction,k)}>
        <option disabled value="">批量选择</option><option value="pull">采用</option><option value="push">上传</option><option value="skip">保留</option>
      </select> </label>)}</div>
    <div style={{maxHeight:'40vh',overflow:'auto'}}>{items.map(row =>
      <details key={row.subjectId}><summary>{row.title} · {differences(row).map(k => labels[k]+' '+reason(account,row,k)).join('，')}</summary>
        {differences(row).map(k => <div key={k} style={{overflowWrap:'anywhere',whiteSpace:'pre-wrap',padding:6}}>
          <label>{labels[k]} <select value={choices[id(row,k)] || 'skip'} onChange={e => set({...choices,[id(row,k)]:e.target.value as Direction})}>
            <option value="skip">保留双方</option><option value="pull">采用 Bangumi</option>
            <option value="push" disabled={!canPush(row,k)}>上传本机</option></select></label>
          <div>本机　{value(row.localFields!,k)||'空'}</div><div>Bangumi　{value(remote(row),k)||'空'}</div>
        </div>)}</details>)}</div>
    <button className="btn btn-primary" disabled={!plan.length} onClick={() => void submit()}>同步所选 {plan.length} 部作品</button>
    <details><summary>自动上传与本机记录</summary>
      <p>主动点击对比时仅自动上传动画的本机单边修改，空值和真人影视需手动选择。公开收藏可能公开这些信息。</p>
      {(['tags','comment'] as const).map(k => <label key={k}><input type="checkbox" checked={options.has(k)} onChange={e => {
        const next = new Set(options)
        if (e.target.checked) next.add(k)
        else next.delete(k)
        localStorage.setItem(autoKey(account,k),e.target.checked?'yes':'no')
        update(next)
      }}/>自动上传{labels[k]}　</label>)}
      {historyFor(account).map((entry,i) => <details key={i}><summary>{entry.at}　{entry.row.title}　{entry.result}</summary>
        {[...entry.push,...entry.pull].map(k => <p key={k}>{labels[k]}　原本机 {value(entry.row.localFields!,k)||'空'}　原 Bangumi {value(remote(entry.row),k)||'空'}</p>)}
        {!!entry.pull.length && entry.result !== '待核实' && entry.result !== '上传已核实' && <button className="btn" onClick={() => void restore(entry)}>恢复本机字段</button>}
      </details>)}
    </details>
  </fieldset>
}
