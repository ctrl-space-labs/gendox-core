import { forwardRef, useImperativeHandle, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { FileText, Image, Pencil, Quote, X } from 'lucide-react'
import Dialog from 'src/components/ui/Dialog'
import { MentionText } from './mentions'
import { inlineQuote, inlineParts, quoteText } from './workspace'

function FileLabel({ part }) {
  const separator = part.indexOf(': ')
  const name = part.slice(separator + 2, -1)
  const image = part.startsWith('[image')
  const Icon = image ? Image : FileText
  return (
    <>
      <Icon className='lucide' />
      <span className='trunc' title={name}>{image ? part.slice(1, separator) : name}</span>
    </>
  )
}

const Passage = ({ text }) => (
  <span className='gc-quote'>
    <Quote className='lucide' />
    {text}
  </span>
)

export function SentText({ legacy, text }) {
  return (
    <>
      {legacy.map((quote, i) => (
        <div key={i}>
          <Passage text={quote} />
        </div>
      ))}
      {inlineParts(text).map((part, i) =>
        i % 2 === 0 ? <MentionText key={i} text={part} /> :
          part.startsWith('[') ? <span key={i} className='gc-file-ref'><FileLabel part={part} /></span> :
            <Passage key={i} text={quoteText(part)} />
      )}
    </>
  )
}

// Each inline reference is one non-editable node. Expose offsets in the serialized text to the existing @ picker.
const content = node => node.dataset?.part ?? node.textContent
const serialize = root => Array.from(root.childNodes, content).join('')

export const InlineInput = forwardRef(function InlineInput(
  { value, onChange, onSelect, placeholder, rows, ...events },
  ref
) {
  const root = useRef(null)
  const caret = useRef(value.length)
  const [chips, setChips] = useState([])
  const [editing, setEditing] = useState(null)

  function remember() {
    const selection = window.getSelection()
    if (!selection?.rangeCount || !root.current.contains(selection.anchorNode)) return
    const range = selection.getRangeAt(0).cloneRange()
    range.setStart(root.current, 0)
    caret.current = serialize(range.cloneContents()).length
  }

  function place(offset) {
    caret.current = offset
    for (const node of root.current.childNodes) {
      if (node.nodeType === Node.TEXT_NODE && offset <= node.length) {
        window.getSelection().collapse(node, Math.max(0, offset))
        return
      }
      offset -= content(node).length
    }
    window.getSelection().collapse(root.current, root.current.childNodes.length)
  }

  useImperativeHandle(ref, () => ({
    get value() {
      return serialize(root.current)
    },
    get selectionStart() {
      return caret.current
    },
    get selectionEnd() {
      return caret.current
    },
    focus() {
      root.current.focus()
      place(caret.current)
    },
    setSelectionRange: place
  }))

  // Leave native typing, selection and IME composition alone. Rebuild only on external edits.
  useLayoutEffect(() => {
    const editor = root.current
    if (serialize(editor) === value) return
    const next = []
    const nodes = inlineParts(value).map((part, i) => {
      if (i % 2 === 0) return document.createTextNode(part)
      const node = document.createElement('span')
      node.contentEditable = 'false'
      node.className = part.startsWith('[') ? 'gc-file-ref' : 'gc-quote'
      node.dataset.part = part
      next.push(node)
      return node
    })
    editor.replaceChildren(...nodes)
    setChips(next)
    if (document.activeElement === editor) place(caret.current)
  }, [value])

  function replace(node, text) {
    const before = document.createRange()
    before.selectNodeContents(root.current)
    before.setEndBefore(node)
    const start = serialize(before.cloneContents()).length
    const part = text ? inlineQuote(text) : ''
    const end = start + part.length
    onChange({ target: { value: value.slice(0, start) + part + value.slice(start + node.dataset.part.length) } })
    setEditing(null)
    requestAnimationFrame(() => {
      ref.current?.focus()
      ref.current?.setSelectionRange(end, end)
    })
  }

  return (
    <>
      <div
        {...events}
        ref={root}
        role='textbox'
        aria-multiline='true'
        className='gc-inline-input'
        contentEditable='plaintext-only'
        onSelect={() => {
          remember()
          onSelect()
        }}
        onInput={() => {
          remember()
          onChange({ target: { value: serialize(root.current) } })
        }}
      />
      {chips.map((node, i) =>
        createPortal(
          node.dataset.part.startsWith('[') ? <FileLabel part={node.dataset.part} /> :
          <>
            <Quote className='lucide' />
            <button
              type='button'
              title='Edit quote'
              aria-label='Edit quote'
              onClick={() => setEditing({ node, text: quoteText(node.dataset.part) })}
            >
              <span className='trunc'>{quoteText(node.dataset.part)}</span>
              <Pencil className='lucide' />
            </button>
            <button className='gc-remove-quote' type='button' title='Remove quote' onClick={() => replace(node, '')}>
              <X className='lucide' />
            </button>
          </>,
          node,
          i
        )
      )}
      {editing && (
        <Dialog open title='Edit quote' onClose={() => setEditing(null)}>
          <textarea
            className='input'
            rows={5}
            aria-label='Quoted passage'
            value={editing.text}
            onChange={event => setEditing({ ...editing, text: event.target.value })}
          />
          <div className='row'>
            <span className='sp' />
            <button type='button' className='btn ghost' onClick={() => setEditing(null)}>
              Cancel
            </button>
            <button
              type='button'
              className='btn primary'
              disabled={!editing.text.trim()}
              onClick={() => replace(editing.node, editing.text.trim())}
            >
              Save
            </button>
          </div>
        </Dialog>
      )}
    </>
  )
})
