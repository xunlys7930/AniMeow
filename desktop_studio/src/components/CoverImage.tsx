import React, { memo, useMemo, useState, useSyncExternalStore } from 'react'
import {
  getDefaultMediaBaseUrl,
  resolveCoverCandidates,
  subscribeDefaultMediaBaseUrl,
} from '../api'

interface CoverImageProps {
  coverUrl: string
  mediaBaseUrl?: string
  alt: string
  className?: string
  style?: React.CSSProperties
  fallback?: React.ReactNode
  eager?: boolean
  thumbWidth?: number
}

const noopSubscribe = () => () => {}

/**
 * 统一封面与角色头像图片组件：
 * - 远程图片优先走本机 `/cover-cache` 落盘缓存，并保留镜像优先 + 官方回退链；
 * - 默认禁用 Referer 防止外链防盗链拦截；
 * - 所有候选地址均失效时优雅回退为文字封面，不展示破图图标。
 */
export const CoverImage: React.FC<CoverImageProps> = memo(function CoverImage({
  coverUrl,
  mediaBaseUrl = '',
  alt,
  className,
  style,
  fallback = null,
  eager = false,
  thumbWidth,
}) {
  const defaultBase = useSyncExternalStore(
    mediaBaseUrl ? noopSubscribe : subscribeDefaultMediaBaseUrl,
    getDefaultMediaBaseUrl,
    getDefaultMediaBaseUrl,
  )

  const effectiveBase = mediaBaseUrl || defaultBase
  const candidates = useMemo(
    () => resolveCoverCandidates(coverUrl, effectiveBase, thumbWidth ? { thumbWidth } : undefined),
    [coverUrl, effectiveBase, thumbWidth],
  )
  const candidateKey = `${coverUrl}\u0000${effectiveBase}\u0000${thumbWidth ?? ''}`
  const [cursor, setCursor] = useState<{ key: string; idx: number }>({ key: candidateKey, idx: 0 })
  const idx = cursor.key === candidateKey ? cursor.idx : 0

  const src = candidates[idx]
  if (!src) {
    return <>{fallback}</>
  }

  return (
    <img
      src={src}
      alt={alt}
      className={className}
      style={style}
      loading={eager ? 'eager' : 'lazy'}
      decoding={eager ? 'sync' : 'async'}
      draggable={false}
      referrerPolicy="no-referrer"
      onError={() => {
        setCursor((prev) => ({
          key: candidateKey,
          idx: (prev.key === candidateKey ? prev.idx : 0) + 1,
        }))
      }}
    />
  )
})
