import BigNumber from 'bignumber.js'

export const appendDraft = (draft, text) => (draft ? draft + '\n\n' + text : text)

// Only suggest replies to an explicit question followed by a short list.
export function choices(text) {
  const lines = text.trim().split(/\n+/)
  const options = []
  while (lines.length) {
    const match = lines.at(-1).match(/^\s*(?:[-*]|\d+[.)])\s+(.{1,80})$/)
    if (!match) break
    options.unshift(match[1])
    lines.pop()
  }
  return lines.at(-1)?.trim().endsWith('?') && options.length >= 2 && options.length <= 5 ? options : []
}

// Keep decimals as strings over JSON. A timestamp orders untouched chats by
// recency. A small ID suffix breaks ties when two messages share a millisecond.
function rank(thread) {
  if (thread.sortRank != null) return new BigNumber(thread.sortRank)
  const time = Date.parse(thread.latestMessageCreatedAt || thread.threadCreatedAt) || 0
  const suffix = parseInt(thread.threadId.slice(0, 8), 16) || 0
  return new BigNumber(time).plus(new BigNumber(suffix).shiftedBy(-10))
}

export function moveRank(above, below) {
  if (!above && !below) return null
  if (!above) return rank(below).plus(1).toFixed()
  if (!below) return rank(above).minus(1).toFixed()
  return rank(above).plus(rank(below)).times('0.5').toFixed()
}

export function organize(rows, prefs, pending, view) {
  const section = id => (pending.has(id) ? 0 : prefs[id] === 'pinned' ? 1 : 2)
  return rows
    .filter(({ threadId: id }) => {
      if (view === 'needs') return pending.has(id)
      if (view === 'all') return true
      if (pending.has(id)) return view === 'active'
      if (view === 'done') return prefs[id] === 'done'
      return prefs[id] !== 'done'
    })
    .sort((a, b) => {
      const sectionOrder = section(a.threadId) - section(b.threadId)
      if (sectionOrder) return sectionOrder
      return rank(b).comparedTo(rank(a)) || a.threadId.localeCompare(b.threadId)
    })
}

// Inline quotes use the standard Markdown inline HTML tag. Treat its contents as text only.
export const inlineQuote = text => '<q>' + text.replaceAll('&', '&amp;').replaceAll('<', '&lt;') + '</q>'
export const inlineParts = text => text.split(/(<q>[^<]+<\/q>|\[(?:image|document)\d+: [^\]\n]+\])/g)

// Keep the filename in the message so the agent can resolve even a short image label.
export function fileReference(file, image, number) {
  const name = file.name.replace(/[\]\r\n]/g, '_')
  return '[' + (image ? 'image' : 'document') + number + ': ' + name + ']'
}

export const removeReferences = (text, refs) =>
  inlineParts(text).filter((part, i) => i % 2 === 0 || !refs.includes(part)).join('')
export const quoteText = part => part.slice(3, -4).replaceAll('&lt;', '<').replaceAll('&amp;', '&')
export const withoutQuotes = text => inlineParts(text).filter((_, i) => i % 2 === 0).join('')

// Also read the leading Markdown blocks sent by the earlier composer.
export function readQuotes(message = '') {
  const quotes = []
  let text = message
  while (text.startsWith('> ')) {
    const end = text.indexOf('\n\n')
    const lines = (end < 0 ? text : text.slice(0, end)).split('\n')
    if (!lines.every(line => line.startsWith('> '))) break
    quotes.push(lines.map(line => line.slice(2)).join('\n'))
    text = end < 0 ? '' : text.slice(end + 2)
  }
  return { quotes, text }
}
