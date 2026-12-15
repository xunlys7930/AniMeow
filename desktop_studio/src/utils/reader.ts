export interface SourceBook {
  fingerprint: string
  text?: string
  files?: Record<string, string>
}
export interface Chapter {
  title: string
  lines: string[]
}
export interface Book {
  name: string
  fingerprint: string
  chapters: Chapter[]
}
export function chapters(source: SourceBook): Chapter[] {
  const result: Chapter[] = []
  if (source.text) {
    let chapter: Chapter = { title: '正文', lines: [] }
    for (const s of source.text.split(/\r\n?|\n/)) {
      const line = s.trim()
      if (!line) continue
      if (
        line.length < 100 &&
        /^(第[零〇一二三四五六七八九十百千两0-9]+[章节卷话回部]|序章|终章|后记|chapter\s+\d+)/i.test(line)
      ) {
        if (chapter.lines.length) result.push(chapter)
        chapter = { title: line, lines: [] }
      }
      chapter.lines.push(line)
    }
    if (chapter.lines.length) result.push(chapter)
  } else if (source.files) {
    const files = source.files
    const xml = (s: string) => new DOMParser().parseFromString(s, 'application/xml')
    const container = xml(files['META-INF/container.xml'] ?? '')
    const opf =
      container.querySelector('rootfile')?.getAttribute('full-path') ??
      Object.keys(files).find((k) => k.endsWith('.opf'))
    if (!opf) throw Error('电子书缺少目录')
    const pack = xml(files[opf])
    const paths = new Map(
      Array.from(pack.querySelectorAll('manifest item'), (el) => [el.getAttribute('id'), el.getAttribute('href')])
    )
    const seen = new Set<string>()
    for (const ref of pack.querySelectorAll('spine itemref')) {
      const href = paths.get(ref.getAttribute('idref'))
      if (!href) continue
      const path = decodeURIComponent(new URL(href, 'https://book.invalid/' + opf).pathname.slice(1))
      if (seen.has(path)) continue
      seen.add(path)
      const content = files[path]
      if (!content) throw Error('电子书缺少章节文件，请重新下载')
      // Parse inert XML only. Never insert book markup or fetch its resources.
      const doc = xml(content.replaceAll('&nbsp;', '&#160;'))
      if (doc.querySelector('parsererror')) throw Error('章节格式异常，无法安全打开')
      doc.querySelectorAll('script,style,rt').forEach((el) => el.remove())
      const title =
        doc.querySelector('h1,h2,h3')?.textContent?.trim() || doc.querySelector('title')?.textContent?.trim()
      const lines = Array.from(
        doc.querySelectorAll('body p,body h1,body h2,body h3,body li,body div:not(:has(p,div,li,h1,h2,h3))'),
        (e) => e.textContent?.trim() ?? ''
      ).filter(Boolean)
      if (lines.length) result.push({ title: title || '第 ' + (result.length + 1) + ' 章', lines })
    }
  }
  if (!result.length) throw Error('没有可读正文，原有阅读进度已保留')
  return result
}
export function cachedBook(key: string, write?: Book | null): Promise<Book | undefined> {
  return new Promise((resolve, reject) => {
    const opening = indexedDB.open('studio.reader.v1', 1)
    opening.onupgradeneeded = () => opening.result.createObjectStore('books')
    opening.onerror = () => reject(opening.error)
    opening.onsuccess = () => {
      const db = opening.result
      const tx = db.transaction('books', write === undefined ? 'readonly' : 'readwrite')
      const store = tx.objectStore('books')
      const req = write === undefined ? store.get(key) : write === null ? store.delete(key) : store.put(write, key)
      tx.oncomplete = () => {
        db.close()
        resolve(write === undefined ? req.result : undefined)
      }
      tx.onabort = () => {
        db.close()
        reject(tx.error)
      }
    }
  })
}
