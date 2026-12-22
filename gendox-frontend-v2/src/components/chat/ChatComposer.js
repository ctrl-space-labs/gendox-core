import { InlineInput } from './ChatQuotes'
import { inlineParts } from './workspace'
import { useEffect, useRef, useState } from 'react'
import { ArrowUp, AtSign, Paperclip, Search, X } from 'lucide-react'
import { displayFileName, formatBytes } from 'src/components/chat/chatUtils'
import FileTile from 'src/components/ui/FileTile'
import { useMentions } from 'src/components/chat/mentions'

const CONTEXT_LIMIT = 1_000_000

const ContextMeter = ({ lastReply }) => {
  // The summarization call measured the old context. Wait for the next turn to measure the new one.
  const compacted = lastReply.toolName === 'context_summary'
  const tokens = compacted ? null : lastReply.inputTokens
  const percent = tokens > 0 ? (tokens / CONTEXT_LIMIT) * 100 : 0
  const usage = percent < 1 ? '<1%' : Math.round(percent) + '%'
  const label = tokens > 0 ? usage + ' used' : compacted ? 'Compacted' : 'Unavailable'
  const detail = tokens > 0 ? tokens.toLocaleString() + ' / 1M input tokens' : 'Updates after the next reply'

  return (
    <button
      type='button'
      className='btn ghost s icon gc-meter'
      aria-label={`Context usage · ${label} · ${detail}`}
      onClick={event => event.currentTarget.focus()}
    >
      <svg width='18' height='18' viewBox='0 0 20 20' fill='none' strokeWidth='3' aria-hidden='true'>
        <circle cx='10' cy='10' r='8' stroke='var(--border-2)' />
        {percent > 0 && (
          <circle
            cx='10'
            cy='10'
            r='8'
            stroke='var(--accent)'
            strokeLinecap='round'
            pathLength='100'
            strokeDasharray={`${Math.min(percent, 100)} 100`}
            transform='rotate(-90 10 10)'
          />
        )}
      </svg>
      <span role='tooltip'>
        <strong>Context · {label}</strong>
        <span className='muted'>{detail}</span>
      </span>
    </button>
  )
}

const AttachmentTile = ({ attachment, onRetry, onRemove }) => {
  const busy = ['queued', 'uploading', 'deleting'].includes(attachment.status)
  const name = displayFileName(attachment.uploadedDoc?.title || attachment.file?.name || 'attachment')

  return (
    <span className={`gc-file ${busy ? 'loading' : ''}`}>
      {attachment.isImage && attachment.previewUrl ? (
        <img className='thumb' src={attachment.previewUrl} alt='' />
      ) : (
        <FileTile name={name} />
      )}
      <span style={{ minWidth: 0 }}>
        <span className='trunc' style={{ display: 'block' }}>
          {attachment.isImage && attachment.number ? 'image' + attachment.number + ' · ' : ''}
          {name}
        </span>
        <span className='faint sm'>
          {attachment.status === 'failed'
            ? 'Upload failed'
            : busy
            ? attachment.status === 'deleting'
              ? 'Removing…'
              : 'Uploading…'
            : formatBytes(attachment.file?.size)}
        </span>
      </span>
      {attachment.status === 'failed' && (
        <button type='button' className='btn s' onClick={() => onRetry(attachment)}>
          Retry
        </button>
      )}
      <button type='button' className='x' title='Remove' onClick={() => onRemove(attachment.id)}>
        <X className='lucide' />
      </button>
    </span>
  )
}

/**
 * The message box with text, attached files and Send.
 * Enter sends, Shift+Enter starts a new line. With `mentions`, @ mentions a task or document of the agent.
 */
const ChatComposer = ({
  value,
  onChange,
  onSend,
  onPaste,
  disabled,
  placeholder,
  attachments,
  onPickFiles,
  onRemoveAttachment,
  onRetry,
  onFind = null,
  replacesWaitingTurn,
  replacesRunningTurn,
  inputRef,
  mentions = false,
  lastReply,
  canCompact,
  inlineQuotes,
  lastCaret,
  tools,
  options = null
}) => {
  const fileInputRef = useRef(null)
  const [selected, setSelected] = useState(null)
  const command = selected && selected === value
  const selectCommand = label => {
    setSelected(label || null)
    onChange(label)
    inputRef.current?.focus()
  }
  const mention = useMentions({ enabled: mentions, inputRef, value, onChange, canCompact, selectCommand })

  useEffect(() => {
    if (selected && value !== selected) setSelected(null)
  }, [value, selected])

  // grow with the text, up to the CSS max-height
  useEffect(() => {
    const textarea = inputRef.current
    if (!textarea?.style) return
    textarea.style.height = 'auto'
    textarea.style.height = value ? Math.min(textarea.scrollHeight, 200) + 'px' : ''
  }, [value, inputRef, command])

  const submit = e => {
    e.preventDefault()
    if (!disabled && !command && value.trim() === '/compact') {
      mention.close()
      return selectCommand('/compact')
    }
    if (!disabled)
      onSend(
        inlineParts(value)
          .map((part, i) => (i % 2 ? part : mention.toMessage(part)))
          .join('')
      )
  }

  const quoted = (inlineQuotes || attachments?.length) && inlineParts(value).length > 1
  const Input = quoted ? InlineInput : 'textarea'
  const rememberCaret = () => {
    const input = inputRef.current
    if (!input || !window.getSelection()?.isCollapsed) return
    lastCaret.current = { value: input.value, offset: input.selectionStart }
  }

  return (
    <form className='gc-composer' onSubmit={submit}>
      {mention.popup}
      {attachments && attachments.length > 0 && (
        <div className='gc-files'>
          {attachments.map(attachment => (
            <AttachmentTile
              key={attachment.id}
              attachment={attachment}
              onRetry={onRetry}
              onRemove={onRemoveAttachment}
            />
          ))}
        </div>
      )}
      <div className={command ? 'gc-command' : undefined}>
        <Input
          readOnly={Boolean(command)}
          ref={inputRef}
          rows={quoted ? undefined : 1}
          placeholder={placeholder}
          aria-label='Message'
          value={value}
          onChange={e => {
            onChange(e.target.value)
            rememberCaret()
            mention.track()
          }}
          onSelect={() => {
            rememberCaret()
            mention.track()
          }}
          onKeyUp={rememberCaret}
          onPointerUp={rememberCaret}
          onBlur={mention.close}
          onPaste={onPaste}
          onKeyDown={e => {
            if (e.nativeEvent.isComposing) return
            if (command && ['Escape', 'Backspace', 'Delete'].includes(e.key)) {
              e.preventDefault()
              selectCommand('')
              return
            }
            if (mention.onKeyDown(e)) return
            if (e.key === 'Enter' && !e.shiftKey) submit(e)
          }}
        />
        {command && (
          <button
            type='button'
            className='btn ghost s icon'
            aria-label='Remove command'
            title='Remove command'
            onClick={() => selectCommand('')}
          >
            <X className='lucide' />
          </button>
        )}
      </div>
      <div className='gc-tools'>
        {mentions && !command && (
          <button
            type='button'
            className='btn ghost s icon'
            title='Mention a task or document (@)'
            onClick={mention.start}
          >
            <AtSign className='lucide' />
          </button>
        )}
        {onPickFiles && !command && (
          <>
            <input
              ref={fileInputRef}
              type='file'
              multiple
              hidden
              onChange={e => {
                onPickFiles(e.target.files)
                e.target.value = ''
              }}
            />
            <button
              type='button'
              className='btn ghost s icon'
              title='Attach files or images'
              onClick={() => fileInputRef.current?.click()}
            >
              <Paperclip className='lucide' />
            </button>
          </>
        )}
        {/* touch screens only (app.css): there is no Cmd/Ctrl+F */}
        {onFind && (
          <button type='button' className='btn ghost s icon gc-find-open' title='Find in chat' onClick={onFind}>
            <Search className='lucide' />
          </button>
        )}
        {tools}
        <span className='sp' />
        {options}
        {replacesWaitingTurn && (
          <span className='faint sm'>Sending starts a new turn and cancels pending tool calls.</span>
        )}
        {replacesRunningTurn && <span className='faint sm'>Sending stops this answer and starts a new one.</span>}
        {lastReply && <ContextMeter lastReply={lastReply} />}
        {replacesRunningTurn || replacesWaitingTurn ? (
          <button className='btn primary s' disabled={disabled}>
            Stop and send
          </button>
        ) : (
          <button className='btn primary s icon gc-send' aria-label='Send' disabled={disabled}>
            <ArrowUp className='lucide' />
          </button>
        )}
      </div>
    </form>
  )
}

export default ChatComposer
