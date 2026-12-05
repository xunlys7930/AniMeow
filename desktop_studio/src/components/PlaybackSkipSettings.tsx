import { useState, type FormEvent } from 'react'
import { formatPlaybackTime } from '../utils/playbackControls'

interface Range {
  start: number
  end: number
}

export interface PlaybackSkips {
  quickSeconds: number
  intro?: Range
  outro?: Range
}

const defaults = { quickSeconds: 85 }
const prefix = 'animeow_studio_skip_v1:'

function validRange(value: Range | undefined): Range | undefined {
  if (!value || !Number.isFinite(value.start) || !Number.isFinite(value.end) ||
    value.start < 0 || value.end <= value.start) return undefined
  return value
}

export function readPlaybackSkips(key: string | undefined): PlaybackSkips {
  if (!key) return defaults
  try {
    const value = JSON.parse(localStorage.getItem(prefix + key) ?? 'null') as PlaybackSkips | null
    if (!value) return defaults
    return {
      quickSeconds: Number.isInteger(value.quickSeconds) && value.quickSeconds >= 1 && value.quickSeconds <= 600
        ? value.quickSeconds : defaults.quickSeconds,
      intro: validRange(value.intro),
      outro: validRange(value.outro)
    }
  } catch (error) {
    console.warn('读取跳过片段设置失败', error)
    return defaults
  }
}

export function PlaybackSkipSettings({
  workKey, value, onChange, duration
}: { workKey: string; value: PlaybackSkips; onChange: (value: PlaybackSkips) => void; duration: number }) {
  const [message, setMessage] = useState('')
  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const number = (name: string) => {
      const raw = fields.get(name)
      return typeof raw === 'string' && raw.trim() !== '' ? Number(raw) : undefined
    }
    function readRange(name: string, label: string) {
      const start = number(name + 'Start')
      const end = number(name + 'End')
      if (start === undefined && end === undefined) return undefined
      if (start === undefined || end === undefined || !validRange({ start, end })) {
        throw new Error(label + '需填写起止时间，结束应晚于开始。')
      }
      return { start, end }
    }
    let next: PlaybackSkips
    try {
      const quickSeconds = number('quick') ?? defaults.quickSeconds
      const intro = readRange('intro', '片头')
      const outro = readRange('outro', '片尾')
      if (intro && outro && intro.end > outro.start) throw new Error('片头与片尾时间有重叠。')
      next = { quickSeconds, intro, outro }
    } catch (error) {
      setMessage(error instanceof Error ? error.message : '时间有误，请检查后保存。')
      return
    }
    try {
      localStorage.setItem(prefix + workKey, JSON.stringify(next))
      onChange(next)
      setMessage('已保存到当前作品的播放设置')
    } catch (error) {
      console.warn('保存跳过片段设置失败', error)
      setMessage('保存失败，请重试。')
    }
  }
  return (
    <details className="playback-skip-settings">
      <summary>跳过片头和片尾</summary>
      <form onSubmit={save}>
        <label>快进秒数 <input type="number" name="quick" min={1} max={600} defaultValue={value.quickSeconds} required /></label>
        <span>{duration > 0 ? `本集时长 ${formatPlaybackTime(duration)}，以下填秒数` : '以下填秒数'}</span>
        {(['intro', 'outro'] as const).map(key => (
          <fieldset key={key}>
            <legend>{key === 'intro' ? '片头' : '片尾'}</legend>
            <label>开始 <input type="number" min={0} step="0.1" name={key + 'Start'} defaultValue={value[key]?.start} /></label>
            <label>结束 <input type="number" min={0} step="0.1" name={key + 'End'} defaultValue={value[key]?.end} /></label>
          </fieldset>
        ))}
        <button type="submit">保存跳过设置</button>
        {message && <span role="status">{message}</span>}
      </form>
    </details>
  )
}
