import type { CuratorItem } from '../types'

export interface EffectiveProgress {
  value: number
  unit: string
}

/**
 * 统一解析作品的有效主进度值与单位（与 Rust 侧 `resolve_effective_progress_parts` 保持一致）。
 * 书籍存在通用主进度 `watchedEpisodes` 与专属列 `bookReadVolumes` / `bookReadChapters` 双轨，
 * 统一按「卷/话存在性 + 形态（小说/漫画）+ 标签」给出一致的展示、排序与防剧透数值。
 */
export function resolveEffectiveProgress(item: CuratorItem): EffectiveProgress {
  switch (item.kind) {
    case 'game':
      return { value: item.progressPrimary, unit: '分钟' }
    case 'audio':
      return { value: item.progressPrimary, unit: '秒' }
    case 'book': {
      const mf = (item.mediaFormat ?? '').trim().toLowerCase()
      const isNovelFmt = mf.includes('小说') || mf.includes('novel')
      const isMangaFmt = mf.includes('漫画') || mf.includes('manga') || mf.includes('comic')
      const tagsLower = (item.tags ?? []).map((t) => t.trim().toLowerCase())
      const hasMangaTag = tagsLower.some((t) => t === '漫画' || t === 'manga' || t === '条漫')
      const hasNovelTag = tagsLower.some(
        (t) => t === '轻小说' || t === '小说' || t === 'novel' || t === 'web小说' || t === '小说系列'
      )

      const vols = item.bookVolumes
      const chs = item.bookChapters
      if (vols != null && chs == null) {
        return { value: vols, unit: '卷' }
      }
      if (vols == null && chs != null) {
        return { value: chs, unit: '话' }
      }
      if (vols != null && chs != null) {
        if (vols > 0 && chs === 0) return { value: vols, unit: '卷' }
        if (chs > 0 && vols === 0) return { value: chs, unit: '话' }
        if (isNovelFmt || (hasNovelTag && !isMangaFmt && !hasMangaTag)) {
          return { value: vols, unit: '卷' }
        }
        return { value: chs, unit: '话' }
      }
      if (isMangaFmt || (hasMangaTag && !isNovelFmt && !hasNovelTag)) {
        return { value: item.progressPrimary, unit: '话' }
      }
      return { value: item.progressPrimary, unit: '卷' }
    }
    default:
      return { value: item.progressPrimary, unit: '集' }
  }
}

export function hasExplicitBookProgress(item: CuratorItem): boolean {
  return item.kind === 'book' && (item.bookVolumes != null || item.bookChapters != null)
}
