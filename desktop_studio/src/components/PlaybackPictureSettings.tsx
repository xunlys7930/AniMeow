export type PictureRatio = 'original' | 'wide' | 'classic'

export interface PlaybackPicture {
  ratio: PictureRatio
  mirrored: boolean
  warmth: number
  split: boolean
}

export function PlaybackPictureSettings({
  picture, onChange, canCompare
}: { picture: PlaybackPicture; onChange: (picture: PlaybackPicture) => void; canCompare: boolean }) {
  return (
    <details className="playback-picture-settings">
      <summary>画面调校</summary>
      <label>画面比例
        <select value={picture.ratio} onChange={event => onChange({ ...picture, ratio: event.currentTarget.value as PictureRatio })}>
          <option value="original">原始比例</option>
          <option value="wide">16:9</option>
          <option value="classic">4:3</option>
        </select>
      </label>
      <label><input type="checkbox" checked={picture.mirrored}
        onChange={event => onChange({ ...picture, mirrored: event.currentTarget.checked })} />镜像翻转</label>
      <label>暖色微调
        <input type="range" aria-label="暖色微调" min={0} max={100} step={5} value={picture.warmth}
          onChange={event => onChange({ ...picture, warmth: event.currentTarget.valueAsNumber })} />
      </label>
      <label><input type="checkbox" checked={picture.split} disabled={!canCompare}
        onChange={event => onChange({ ...picture, split: event.currentTarget.checked })} />分屏对比原画</label>
    </details>
  )
}
