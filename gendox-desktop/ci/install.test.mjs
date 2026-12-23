import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { delimiter, join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'

const scripts = fileURLToPath(new URL('../../gendox-frontend-v2/public/', import.meta.url))
const windows = process.platform === 'win32'

// Run the actual installers with local release files. Neither downloads nor PATH changes leave the fixture.
for (const ps of [false, true]) {
  const skip = ps ? !windows && spawnSync('pwsh', ['-Version']).error != null : windows
  test(ps ? 'Windows CLI installer' : 'Unix CLI installer', { skip }, t => {
    const dir = mkdtempSync(join(tmpdir(), 'gendox installer '))
    t.after(() => rmSync(dir, { recursive: true, force: true }))
    const bin = join(dir, 'bin')
    const exe = ps ? 'gendox.exe' : 'gendox'
    const target = ps ? 'aarch64-pc-windows-msvc.zip' : 'aarch64-apple-darwin.tar.gz'
    const env = {
      ...process.env,
      PATH: dir + delimiter + process.env.PATH,
      PROCESSOR_ARCHITEW6432: 'ARM64',
      GENDOX_INSTALL_DIR: bin,
      GENDOX_CHANNEL: '',
      GENDOX_VERSION: '',
      GENDOX_CHECK: ''
    }
    const script = readFileSync(join(scripts, ps ? 'install.ps1' : 'install.sh'), 'utf8')
    const mock = `
      function Invoke-RestMethod { param($Uri) Get-Content releases.json -Raw | ConvertFrom-Json }
      function Invoke-WebRequest { param($Uri,$OutFile,[switch]$UseBasicParsing)
        Copy-Item (Split-Path $Uri -Leaf) $OutFile
      }
    `
    if (!ps) {
      const stub = (name, body) => writeFileSync(join(dir, name), '#!/bin/sh\n' + body, { mode: 0o755 })
      stub('uname', 'case "$1" in -s) echo "${OS_NAME:-Darwin}";; -m) echo "${CPU:-x86_64}";; esac')
      stub('sysctl', 'echo "${ARM64:-1}"')
      stub('curl', 'for arg do case "$arg" in https://api.github.com/*) cat releases.json; exit;; https://*) cat "${arg##*/}"; exit;; esac; done; exit 1')
    }
    const run = (vars = {}, ok = true) => {
      const result = spawnSync(ps ? 'pwsh' : 'sh', ps ? ['-NoProfile', '-Command', mock + script] : [],
        { cwd: dir, input: ps ? undefined : script, env: { ...env, ...vars }, encoding: 'utf8' })
      assert.equal(result.status === 0, ok, result.stderr + result.stdout)
      return result.stdout
    }
    const installed = () => readFileSync(join(bin, exe), 'utf8')
    const release = (version, suffix = target) => {
      const name = `gendox-cli-${version}-${suffix}`
      writeFileSync(join(dir, exe), version)
      const pack = ps && !windows ? ['zip', name, exe] : ['tar', ps ? '-acf' : '-czf', name, exe]
      assert.equal(spawnSync(pack[0], pack.slice(1), { cwd: dir }).status, 0)
      const hash = createHash('sha256').update(readFileSync(join(dir, name))).digest('hex')
      writeFileSync(join(dir, 'SHA256SUMS'), hash + '  ' + name + '\n')
      return name
    }
    const releases = ['1.0.0', '2.0.0-beta.2', '2.0.0-beta.10', '2.0.0-alpha.11', '2.1.0-alpha.1', '9.0.0']
      .map(v => ({ tag_name: 'v' + v, draft: v === '9.0.0', prerelease: v.includes('-'),
        assets: [{ name: 'SHA256SUMS' }, { name: `gendox-cli-${v}-${target}` }] }))
    releases.push({ tag_name: 'v8.0.0', draft: false, prerelease: false, assets: [{ name: 'SHA256SUMS' }] })
    writeFileSync(join(dir, 'releases.json'), JSON.stringify(releases))
    run({ GENDOX_VERSION: '../invalid' }, false)
    run({ GENDOX_CHANNEL: 'nightly' }, false)
    run({ GENDOX_CHANNEL: 'ALPHA' }, false)
    assert.ok(!existsSync(join(bin, exe)))
    const stable = release('1.0.0')
    run()
    // A repeat install checks the release, but needs no archive for the same version.
    rmSync(join(dir, stable))
    assert.match(run(), /Keeping installed version 1\.0\.0/)
    assert.equal(installed(), '1.0.0')
    const beta = release('2.0.0-beta.10')
    const unrelated = join(bin, exe + '.old')
    writeFileSync(unrelated, 'keep')
    assert.match(run({ GENDOX_CHANNEL: 'beta', GENDOX_CHECK: '1' }), /2\.0\.0-beta\.10/)
    assert.equal(installed(), '1.0.0')
    writeFileSync(join(dir, beta), 'corrupt')
    run({ GENDOX_CHANNEL: 'beta' }, false)
    assert.equal(installed(), '1.0.0')
    rmSync(join(dir, beta))
    release('2.0.0-beta.10')
    run({ GENDOX_CHANNEL: 'beta' })
    assert.equal(installed(), '2.0.0-beta.10')
    assert.equal(readFileSync(unrelated, 'utf8'), 'keep')
    release('2.1.0-alpha.1')
    run({ GENDOX_CHANNEL: 'alpha' })
    assert.equal(installed(), '2.1.0-alpha.1')
    release('1.0.0')
    // No explicit channel keeps alpha. An explicit switch to stable waits for it to catch up.
    assert.match(run(), /Gendox alpha: 2\.1\.0-alpha\.1/)
    assert.match(run({ GENDOX_CHANNEL: 'stable', GENDOX_CHECK: '1' }), /Gendox stable: 1\.0\.0/)
    assert.match(run(), /Gendox alpha:/)
    run({ GENDOX_CHANNEL: 'stable' })
    assert.match(run(), /Gendox stable:/)
    assert.equal(installed(), '2.1.0-alpha.1')
    // A missing executable can be reinstalled even if its installation record remains.
    rmSync(join(bin, exe))
    run({ GENDOX_VERSION: 'v1.0.0' })
    assert.equal(installed(), '1.0.0')
    const record = join(bin, '.gendox-install')
    release('1.1.0')
    // A damaged record must never authorize replacing an existing program.
    writeFileSync(record, 'invalid stable\n')
    run({}, false)
    assert.equal(installed(), '1.0.0')
    rmSync(record)
    if (!windows) {
      const other = join(dir, 'other')
      writeFileSync(other, '1.0.0 stable\n')
      symlinkSync(other, record)
      run({}, false)
      assert.equal(readFileSync(other, 'utf8'), '1.0.0 stable\n')
      rmSync(record)
    }
    run({}, false)
    assert.equal(installed(), '1.0.0')
    assert.ok(!existsSync(record))
    const others = ps ? [
      ['x86_64-pc-windows-msvc.zip', { PROCESSOR_ARCHITEW6432: '', PROCESSOR_ARCHITECTURE: 'AMD64' }]
    ] : [
      ['x86_64-apple-darwin.tar.gz', { ARM64: '0' }],
      ['x86_64-unknown-linux-musl.tar.gz', { OS_NAME: 'Linux', CPU: 'x86_64' }],
      ['aarch64-unknown-linux-musl.tar.gz', { OS_NAME: 'Linux', CPU: 'aarch64' }]
    ]
    for (const [suffix, machine] of others) {
      rmSync(join(bin, exe))
      release('1.2.3', suffix)
      run(machine)
      assert.equal(installed(), '1.2.3')
    }
    // Install a specific older alpha in a separate directory, then discover a newer
    // published build. A draft and a release without this architecture must be skipped.
    for (const [suffix, machine] of [[target, {}], ...others]) {
      const location = join(dir, suffix)
      const env = { ...machine, GENDOX_INSTALL_DIR: location }
      const versions = ['1.1.0-alpha.2', '1.1.0-alpha.3', '1.1.0-alpha.4', '1.1.0-alpha.5']
      writeFileSync(join(dir, 'releases.json'), JSON.stringify(versions.map((v, i) => ({
        tag_name: 'v' + v, draft: i === 3, prerelease: true,
        assets: [{ name: 'SHA256SUMS' }, { name: `gendox-cli-${v}-${i === 2 ? 'other' : suffix}` }]
      }))))
      release(versions[0], suffix)
      run({ ...env, GENDOX_CHANNEL: 'alpha', GENDOX_VERSION: versions[0] })
      assert.equal(readFileSync(join(location, exe), 'utf8'), versions[0])
      release(versions[1], suffix)
      assert.match(run({ ...env, GENDOX_CHECK: '1' }), /1\.1\.0-alpha\.3/)
      run(env)
      run({ ...env, GENDOX_VERSION: versions[0] })
      assert.equal(readFileSync(join(location, exe), 'utf8'), versions[1])
    }
  })
}
