import { useEffect, useRef } from 'react'
import { ArrowUp, AtSign, Paperclip, Search, X } from 'lucide-react'
import { displayFileName, formatBytes } from 'src/components/chat/chatUtils'
import FileTile from 'src/components/ui/FileTile'
import { useMentions } from 'src/components/chat/mentions'

const AttachmentTile = ({ attachment, onRemove }) => {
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
  onFind = null,
  replacesWaitingTurn,
  replacesRunningTurn,
  inputRef,
  mentions = false,
  options = null
}) => {
  const fileInputRef = useRef(null)
  const mention = useMentions({ enabled: mentions, inputRef, value, onChange })

  // grow with the text, up to the CSS max-height
  useEffect(() => {
    const textarea = inputRef.current
    if (!textarea) return
    textarea.style.height = 'auto'
    textarea.style.height = value ? Math.min(textarea.scrollHeight, 200) + 'px' : ''
  }, [value, inputRef])

  const submit = e => {
    e.preventDefault()
    if (!disabled) onSend(mention.toMessage(value))
  }

  return (
    <form className='gc-composer' onSubmit={submit}>
      {mention.popup}
      {attachments && attachments.length > 0 && (
        <div className='gc-files'>
          {attachments.map(attachment => (
            <AttachmentTile key={attachment.id} attachment={attachment} onRemove={onRemoveAttachment} />
          ))}
        </div>
      )}
      <textarea
        ref={inputRef}
        rows={1}
        placeholder={placeholder}
        aria-label='Message'
        value={value}
        onChange={e => {
          onChange(e.target.value)
          mention.track()
        }}
        onSelect={mention.track}
        onBlur={mention.close}
        onPaste={onPaste}
        onKeyDown={e => {
          if (mention.onKeyDown(e)) return
          if (e.key === 'Enter' && !e.shiftKey) submit(e)
        }}
      />
      <div className='gc-tools'>
        {mentions && (
          <button type='button' className='btn ghost s icon' title='Mention a task or document (@)' onClick={mention.start}>
            <AtSign className='lucide' />
          </button>
        )}
        {onPickFiles && (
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
        <span className='sp' />
        {replacesWaitingTurn && <span className='faint sm'>Sending starts a new turn and cancels pending tool calls.</span>}
        {replacesRunningTurn && <span className='faint sm'>Sending stops this answer and starts a new one.</span>}
        {options}
        <button className='btn primary s icon gc-send' aria-label='Send' disabled={disabled}>
          <ArrowUp className='lucide' />
        </button>
      </div>
    </form>
  )
}

export default ChatComposer
