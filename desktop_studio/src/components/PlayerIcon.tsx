const paths = {
  play: 'M8 5l12 7-12 7z',
  pause: 'M9 5v14M15 5v14',
  previous: 'M5 5v14m14-14L7 12l12 7z',
  next: 'M19 5v14M5 5l12 7-12 7z',
  volume: 'M4 9h4l5-4v14l-5-4H4zM16 9a4 4 0 010 6m2-9a8 8 0 010 12',
  muted: 'M3 9h4l5-4v14l-5-4H3zM16 9l5 6m0-6-5 6',
  fullscreen: 'M9 4H4v5m11-5h5v5M4 15v5h5m11-5v5h-5',
  shrink: 'M4 9h5V4m11 5h-5V4M4 15h5v5m11-5h-5v5',
  capture: 'M3 7h4l2-3h6l2 3h4v13H3zM15 13a3 3 0 11-6 0 3 3 0 016 0z',
  compare: 'M9 5H3v14h6m6-14h6v14h-6M12 3v18',
  settings: 'M10 3h4l1 3 3-1 2 3-2 3 2 3-2 3-3-1-1 3h-4l-1-3-3 1-2-3 2-3-2-3 2-3 3 1zM15 11a3 3 0 11-6 0 3 3 0 016 0z',
  subtitles: 'M3 5h18v14H3zM6 11h5m2 0h5M6 15h8m2 0h2',
  light: 'M16 12a4 4 0 11-8 0 4 4 0 018 0zM12 2v2m0 16v2M2 12h2m16 0h2M5 5l2 2m10 10 2 2M5 19l2-2M17 7l2-2',
  theater: 'M20 15A8 8 0 019 4a8 8 0 1011 11z',
  sidebar: 'M3 4h18v16H3zM15 4v16',
  close: 'M6 6l12 12M18 6 6 18',
  rewind: 'M11 5l-8 7 8 7zm10 0-8 7 8 7z',
  forward: 'M3 5l8 7-8 7zm10 0 8 7-8 7z',
  disc: 'M21 12a9 9 0 11-18 0 9 9 0 0118 0zm-7 0a2 2 0 11-4 0 2 2 0 014 0zM8 7l-1 1m10 8-1 1'
}

export function PlayerIcon({ name }: { name: keyof typeof paths }) {
  return (
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor"
      strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d={paths[name]} />
    </svg>
  )
}

export function IconButton({ icon, label, ...props }: React.ComponentPropsWithoutRef<'button'> & {
  icon: keyof typeof paths
  label: string
}) {
  return <button type="button" aria-label={label} title={label} {...props}><PlayerIcon name={icon} /></button>
}
