import { useEffect, useRef, useState } from 'react'
import { invoke } from '@tauri-apps/api/core'
import { cachedBook, chapters, type SourceBook, type Book } from '../utils/reader'
import type { CuratorItem } from '../types'
import './reader.css'

type Point = { chapter: number; block: number }
type Mark = Point & { note: string }
type Position = Point & { fingerprint: string; version: string; title: string }
type Title = { id: string; titleZh?: string; title: string }
type Volume = { volumeId: string; total: number; gpt: number; sakura: number; youdao: number; baidu: number }
const editions = { gpt: 'GPT', sakura: 'Sakura', youdao: '有道', baidu: '百度' }
function read<T>(key: string, fallback: T): T {
  try {
    return JSON.parse(localStorage.getItem(key) ?? 'null') ?? fallback
  } catch {
    return fallback
  }
}
export function BookReader({ item }: { item: CuratorItem }) {
  const key = 'studio.reader.' + item.syncKey
  type Copy = { name: string; fingerprint: string }
  const copiesKey = key + '.copies'
  const [copies, updateCopies] = useState<Copy[]>([])
  const list = () =>
    read<Copy[]>(copiesKey, []).filter((c) => typeof c?.fingerprint === 'string' && typeof c.name === 'string')
  function catalogCopies(next: Copy[]) {
    localStorage.setItem(copiesKey, JSON.stringify(next))
    updateCopies(next)
  }
  const [open, show] = useState(false),
    [busy, wait] = useState(false)
  const [book, set] = useState<Book>(),
    [chapter, go] = useState(0)
  const [status, notice] = useState(''),
    [query, search] = useState(item.title)
  const [titles, results] = useState<Title[]>([]),
    [volume, files] = useState<{ id: string; list: Volume[] }>()
  const [size, resize] = useState(19),
    [spacing, space] = useState(1.9)
  const [marks, mark] = useState<Mark[]>([]),
    [note, edit] = useState('')
  const [catalog, toggle] = useState(true)
  const page = useRef<HTMLElement>(null)
  const cursor = useRef(0)
  const version = useRef<Position | null>(null)
  const queue = useRef(Promise.resolve())
  const storageKey = key + '.' + book?.fingerprint
  const current = book?.chapters[chapter]
  const point = () => ({ chapter, block: cursor.current })
  function remember() {
    if (!book || !current) return
    const p = point()
    try {
      localStorage.setItem(storageKey, JSON.stringify(p))
    } catch {
      notice('本机存储已满，请先清理空间')
    }
    queue.current = queue.current
      .then(async () => {
        const saved = version.current
        if (saved?.fingerprint === book.fingerprint && saved.chapter === p.chapter && saved.block === p.block)
          return
        if (saved && saved.fingerprint !== book.fingerprint) {
          notice('其他译版已有同步进度，本次位置保存在本机')
          return
        }
        const update = {
          ...p,
          title: current!.title,
          count: book!.chapters.length,
          fingerprint: book!.fingerprint,
          version: saved?.version ?? null,
          progress: Math.floor((1000 * (p.chapter + p.block / current!.lines.length)) / book!.chapters.length)
        }
        const result = await invoke<{ version: string }>('reader_position', { id: item.id, update })
        version.current = { ...update, ...result }
      })
      .catch((e) => notice(String(e)))
  }
  function scroll(block: number) {
    cursor.current = block
    requestAnimationFrame(() => {
      const el = page.current?.children[block] as HTMLElement | undefined
      if (el && page.current) page.current.scrollTop = el.offsetTop
    })
  }
  function jump(index: number, block = 0) {
    if (!book?.chapters[index]) return
    go(index)
    scroll(block)
  }
  useEffect(() => {
    if (!open || !book) return
    const timer = window.setInterval(remember, 15000)
    return () => window.clearInterval(timer)
  }, [open, book, chapter])
  async function run(action: () => Promise<void>) {
    if (busy) return
    wait(true)
    notice('')
    try {
      await action()
    } catch (e) {
      notice(String(e))
    } finally {
      wait(false)
    }
  }
  async function load(next: Book, cache: boolean) {
    if (open && book) remember()
    await queue.current
    const saved = await invoke<Position | null>('reader_position', { id: item.id })
    version.current = saved
    const prefix = key + '.' + next.fingerprint
    const local = read<Point>(prefix, { chapter: 0, block: 0 })
    const pos = saved?.fingerprint === next.fingerprint ? saved : local
    const idx = next.chapters[pos.chapter] ? pos.chapter : 0
    if (cache) {
      await cachedBook(prefix, next)
    }
    catalogCopies([
      { name: next.name, fingerprint: next.fingerprint },
      ...list().filter((c) => c.fingerprint !== next.fingerprint)
    ])
    edit('')
    set(next)
    go(idx)
    mark(read<Mark[]>(prefix + '.marks', []))
    scroll(Math.min(pos.block, next.chapters[idx].lines.length - 1))
    if (saved && saved.fingerprint !== next.fingerprint) notice('当前版本与已有阅读位置不同，进度独立保存在本机')
  }
  const download = (id: string, file: string, edition: string) =>
    run(async () => {
      const data = await invoke<SourceBook>('reader_online', { query, book: id, file, edition })
      await load(
        {
          fingerprint: data.fingerprint,
          name: file + ' · ' + editions[edition as keyof typeof editions],
          chapters: chapters(data)
        },
        true
      )
    })
  function saveMarks(next: Mark[]) {
    localStorage.setItem(storageKey + '.marks', JSON.stringify(next))
    mark(next)
  }
  const close = () => {
    remember()
    show(false)
    set(undefined)
  }
  return (
    <>
      <button
        className="btn btn-primary"
        onClick={() => {
          show(true)
          void run(async () => {
            const all = list()
            updateCopies(all)
            const data = await cachedBook(all.length ? key + '.' + all[0].fingerprint : key)
            if (data) {
              await load(data, !all.length)
              if (!all.length) await cachedBook(key, null)
            } else set(undefined)
          })
        }}
      >
        打开阅读
      </button>
      {open && (
        <dialog
          className="book-reader"
          ref={(el) => {
            if (el && !el.open) el.showModal()
          }}
          onCancel={(e) => {
            e.preventDefault()
            if (!busy) close()
          }}
          onKeyDown={(e) => {
            e.stopPropagation()
            if (e.target instanceof HTMLInputElement) return
            if (e.key === 'ArrowLeft') jump(chapter - 1)
            if (e.key === 'ArrowRight') jump(chapter + 1)
          }}
        >
          <header>
            <button className="btn" onClick={() => toggle(!catalog)}>
              目录与书源
            </button>
            <button
              className="btn"
              onClick={() => document.querySelector<HTMLButtonElement>('[data-open-layout]')?.click()}
            >
              编辑阅读布局
            </button>
            <strong>{book?.name ?? item.title}</strong>
            <button className="btn" disabled={!chapter} onClick={() => jump(chapter - 1)}>
              上一章
            </button>
            <button className="btn" disabled={!book?.chapters[chapter + 1]} onClick={() => jump(chapter + 1)}>
              下一章
            </button>
            <button className="btn btn-primary" disabled={busy} onClick={close}>
              保存并返回
            </button>
          </header>
          <div role="status">{busy ? '正在读取…' : status}</div>
          <div className="reader-spread">
            {catalog && (
              <nav>
                <label>
                  本地 TXT 或 EPUB
                  <input
                    type="file"
                    disabled={busy}
                    accept=".txt,.epub"
                    onChange={(e) => {
                      const file = e.target.files?.[0]
                      e.target.value = ''
                      if (file)
                        void run(async () => {
                          if (file.size > 48 * 1024 * 1024) throw Error('当前支持 48 MB 以内的电子书')
                          const data = await invoke<SourceBook>(
                            'reader_unpack',
                            new Uint8Array(await file.arrayBuffer())
                          )
                          await load(
                            { name: file.name, fingerprint: data.fingerprint, chapters: chapters(data) },
                            true
                          )
                        })
                    }}
                  />
                </label>
                {copies.length > 0 && <strong>离线卷册 · {copies.length}</strong>}
                {copies.map((copy) => (
                  <button
                    className="btn"
                    key={copy.fingerprint}
                    disabled={busy || book?.fingerprint === copy.fingerprint}
                    onClick={() =>
                      void run(async () => {
                        const data = await cachedBook(key + '.' + copy.fingerprint)
                        if (!data) {
                          catalogCopies(list().filter((c) => c.fingerprint !== copy.fingerprint))
                          throw Error('缓存缺失，请重新导入')
                        }
                        await load(data, false)
                      })
                    }
                  >
                    {copy.name}
                  </button>
                ))}
                <details open={!book}>
                  <summary>Novelia 在线书库</summary>
                  <input aria-label="书名" value={query} onChange={(e) => search(e.target.value)} />
                  <button
                    className="btn"
                    disabled={busy}
                    onClick={() =>
                      void run(async () => {
                        files(undefined)
                        const data = await invoke<{ items: Title[] }>('reader_online', { query })
                        results(data.items)
                        if (!data.items.length) notice('没有匹配的书籍')
                      })
                    }
                  >
                    搜索
                  </button>
                  {titles.map((t) => (
                    <button
                      className="btn"
                      disabled={busy}
                      key={t.id}
                      onClick={() =>
                        void run(async () => {
                          const data = await invoke<{ volumeJp?: Volume[] }>('reader_online', {
                            query,
                            book: t.id
                          })
                          files({ id: t.id, list: data.volumeJp ?? [] })
                        })
                      }
                    >
                      {t.titleZh || t.title}
                    </button>
                  ))}
                  {volume && <div>选择卷与完整译版</div>}
                  {volume?.list.map((v) => (
                    <div key={v.volumeId}>
                      {v.volumeId}
                      {(Object.keys(editions) as (keyof typeof editions)[])
                        .filter((k) => v.total > 0 && v[k] >= v.total)
                        .map((k) => (
                          <button
                            disabled={busy}
                            key={k}
                            className="btn"
                            onClick={() => void download(volume.id, v.volumeId, k)}
                          >
                            {editions[k]}
                          </button>
                        ))}
                    </div>
                  ))}
                </details>
                {book && (
                  <>
                    <label>
                      字号 {size}
                      <input
                        type="range"
                        min="14"
                        max="34"
                        value={size}
                        onChange={(e) => {
                          resize(+e.target.value)
                          scroll(cursor.current)
                        }}
                      />
                    </label>
                    <label>
                      行距 {spacing}
                      <input
                        type="range"
                        min="1.3"
                        max="2.8"
                        step=".1"
                        value={spacing}
                        onChange={(e) => {
                          space(+e.target.value)
                          scroll(cursor.current)
                        }}
                      />
                    </label>
                    <button
                      className="btn"
                      disabled={busy}
                      onClick={() =>
                        void run(async () => {
                          if (!window.confirm('移除本机离线正文？进度和书签保留。')) return
                          remember()
                          await cachedBook(storageKey, null)
                          catalogCopies(list().filter((c) => c.fingerprint !== book.fingerprint))
                          set(undefined)
                        })
                      }
                    >
                      移除离线正文
                    </button>
                    <input placeholder="在当前段落添加笔记" value={note} onChange={(e) => edit(e.target.value)} />
                    <button
                      className="btn"
                      onClick={() => {
                        saveMarks([...marks, { ...point(), note }])
                        edit('')
                      }}
                    >
                      添加书签
                    </button>
                    {marks.map((m, i) => (
                      <div key={i}>
                        <button className="btn" onClick={() => jump(m.chapter, m.block)}>
                          {m.note || book.chapters[m.chapter]?.title}
                        </button>
                        <button className="btn" onClick={() => saveMarks(marks.filter((x) => x !== m))}>
                          移除
                        </button>
                      </div>
                    ))}
                    {book.chapters.map((c, i) => (
                      <button
                        key={i}
                        className={'btn ' + (chapter === i ? 'btn-primary' : '')}
                        onClick={() => jump(i)}
                      >
                        {c.title}
                      </button>
                    ))}
                  </>
                )}
              </nav>
            )}
            <article
              ref={page}
              tabIndex={0}
              style={{ fontSize: size, lineHeight: spacing }}
              onScroll={(e) => {
                const el = e.currentTarget
                let low = 0,
                  high = el.children.length
                while (low < high) {
                  const mid = (low + high) >> 1
                  if ((el.children[mid] as HTMLElement).offsetTop <= el.scrollTop + 10) low = mid + 1
                  else high = mid
                }
                cursor.current = Math.max(0, low - 1)
              }}
            >
              {current
                ? current.lines.map((line, i) => <p key={i}>{line}</p>)
                : '从左侧打开本地电子书，或搜索书名并选择译版。'}
            </article>
          </div>
        </dialog>
      )}
    </>
  )
}
