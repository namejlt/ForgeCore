import { describe, expect, it } from 'vitest'
import { renderMarkdown } from './markdown'

describe('renderMarkdown', () => {
  it('renders headings, lists, code blocks and inline formatting', () => {
    const html = renderMarkdown('# 标题\n\n- 第一项 **重要**\n- 第二项 `code`\n\n```ts\nconst value = 1 < 2\n```')
    expect(html).toContain('<h2>标题</h2>')
    expect(html).toContain('<ul><li>第一项 <strong>重要</strong></li><li>第二项 <code>code</code></li></ul>')
    expect(html).toContain('<pre class="fc-md-code"><code class="language-ts">const value = 1 &lt; 2</code></pre>')
  })

  it('renders tables and safe links while escaping raw html', () => {
    const html = renderMarkdown('| 项目 | 状态 |\n| --- | --- |\n| 登录 | 通过 |\n\n[文档](https://example.com/a?x=1&y=2) [危险](javascript:alert(1)) <script>alert(1)</script>')
    expect(html).toContain('<table><thead><tr><th>项目</th><th>状态</th></tr></thead><tbody><tr><td>登录</td><td>通过</td></tr></tbody></table>')
    expect(html).toContain('<a href="https://example.com/a?x=1&amp;y=2" target="_blank" rel="noopener noreferrer">文档</a>')
    expect(html).toContain('<a href="#">危险</a>')
    expect(html).not.toContain('<script>')
    expect(html).toContain('&lt;script&gt;')
  })

  it('supports blockquotes and task lists', () => {
    const html = renderMarkdown('> 审批意见\n\n- [x] 已确认范围\n- [ ] 待补充信息')
    expect(html).toContain('<blockquote><p>审批意见</p></blockquote>')
    expect(html).toContain('<span class="fc-md-task">☑</span> 已确认范围')
    expect(html).toContain('<span class="fc-md-task">☐</span> 待补充信息')
  })
})
