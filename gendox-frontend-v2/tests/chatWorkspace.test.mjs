import BigNumber from 'bignumber.js'
import test from 'node:test'
import assert from 'node:assert/strict'
import { appendDraft, organize, choices } from '../src/components/chat/workspace.js'

test('quotes and template inserts preserve a follow-up', () => {
  assert.equal(appendDraft('draft', 'question'), 'draft\n\nquestion')
  assert.equal(appendDraft('', 'question'), 'question')
})
test('pins sort first, decisions override settled chats', () => {
  const rows = ['a', 'b', 'c', 'd'].map(threadId => ({ threadId }))
  const prefs = { b: 'pinned', c: 'done', d: 'done' }
  const pending = new Set(['c'])
  assert.deepEqual(
    organize(rows, prefs, pending, 'active').map(t => t.threadId),
    ['c', 'b', 'a']
  )
  assert.deepEqual(organize(rows, prefs, pending, 'needs'), [rows[2]])
  assert.deepEqual(organize(rows, prefs, pending, 'done'), [rows[3]])
})
test('only trailing question lists become choices', () => {
  assert.deepEqual(choices('Which one?\n\n1. First\n2. Second'), ['First', 'Second'])
  assert.deepEqual(choices('Results\n- First\n- Second'), [])
})

test('sidebar and conversation list order active and pinned chats independently', async () => {
  const { moveRank } = await import('../src/components/chat/workspace.js')
  const rows = ['a', 'b', 'c', 'd', 'e', 'f'].map((threadId, i) => ({
    threadId,
    latestMessageCreatedAt: new Date(6000 - i * 1000).toISOString()
  }))
  const prefs = { d: 'pinned', e: 'pinned', f: 'pinned' }
  for (const offset of [0, 3]) {
    const [first, second, last] = rows.slice(offset)
    last.sortRank = moveRank(first, second)
    assert.ok(new BigNumber(last.sortRank).gt(moveRank(second, null)))
  }
  for (const view of ['active', 'all']) {
    assert.deepEqual(
      organize(rows, prefs, new Set(), view).map(t => t.threadId),
      ['d', 'f', 'e', 'a', 'c', 'b']
    )
  }
})

test('moving to either end and repeated midpoint inserts preserve precision', async () => {
  const { moveRank } = await import('../src/components/chat/workspace.js')
  const first = { sortRank: '10' }
  let next = { sortRank: moveRank(first, null) }
  assert.equal(next.sortRank, '9')
  assert.equal(moveRank(first, next), '9.5')
  assert.equal(moveRank(null, first), '11')
  for (let i = 0; i < 80; i++) {
    const rank = moveRank(first, next)
    assert.ok(new BigNumber(rank).lt(first.sortRank) && new BigNumber(rank).gt(next.sortRank))
    next = { sortRank: rank }
  }
})

test('quotes round trip as Markdown without changing the question', async () => {
  const { inlineQuote, inlineParts, quoteText, readQuotes } = await import('../src/components/chat/workspace.js')
  const quotes = ['First\n\nsecond paragraph', '> already quoted']
  const text = 'Compare these\n\nwith this > passage.'
  const passage = 'First & </q>\nsecond'
  const parts = inlineParts('before' + inlineQuote(passage) + 'after')
  assert.deepEqual([parts[0], quoteText(parts[1]), parts[2]], ['before', passage, 'after'])
  assert.deepEqual(readQuotes('> First\n> \n> second paragraph\n\n> > already quoted\n\n' + text), { quotes, text })
  assert.deepEqual(readQuotes('> test\nnot quoted'), { quotes: [], text: '> test\nnot quoted' })
})
