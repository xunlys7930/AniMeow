import { useEffect, useState } from 'react'
import { studioApi } from '../api'
import type { WorkCharacterBrief } from '../types'
import { CoverImage } from './CoverImage'

export function PlaybackCharacterCards({ animeId }: { animeId: number }) {
  const [open, setOpen] = useState(false)
  const [rows, setRows] = useState<WorkCharacterBrief[]>()
  const [failed, setFailed] = useState(false)
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (!open || rows) return
    let cancelled = false
    void studioApi.listWorkCharacters(animeId).then(characters => {
      if (!cancelled) setRows(characters)
    }).catch(error => {
      if (cancelled) return
      console.warn('读取放映角色卡失败', error)
      setFailed(true)
    })
    return () => { cancelled = true }
  }, [animeId, open, rows, attempt])
  return (
    <details className="playback-cast" onToggle={event => setOpen(event.currentTarget.open)}>
      <summary>角色与声优</summary>
      {failed ? <button type="button" onClick={() => { setFailed(false); setAttempt(value => value + 1) }}>加载失败，点击重试</button> :
        !rows ? <p>正在读取角色…</p> :
        !rows.length ? <p>这个作品还没有关联角色。</p> :
        <ul>{rows.map(character => (
          <li key={character.id}>
            <CoverImage coverUrl={character.imageUrl} alt="" className="playback-cast-avatar" />
            <div>
              <strong>{character.nameCn || character.name}</strong>
              <span>{[character.roleName, character.voiceActor && '声优 ' + character.voiceActor].filter(Boolean).join(' · ')}</span>
            </div>
          </li>
        ))}</ul>}
    </details>
  )
}
