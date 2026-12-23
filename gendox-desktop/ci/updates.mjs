// One manifest per build. The release job merges their platform entries without running repository code.
import { copyFileSync, readFileSync, writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

const suffix = { macos: '.app.tar.gz', linux: '.AppImage', windows: '-setup.exe' }
const filename = (version, platform) => `gendox-desktop-${version}-${platform}${suffix[platform.split('-')[0]]}`

export function updateManifest(version, platform, signature) {
  const [os, cpu] = platform.split('-')
  const arch = { x64: 'x86_64', arm64: 'aarch64' }[cpu]
  if (!signature.trim() || !suffix[os] || (!arch && platform !== 'macos-universal')) {
    throw new Error('Missing update signature or unsupported platform')
  }
  const targets = os === 'macos' ? ['darwin-aarch64', 'darwin-x86_64'] : [os + '-' + arch]
  const url = `https://github.com/ctrl-space-labs/gendox-core/releases/download/v${version}/${filename(version, platform)}`
  return { version, platforms: Object.fromEntries(targets.map(target => [target, { url, signature: signature.trim() }])) }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const [version, platform, source] = process.argv.slice(2)
  const dest = 'dist/' + filename(version, platform)
  if (platform === 'macos-universal') copyFileSync(source, dest)
  copyFileSync(source + '.sig', dest + '.sig')
  const manifest = updateManifest(version, platform, readFileSync(dest + '.sig', 'utf8'))
  writeFileSync(`dist/latest-${platform}.json`, JSON.stringify(manifest, null, 2))
}
