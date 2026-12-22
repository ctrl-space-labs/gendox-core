// The one version of the platform, the desktop app and the CLI.
//   node ci/version.mjs          prints it, or fails when the files disagree
//   node ci/version.mjs 1.2.0    writes it to every file
// The repository carries X.Y.Z. A release build writes the tag's version, such as 1.2.0-alpha.1.
import { readFile, writeFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

const root = new URL('../../', import.meta.url)
export const versionFormat = /^\d+\.\d+\.\d+(-(alpha|beta)\.\d+)?$/

// Each pattern captures what comes before the version. In a pom.xml that is the project's own
// artifactId, so the parent's and the dependencies' versions stay as they are.
const pom = name => new RegExp(`(<artifactId>${name}</artifactId>\\s*<version>)([^<]+)`, 'g')
const json = /^( {2}"version": ")([^"]+)/gm
const cargo = /^(\[package\]\nname = "[^"]+"\nversion = ")([^"]+)/gm
const lock = /^(name = "gendox-(?:desktop|cli|runner)"\nversion = ")([^"]+)/gm

export const files = [
  ['pom.xml', pom('gendox-core')],
  ['gendox-core-api/pom.xml', pom('gendox-core-api')],
  ['database/pom.xml', pom('database')],
  ['gendox-desktop/package.json', json],
  ['gendox-desktop/package-lock.json', /^( {2}(?: {4})?"version": ")([^"]+)(?=",\n {2}(?: {4})?"(?:lockfileVersion|license)")/gm],
  ['gendox-desktop/src-tauri/tauri.conf.json', json],
  ...['src-tauri', 'cli', 'runner'].flatMap(crate => [
    [`gendox-desktop/${crate}/Cargo.toml`, cargo],
    [`gendox-desktop/${crate}/Cargo.lock`, lock]
  ])
]

export const versionsIn = (text, pattern) => [...text.matchAll(pattern)].map(match => match[2])
export const withVersion = (text, pattern, version) => text.replace(pattern, (_, before) => before + version)

export async function readVersion() {
  const found = await Promise.all(files.map(async ([file, pattern]) =>
    [file, [...new Set(versionsIn(await readFile(new URL(file, root), 'utf8'), pattern))]]))
  const versions = new Set(found.flatMap(([, list]) => list))
  if (versions.size !== 1 || found.some(([, list]) => list.length !== 1)) {
    throw new Error('The version files disagree:\n' +
      found.map(([file, list]) => `  ${file}: ${list.join(', ') || 'not found'}`).join('\n'))
  }
  return [...versions][0]
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const version = process.argv[2]
  if (version) {
    if (!versionFormat.test(version)) throw new Error('Use X.Y.Z, X.Y.Z-beta.N or X.Y.Z-alpha.N')
    for (const [file, pattern] of files) {
      const url = new URL(file, root)
      await writeFile(url, withVersion(await readFile(url, 'utf8'), pattern, version))
    }
  }
  console.log(await readVersion())
}
