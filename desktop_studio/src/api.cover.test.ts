import { describe, expect, it } from 'vitest'
import { resolveCoverCandidates, setDefaultMediaBaseUrl } from './api'

describe('resolveCoverCandidates', () => {
  it('routes animeow-cover:// and legacy local /covers/ paths to local media server', () => {
    setDefaultMediaBaseUrl('http://127.0.0.1:47821')
    expect(resolveCoverCandidates('animeow-cover://native/cover_1.jpg', '')).toEqual([
      'http://127.0.0.1:47821/cover/native/cover_1.jpg',
    ])
    expect(
      resolveCoverCandidates('file:///data/user/0/com.animeow/files/covers/restored_1/crt.png', ''),
    ).toEqual(['http://127.0.0.1:47821/cover/restored_1/crt.png'])
  })

  it('prefers local /cover-cache for remote covers and character avatars when mediaBaseUrl is ready', () => {
    const coverUrl = 'https://lain.bgm.tv/pic/cover/l/ab/cd/123.jpg'
    const avatarUrl = 'https://lain.bgm.tv/pic/crt/l/ef/01/456.jpg'

    expect(resolveCoverCandidates(coverUrl, 'http://127.0.0.1:47821')).toEqual([
      'http://127.0.0.1:47821/cover-cache?u=' +
        encodeURIComponent('https://img-bgm.xunlys.top/pic/cover/l/ab/cd/123.jpg'),
      'https://img-bgm.xunlys.top/pic/cover/l/ab/cd/123.jpg',
      'https://lain.bgm.tv/pic/cover/l/ab/cd/123.jpg',
    ])

    expect(resolveCoverCandidates(avatarUrl, 'http://127.0.0.1:47821')).toEqual([
      'http://127.0.0.1:47821/cover-cache?u=' +
        encodeURIComponent('https://img-bgm.xunlys.top/pic/crt/l/ef/01/456.jpg'),
      'https://img-bgm.xunlys.top/pic/crt/l/ef/01/456.jpg',
      'https://lain.bgm.tv/pic/crt/l/ef/01/456.jpg',
    ])
  })

  it('falls back to direct mirror + official chain when mediaBaseUrl is empty', () => {
    setDefaultMediaBaseUrl('')
    expect(
      resolveCoverCandidates('https://img-bgm.xunlys.top/pic/crt/m/11/22/33.jpg', ''),
    ).toEqual([
      'https://img-bgm.xunlys.top/pic/crt/m/11/22/33.jpg',
      'https://lain.bgm.tv/pic/crt/m/11/22/33.jpg',
    ])
  })

  it('appends thumbnail width query to local /cover-cache without altering fallback candidates', () => {
    const coverUrl = 'https://lain.bgm.tv/pic/cover/l/ab/cd/123.jpg'
    expect(resolveCoverCandidates(coverUrl, 'http://127.0.0.1:47821', { thumbWidth: 360 })).toEqual([
      'http://127.0.0.1:47821/cover-cache?u=' +
        encodeURIComponent('https://img-bgm.xunlys.top/pic/cover/l/ab/cd/123.jpg') +
        '&w=360',
      'https://img-bgm.xunlys.top/pic/cover/l/ab/cd/123.jpg',
      'https://lain.bgm.tv/pic/cover/l/ab/cd/123.jpg',
    ])
  })
})
