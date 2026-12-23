import { execFileSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

export function releaseNotes(tag, message) {
  const [first, ...lines] = message.trim().split(/\r?\n/)
  const subject = first.trim()
  const legacy = 'Gendox ' + tag.slice(1)
  let title = subject || tag
  if (title === legacy || title.startsWith(legacy + ' ')) {
    title = tag + title.slice(legacy.length)
  } else if (title !== tag && !title.startsWith(tag + ' ')) {
    title = tag + ' — ' + title
  }
  const body = lines.join('\n').replace(/^\n+/, '')
  return { title, body }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const tag = process.argv[2]
  // Lightweight tags point at commits. Never publish the commit message or a tag signature.
  const [type, signature, contents] = execFileSync('git', [
    'for-each-ref', '--format=%(objecttype)%00%(contents:signature)%00%(contents)', 'refs/tags/' + tag
  ], { encoding: 'utf8' }).split('\0')
  const message = type === 'tag' ? contents.replace(signature, '') : ''
  console.log(JSON.stringify(releaseNotes(tag, message)))
}
