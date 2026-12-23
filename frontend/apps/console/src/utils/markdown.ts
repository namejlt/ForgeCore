const ESCAPES: Record<string, string> = {
  '&': '&amp;',
  '<': '&lt;',
  '>': '&gt;',
  '"': '&quot;',
  "'": '&#39;',
}

function escapeHtml(value: string): string {
  return value.replace(/[&<>"']/g, (character) => ESCAPES[character] ?? character)
}

function sanitizeUrl(value: string): string {
  const url = value.trim()
  if (!url) return '#'
  if (/^(https?:|mailto:)/i.test(url) || url.startsWith('/') || url.startsWith('#')) return url
  return '#'
}

function renderInline(source: string): string {
  let text = source
  const tokens: string[] = []
  const stash = (html: string): string => {
    const token = `\u0000T${tokens.length}\u0000`
    tokens.push(html)
    return token
  }

  text = text.replace(/`([^`\n]+)`/g, (_, code: string) => stash(`<code>${escapeHtml(code)}</code>`))
  text = text.replace(/!\[([^\]]*)\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g, (_, alt: string) => stash(`<span class="fc-md-image">[图片：${escapeHtml(alt || '未命名')}]</span>`))
  text = text.replace(/\[([^\]]+)\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g, (_, label: string, rawUrl: string) => {
    const url = sanitizeUrl(rawUrl)
    const external = /^https?:/i.test(url)
    return stash(`<a href="${escapeHtml(url)}"${external ? ' target="_blank" rel="noopener noreferrer"' : ''}>${renderInline(label)}</a>`)
  })

  text = escapeHtml(text)
  text = text.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
  text = text.replace(/__([^_]+)__/g, '<strong>$1</strong>')
  text = text.replace(/~~([^~]+)~~/g, '<del>$1</del>')
  text = text.replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<em>$2</em>')
  text = text.replace(/(^|[^_])_([^_\n]+)_/g, '$1<em>$2</em>')

  tokens.forEach((html, index) => {
    text = text.split(`\u0000T${index}\u0000`).join(html)
  })
  return text
}

function isTableSeparator(line: string): boolean {
  return /^\s*\|?\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?\s*$/.test(line)
}

function splitTableRow(line: string): string[] {
  return line.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map((cell) => cell.trim())
}

function isBlockStart(line: string): boolean {
  return /^(#{1,6})\s+/.test(line)
    || /^>\s?/.test(line)
    || /^\s*[-*+]\s+/.test(line)
    || /^\s*\d+[.)]\s+/.test(line)
    || /^(`{3,}|~{3,})/.test(line)
    || /^(\*{3,}|-{3,}|_{3,})\s*$/.test(line)
    || /^\u0000CODE\d+\u0000$/.test(line)
}

export function renderMarkdown(input: string | null | undefined): string {
  if (!input) return ''
  let source = String(input).replace(/\r\n?/g, '\n')
  const codeBlocks: string[] = []

  source = source.replace(/^(`{3,}|~{3,})([^\n]*)\n([\s\S]*?)^\1\s*$/gm, (_, _fence: string, info: string, code: string) => {
    const language = info.trim().split(/\s+/)[0]?.replace(/[^a-zA-Z0-9_+-]/g, '') ?? ''
    const className = language ? ` class="language-${language}"` : ''
    const html = `<pre class="fc-md-code"><code${className}>${escapeHtml(code.replace(/\n$/, ''))}</code></pre>`
    const index = codeBlocks.push(html) - 1
    return `\n\u0000CODE${index}\u0000\n`
  })

  const lines = source.split('\n')
  const output: string[] = []
  let index = 0

  while (index < lines.length) {
    const line = lines[index]
    if (!line.trim()) {
      index += 1
      continue
    }

    const codeMatch = line.trim().match(/^\u0000CODE(\d+)\u0000$/)
    if (codeMatch) {
      output.push(codeBlocks[Number(codeMatch[1])] ?? '')
      index += 1
      continue
    }

    const heading = line.match(/^(#{1,6})\s+(.+?)\s*#*\s*$/)
    if (heading) {
      const level = Math.min(heading[1].length + 1, 6)
      output.push(`<h${level}>${renderInline(heading[2])}</h${level}>`)
      index += 1
      continue
    }

    if (/^(\*{3,}|-{3,}|_{3,})\s*$/.test(line.trim())) {
      output.push('<hr>')
      index += 1
      continue
    }

    if (isTableSeparator(lines[index + 1] ?? '') && line.includes('|')) {
      const headers = splitTableRow(line)
      index += 2
      const rows: string[][] = []
      while (index < lines.length && lines[index].includes('|') && lines[index].trim()) {
        rows.push(splitTableRow(lines[index]))
        index += 1
      }
      const headerHtml = headers.map((cell) => `<th>${renderInline(cell)}</th>`).join('')
      const bodyHtml = rows.map((row) => `<tr>${headers.map((_, cellIndex) => `<td>${renderInline(row[cellIndex] ?? '')}</td>`).join('')}</tr>`).join('')
      output.push(`<div class="fc-md-table-wrap"><table><thead><tr>${headerHtml}</tr></thead><tbody>${bodyHtml}</tbody></table></div>`)
      continue
    }

    if (/^>\s?/.test(line)) {
      const quote: string[] = []
      while (index < lines.length && /^>\s?/.test(lines[index])) {
        quote.push(lines[index].replace(/^>\s?/, ''))
        index += 1
      }
      output.push(`<blockquote>${renderMarkdown(quote.join('\n'))}</blockquote>`)
      continue
    }

    if (/^\s*[-*+]\s+/.test(line)) {
      const items: string[] = []
      while (index < lines.length && /^\s*[-*+]\s+/.test(lines[index])) {
        const item = lines[index].replace(/^\s*[-*+]\s+/, '')
        const task = item.match(/^\[([ xX])\]\s+(.*)$/)
        items.push(`<li>${task ? `<span class="fc-md-task">${task[1].toLowerCase() === 'x' ? '☑' : '☐'}</span> ${renderInline(task[2])}` : renderInline(item)}</li>`)
        index += 1
      }
      output.push(`<ul>${items.join('')}</ul>`)
      continue
    }

    if (/^\s*\d+[.)]\s+/.test(line)) {
      const items: string[] = []
      while (index < lines.length && /^\s*\d+[.)]\s+/.test(lines[index])) {
        items.push(`<li>${renderInline(lines[index].replace(/^\s*\d+[.)]\s+/, ''))}</li>`)
        index += 1
      }
      output.push(`<ol>${items.join('')}</ol>`)
      continue
    }

    const paragraph: string[] = [line.trim()]
    index += 1
    while (index < lines.length && lines[index].trim() && !isBlockStart(lines[index]) && !isTableSeparator(lines[index + 1] ?? '')) {
      paragraph.push(lines[index].trim())
      index += 1
    }
    output.push(`<p>${paragraph.map((part) => renderInline(part)).join('<br>')}</p>`)
  }

  return output.join('')
}
