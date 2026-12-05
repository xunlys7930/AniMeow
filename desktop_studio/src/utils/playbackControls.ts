export const PLAYER_RATES = [0.75, 1, 1.25, 1.5, 2]

export function formatPlaybackTime(seconds: number): string {
  const total = Number.isFinite(seconds) ? Math.max(0, Math.floor(seconds)) : 0
  const hours = Math.floor(total / 3600)
  const minutes = Math.floor((total % 3600) / 60)
  const secs = total % 60
  const pad = (value: number) => String(value).padStart(2, '0')
  return hours > 0 ? `${hours}:${pad(minutes)}:${pad(secs)}` : `${pad(minutes)}:${pad(secs)}`
}

export function capturePlaybackFrame(video: HTMLVideoElement, enhanced?: HTMLCanvasElement | null): string {
  if (!video.videoWidth || !video.videoHeight) throw new Error('画面还没准备好，请稍后截帧')
  const source = enhanced?.dataset.rendered === 'true' && enhanced.width && enhanced.height ? enhanced : video
  const canvas = document.createElement('canvas')
  canvas.width = source instanceof HTMLVideoElement ? source.videoWidth : source.width
  canvas.height = source instanceof HTMLVideoElement ? source.videoHeight : source.height
  const context = canvas.getContext('2d')
  if (!context) throw new Error('暂时无法读取当前画面，请重试')
  context.drawImage(source, 0, 0, canvas.width, canvas.height)
  return canvas.toDataURL('image/png')
}
