import { describe, expect, it } from 'vitest'
import { parsePopoutRouteFromSearch } from './popout'

describe('parsePopoutRouteFromSearch', () => {
  it('parses standalone agent and agent-pill routes', () => {
    expect(parsePopoutRouteFromSearch('?popout=agent')).toEqual({ kind: 'agent' })
    expect(parsePopoutRouteFromSearch('?popout=agent-pill')).toEqual({ kind: 'agent-pill' })
  })

  it('parses quick-capture and command-palette routes with optional tab', () => {
    expect(parsePopoutRouteFromSearch('?popout=quick-capture')).toEqual({
      kind: 'quick-capture'
    })
    expect(parsePopoutRouteFromSearch('?popout=command-palette')).toEqual({
      kind: 'command-palette',
      initialTab: 'online'
    })
    expect(parsePopoutRouteFromSearch('?popout=command-palette&tab=local')).toEqual({
      kind: 'command-palette',
      initialTab: 'local'
    })
  })

  it('parses work-editor routes and rejects invalid parameters', () => {
    expect(parsePopoutRouteFromSearch('?popout=work-editor&kind=anime&id=42')).toEqual({
      kind: 'work-editor',
      workKind: 'anime',
      workId: 42
    })
    expect(parsePopoutRouteFromSearch('?popout=work-editor&kind=unknown&id=42')).toBeNull()
    expect(parsePopoutRouteFromSearch('?popout=work-editor&kind=book&id=0')).toBeNull()
    expect(parsePopoutRouteFromSearch('?popout=other')).toBeNull()
    expect(parsePopoutRouteFromSearch('')).toBeNull()
  })
})

describe('mini playback route', () => {
  const session = '12345678-1234-1234-1234-1234567890ab'
  const src = 'http://127.0.0.1:41230/proxy/' + session

  it('passes the registered loopback source and playback position to the window', () => {
    const query = new URLSearchParams({ popout: 'mini-playback', session, src, hls: '1', seek: '38', playing: '1', rate: '1.25' })
    expect(parsePopoutRouteFromSearch(query.toString())).toMatchObject({
      kind: 'mini-playback',
      mini: { session, source: { src, hls: true }, seek: 38, startPlaying: true, initialRate: 1.25 }
    })
  })

  it('rejects a remote media URL and drops an invalid subtitle URL', () => {
    const query = new URLSearchParams({ popout: 'mini-playback', session, src: 'https://example.test/video.mp4' })
    expect(parsePopoutRouteFromSearch(query.toString())).toBeNull()
    query.set('src', src)
    query.set('subtitle', 'https://example.test/subtitles.ass')
    expect(parsePopoutRouteFromSearch(query.toString())?.mini?.source.subtitle).toBeNull()
  })
})
