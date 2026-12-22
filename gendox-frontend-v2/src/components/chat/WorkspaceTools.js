import { useEffect, useState } from 'react'
import { Bookmark, Ellipsis, List, MessagesSquare, Quote } from 'lucide-react'
import Menu from 'src/components/ui/Menu'
import Dialog from 'src/components/ui/Dialog'
import { appendDraft, choices, readQuotes, withoutQuotes } from './workspace'

export function QuoteActions({ content, scroll, ask, quote }) {
  const [selection, setSelection] = useState(null)

  useEffect(() => {
    const read = () => {
      const selected = window.getSelection()
      const range = selected?.rangeCount && selected.getRangeAt(0)
      if (!range || range.collapsed || !content.current?.contains(range.commonAncestorContainer)) {
        setSelection(null)
        return
      }
      // Anchor to the passage in the scrolling pane without resizing the transcript.
      const bounds = range.getBoundingClientRect()
      const pane = scroll.current.getBoundingClientRect()
      const above = bounds.top - pane.top > 48
      const top = above ? bounds.top - 44 : Math.min(bounds.bottom + 6, pane.bottom - 44)
      setSelection({
        text: selected.toString().trim(),
        top: scroll.current.scrollTop + top - pane.top,
        left: bounds.left + bounds.width / 2 - pane.left
      })
    }
    document.addEventListener('selectionchange', read)
    return () => document.removeEventListener('selectionchange', read)
  }, [content, scroll])

  if (!selection?.text) return null
  const applySelection = action => {
    window.getSelection()?.removeAllRanges()
    action(selection.text)
  }

  return (
    <div
      className='gc-quote-actions'
      style={{ top: selection.top, '--selection-center': selection.left + 'px' }}
      onMouseDown={event => event.preventDefault()}
    >
      <button className='btn ghost s' onClick={() => applySelection(quote)}>
        <Quote className='lucide' /> Quote
      </button>
      <button className='btn ghost s' onClick={() => applySelection(ask)}>
        <MessagesSquare className='lucide' /> Ask in side chat
      </button>
    </div>
  )
}

export function ReplyShortcuts({ answer, draft, change, ready }) {
  const replies = ready && answer?.message && !answer.toolName ? choices(answer.message) : []
  if (!replies.length) return null

  return (
    <div className='gc-shortcuts'>
      {replies.map((text, i) => (
        <button key={i} className='btn' onClick={() => change(appendDraft(draft, text))}>
          {text}
        </button>
      ))}
    </div>
  )
}

const messageTitle = message => {
  const { text, quotes } = readQuotes(message || '')
  return (withoutQuotes(text).trim() || quotes[0] || 'Attachment').slice(0, 100)
}

export function WorkspaceTools({ scope, turns, draft, change, content }) {
  const template = withoutQuotes(draft).trim()
  const [dialog, setDialog] = useState('')
  const [saved, setSaved] = useState([])
  const [notice, setNotice] = useState('')
  const key = 'gendox.templates.' + scope
  useEffect(() => {
    if (dialog !== 'Workflows') return
    try {
      setSaved(JSON.parse(localStorage.getItem(key) || '[]'))
    } catch {
      setSaved([])
    }
  }, [dialog, key])

  const save = list => {
    try {
      localStorage.setItem(key, JSON.stringify(list))
      setSaved(list)
      setNotice('Saved on this device')
    } catch {
      setNotice('Could not save on this device')
    }
  }
  const insert = text => {
    change(appendDraft(draft, text))
    setDialog('')
  }
  return (
    <>
      <Menu
        up
        width={224}
        trigger={({ onClick }) => (
          <button type='button' className='btn ghost s icon' title='More chat tools' onClick={onClick}>
            <Ellipsis className='lucide' />
          </button>
        )}
      >
        <button
          type='button'
          className='mi'
          data-close-menu
          onClick={() => {
            setNotice('')
            setDialog('Workflows')
          }}
        >
          <Bookmark className='lucide' /> Workflows
        </button>
        {turns.length > 1 && (
          <button type='button' className='mi' data-close-menu onClick={() => setDialog('Jump to a message')}>
            <List className='lucide' /> Jump to a message
          </button>
        )}
      </Menu>
      <Dialog open={!!dialog} title={dialog} onClose={() => setDialog('')}>
        {dialog === 'Jump to a message' ? (
          turns.map((turn, index) => (
            <button
              key={turn.key}
              className='gc-message-link'
              onClick={() => {
                content.current?.querySelectorAll('.gc-turn')[index]?.scrollIntoView({ block: 'start' })
                setDialog('')
              }}
            >
              <span className='faint'>{index + 1}</span>
              <span>{messageTitle(turn.question?.message)}</span>
            </button>
          ))
        ) : (
          <div className='gc-templates'>
            <p className='muted sm'>
              Save instructions for this agent on this device. Insert a workflow to review it before sending. Quotes and
              files are excluded.
            </p>
            <button
              className='btn primary'
              disabled={!template || saved.includes(template)}
              onClick={() => save([template, ...saved])}
            >
              Save as workflow
            </button>
            {notice && (
              <p className='muted sm' role='status'>
                {notice}
              </p>
            )}
            {saved.map((text, index) => (
              <div key={index} className='gc-template'>
                <p style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{text}</p>
                <div className='gc-template-actions'>
                  <button className='btn' onClick={() => insert(text)}>
                    Insert
                  </button>
                  <button
                    className='btn'
                    onClick={async () => {
                      try {
                        await navigator.clipboard.writeText(text)
                        setNotice('Copied')
                      } catch {
                        setNotice('Select the text to copy it manually')
                      }
                    }}
                  >
                    Copy
                  </button>
                  <button className='btn ghost' onClick={() => save(saved.filter(t => t !== text))}>
                    Remove
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </Dialog>
    </>
  )
}
