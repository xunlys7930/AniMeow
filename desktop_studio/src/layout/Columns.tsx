import {
  Children,
  cloneElement,
  isValidElement,
  useLayoutEffect,
  useState,
  type ReactElement,
  type ReactNode
} from 'react'
import type { Page } from './model'
export function useColumns() {
  const [page, set] = useState<Page>(
    () =>
      (
        document.querySelector<HTMLStyleElement>('[data-live-layout]') as
          (HTMLStyleElement & { rulesPage?: Page }) | null
      )?.rulesPage ?? {}
  )
  useLayoutEffect(() => {
    const update = (e: Event) => set((e as CustomEvent<Page>).detail)
    window.addEventListener('studio:columns', update)
    return () => window.removeEventListener('studio:columns', update)
  }, [])
  return page
}
export function columns(children: ReactNode, page: Page) {
  return Children.toArray(children)
    .filter(isValidElement)
    .map((element, i) => {
      const key = 'col' + i
      return {
        order: Number(page[key]?.order ?? i),
        cell: cloneElement(element as ReactElement<Record<string, unknown>>, { 'data-studio-column': key, key })
      }
    })
    .sort((a, b) => a.order - b.order)
    .map((c) => c.cell)
}
