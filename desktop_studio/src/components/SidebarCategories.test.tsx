import { renderToStaticMarkup } from 'react-dom/server'
import { expect, it } from 'vitest'
import { computeLibraryCounts, type CarrierFilter } from '../utils/curatorFilters'
import { SidebarCategories, useCategoryNavigation } from './SidebarCategories'

function TestTree({ value }: { value: CarrierFilter }) {
  const { navigation } = useCategoryNavigation(value, true, () => {})
  const counts = computeLibraryCounts([], value, [], [])
  return <SidebarCategories {...navigation} counts={counts} />
}

it.each([
  ['book', '轻小说与漫画'],
  ['book:novel', '轻小说与漫画'],
  ['book:manga', '轻小说与漫画'],
  ['book:other', '轻小说与漫画'],
  ['live_action', '真人影视'],
  ['series', '真人影视'],
  ['movie', '真人影视'],
  ['tokusatsu', '真人影视']
] as const)('直接进入 %s 时只展示所属的子分类', (value, label) => {
  const html = renderToStaticMarkup(<TestTree value={value} />)
  expect(html.match(/aria-expanded="true"/g)).toHaveLength(1)
  expect(html.match(/aria-current="true"/g)).toHaveLength(1)
  expect(html).toContain('aria-label="' + label + '" class="category-children" data-open="true"')
  expect(html.match(/inert="" aria-hidden="true"/g)).toHaveLength(1)
  expect(html).not.toContain('role="button"')
})

it('普通一级分类下两组子分类均收起并退出键盘导航', () => {
  const html = renderToStaticMarkup(<TestTree value="anime" />)
  expect(html.match(/aria-expanded="false"/g)).toHaveLength(2)
  expect(html.match(/inert="" aria-hidden="true"/g)).toHaveLength(2)
})
