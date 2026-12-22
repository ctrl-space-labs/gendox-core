import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { test } from 'node:test'
import { files, readVersion, versionFormat, versionsIn, withVersion } from './version.mjs'

test('every version file carries the same version, in a format a tag can have', async () => {
  assert.match(await readVersion(), versionFormat)
})

test('a new version changes only the lines of Gendox itself', async () => {
  for (const [file, pattern] of files) {
    const text = await readFile(new URL(`../../${file}`, import.meta.url), 'utf8')
    const changed = withVersion(text, pattern, '98.7.6-beta.5')
    const lines = text.split('\n')
    const different = changed.split('\n').filter((line, i) => line !== lines[i])
    assert.equal(different.length, versionsIn(text, pattern).length, file)
    assert.ok(different.every(line => line.includes('98.7.6-beta.5')), file)
  }
})

test('only stable, beta and alpha versions are accepted', () => {
  for (const good of ['1.1.0', '1.1.0-beta.2', '1.1.0-alpha.10']) assert.match(good, versionFormat)
  for (const bad of ['v1.1.0', '1.1', '1.1.0-rc.1', '1.1.0-alpha', '1.1.0; id']) assert.doesNotMatch(bad, versionFormat)
})
