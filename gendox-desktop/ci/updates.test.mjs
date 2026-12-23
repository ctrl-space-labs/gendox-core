import assert from 'node:assert/strict'
import test from 'node:test'
import { updateManifest } from './updates.mjs'

test('a universal Mac update serves both architectures from the exact published tag', () => {
  const {version, platforms} = updateManifest('1.1.0-alpha.2', 'macos-universal', 'signed')
  assert.equal(version, '1.1.0-alpha.2')
  assert.deepEqual(platforms['darwin-x86_64'], platforms['darwin-aarch64'])
  assert.deepEqual(platforms['darwin-aarch64'], {
    signature: 'signed',
    url: 'https://github.com/ctrl-space-labs/gendox-core/releases/download/v1.1.0-alpha.2/gendox-desktop-1.1.0-alpha.2-macos-universal.app.tar.gz'
  })
})

test('only the right installer and architecture are offered on Linux and Windows', () => {
  for (const [platform, target, suffix] of [
    ['windows-x64','windows-x86_64','-setup.exe'],
    ['windows-arm64','windows-aarch64','-setup.exe'],
    ['linux-x64','linux-x86_64','.AppImage'],
    ['linux-arm64','linux-aarch64','.AppImage']
  ]) {
    const {platforms} = updateManifest('1.1.0', platform, 'signature')
    assert.deepEqual(Object.keys(platforms), [target])
    assert.ok(platforms[target].url.endsWith(platform + suffix))
  }
  assert.throws(() => updateManifest('1.1.0', 'macos-universal', ''))
  assert.throws(() => updateManifest('1.1.0', 'unknown', 'sig'))
})
