import assert from 'node:assert/strict'
import { test } from 'node:test'
import { releaseNotes } from './release-notes.mjs'

const tag = 'v1.1.0-alpha.4'
const title = tag + ' — Linux desktop and CLI'
const body = '- Fix Linux desktop startup\n- Add Linux desktop and CLI distribution\n- Support signed AppImage updates'

test('use the first line as the title and preserve the Markdown that follows', () => {
  for (const subject of [title, 'Gendox 1.1.0-alpha.4 — Linux desktop and CLI', 'Linux desktop and CLI']) {
    assert.deepEqual(releaseNotes(tag, subject + '\n\n' + body + '\n'), { title, body })
  }
})

test('the body can start on the second line and contain multiple paragraphs', () => {
  const markdown = '- Fix `gendox update`\n\n### Testing\n\nRun `gendox --version`.'
  assert.deepEqual(releaseNotes(tag, title + '\n' + markdown), { title, body: markdown })
})

test('a tag without a message uses the version alone', () => {
  assert.deepEqual(releaseNotes(tag, ''), { title: tag, body: '' })
})
