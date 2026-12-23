import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import test from 'node:test'

// Exercise the same bundle naming, CLI archives and manifest merge as the tag workflow.
test('a Mac and Linux prerelease serves the right update and CLI for each CPU', { skip: process.platform === 'win32' }, t => {
  const root = mkdtempSync(join(tmpdir(), 'gendox packaging '))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  const cwd = join(root, 'gendox-desktop')
  const version = '1.1.0-alpha.3'
  const targets = JSON.parse(readFileSync(new URL('./targets.json', import.meta.url))).filter(entry => entry.release)
  const manifests = []
  const fixture = (name, data = 'fixture') => {
    const path = join(cwd, name)
    mkdirSync(dirname(path), { recursive: true })
    writeFileSync(path, data)
  }
  fixture('../LICENSE')
  mkdirSync(join(cwd, 'ci'), { recursive: true })
  for (const script of ['package.sh', 'updates.mjs']) {
    copyFileSync(new URL(script, import.meta.url), join(cwd, 'ci', script))
  }
  for (const { platform, target, 'cli-targets': cli } of targets) {
    if (platform.startsWith('windows-')) continue
    const mac = platform === 'macos-universal'
    const bundle = `src-tauri/target/${target}/release/bundle`
    const app = mac ? 'macos/Gendox.app.tar.gz' : `appimage/Gendox_${version}.AppImage`
    fixture(`${bundle}/${app}`, platform)
    fixture(`${bundle}/${app}.sig`, `signature-${platform}\n`)
    for (const ext of mac ? ['dmg'] : ['deb', 'rpm']) fixture(`${bundle}/${ext}/Gendox_${version}.${ext}`)
    const triples = cli.split(' ')
    for (const triple of triples) fixture(`cli/target/${triple}/release/gendox`, triple)
    execFileSync('bash', ['ci/package.sh', version, platform, target, ...triples], {
      cwd, env: { ...process.env, PACKAGE_UPDATES: 'true' }
    })
    const prefix = `gendox-desktop-${version}-${platform}`
    const extensions = mac ? ['dmg', 'app.tar.gz', 'app.tar.gz.sig'] : ['AppImage', 'AppImage.sig', 'deb', 'rpm']
    const manifest = `latest-${platform}.json`
    const dist = join(cwd, 'dist')
    assert.deepEqual(readdirSync(dist).sort(), [
      ...extensions.map(ext => `${prefix}.${ext}`), manifest,
      ...triples.map(triple => `gendox-cli-${version}-${triple}.tar.gz`)
    ].sort())
    for (const triple of triples) {
      const archive = join(dist, `gendox-cli-${version}-${triple}.tar.gz`)
      assert.equal(execFileSync('tar', ['-xOf', archive, 'gendox'], { encoding: 'utf8' }), triple)
    }
    manifests.push(readFileSync(join(dist, manifest), 'utf8'))
  }
  const merged = JSON.parse(execFileSync('jq', ['-se', 'reduce .[] as $item ({}; . * $item)'], {
    input: manifests.join('\n')
  }))
  assert.equal(merged.version, version)
  for (const [key, platform] of Object.entries({
    'darwin-aarch64': 'macos-universal', 'darwin-x86_64': 'macos-universal',
    'linux-x86_64': 'linux-x64', 'linux-aarch64': 'linux-arm64'
  })) {
    assert.equal(merged.platforms[key]?.signature, `signature-${platform}`, key)
  }
})
