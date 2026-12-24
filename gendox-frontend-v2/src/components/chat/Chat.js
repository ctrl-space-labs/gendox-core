import { QuoteActions, ReplyShortcuts, WorkspaceTools } from './WorkspaceTools'
import { fileReference, inlineQuote, removeReferences } from './workspace'
import useChatDraft from './useChatDraft'
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { useRouter } from 'next/router'
import { shallowEqual, useDispatch, useSelector } from 'react-redux'
import { ArrowLeft, ChevronDown, FileUp, History, Plus, SquarePen, X } from 'lucide-react'
import { useAuth } from 'src/authentication/useAuth'
import { useIFrameMessageManager } from 'src/authentication/context/IFrameMessageManagerContext'
import {
  ACTIVE_COMPLETION_STATUSES,
  MAIN_CHAT,
  chatActions,
  fetchMessageMetadata,
  recoverCompletion,
  selectChatSession,
  sendMessage,
  setMessageFeedback,
  submitClientToolResult
} from 'src/store/chat/gendoxChat'
import {
  enqueueFiles,
  uploadQueuedAttachments,
  removeLocalOnly,
  deleteUploadedAttachment,
  clearAll,
  selectChatAttachments
} from 'src/store/chatAttachments/chatAttachments'
import { ChatKeyContext } from 'src/components/chat/chatKey'
import {
  buildTurns,
  groupThreadsByDate,
  imageFilesFromPaste,
  toPlainPreview,
  hasSameContent,
  withUniqueFileName
} from 'src/components/chat/chatUtils'
import Avatar from 'src/components/ui/Avatar'
import Spinner from 'src/components/ui/Spinner'
import ChatTurn from 'src/components/chat/ChatTurn'
import ChatComposer from 'src/components/chat/ChatComposer'
import AgentOptions from 'src/components/chat/AgentOptions'
import MessagePicker from 'src/components/chat/MessagePicker'
import ChatFindBar from 'src/components/chat/ChatFindBar'
import ChatSources from 'src/components/chat/ChatSources'
import ChatDeepThinking from 'src/components/chat/ChatDeepThinking'
import ClientToolApprovals from 'src/components/client-tools/ClientToolApprovals'
import RunningCommands from 'src/components/client-tools/RunningCommands'
import useVisibleThread from 'src/hooks/useVisibleThread'
import ArtifactView from 'src/components/artifacts/ArtifactView'
import ChatArtifacts from 'src/components/artifacts/ChatArtifacts'
import { artifactsOf, latestVersionsOf, latestWidgetOf } from 'src/components/artifacts/artifactUtils'

const COMPLETION_POLL_MS = 2000

// #RRGGBB, or #RRGGBBAA with transparency
const HEX_COLOR = /^#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$/

// Dark text on a light accent, white on a dark one
const textOn = hex => {
  const [r, g, b] = [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16))

  return 0.299 * r + 0.587 * g + 0.114 * b > 150 ? '#1b1d31' : '#ffffff'
}

/**
 * The widget's look from the agent's chat settings: its theme, and its accent and background colours as theme tokens.
 * AUTO follows the visitor's device.
 */
const widgetLook = settings => {
  if (!settings) return {}
  const prefersDark = typeof window !== 'undefined' && window.matchMedia?.('(prefers-color-scheme: dark)').matches
  const theme = { LIGHT: 'light', DARK: 'dark', AUTO: prefersDark ? 'dark' : 'light' }[settings.theme]
  const style = {}
  if (HEX_COLOR.test(settings.accentColor || '')) {
    style['--accent'] = settings.accentColor
    style['--accent-text'] = settings.accentColor
    style['--accent-soft'] = `color-mix(in srgb, ${settings.accentColor} 14%, transparent)`
    style['--btn-bg'] = settings.accentColor
    style['--accent-fg'] = textOn(settings.accentColor)
  }
  if (HEX_COLOR.test(settings.backgroundColor || '')) {
    style['--bg'] = settings.backgroundColor
    style['--side-bg'] = settings.backgroundColor
    style['--surface'] = settings.backgroundColor
  }

  return { theme, style }
}

const greetingTime = () => {
  const hour = new Date().getHours()

  return hour < 12 ? 'morning' : hour < 18 ? 'afternoon' : 'evening'
}

/**
 * THE chat: one implementation for the page, the website widget and side panels.
 * Its layout follows the width of its container (container queries on .gc), not the page;
 * the props only switch features. Give its parent a height and it fills it.
 *
 * It shows the thread in the chat store; the page keeps that store in step with the URL through useChat().
 *
 * @param variant - 'page' | 'window' | 'widget' | 'panel' (density only)
 * @param header - agent header with history / new conversation / close (widget, panels)
 * @param threadsDrawer - a "Your conversations" drawer opened from the header
 * @param greeting - the empty state
 * @param attach - attach files and images
 * @param sources - the sources button under each answer
 * @param onOpenSources(threadId, answer) - where an answer's sources open instead of the sheet (the agent home: a tab)
 * @param onOpenArtifact(threadId, { artifactId, version }) - where an artifact opens instead of the sheet (the agent home: a tab)
 * @param documentHref - (source) => link to a document inside the app; without it, documents show as quotes
 * @param poweredBy - true | 'small'; the agent's branding can make it small or take it away
 * @param chatSettings - the look to show instead of the agent's saved one (Deploy's live preview)
 * @param prefill - text put in the message box, e.g. "In “Returns policy”, "; set again to put it back
 * @param onNewThread, onOpenThread(thread), onClose - what the header buttons and the drawer do
 * @param chatKey - which chat in the store this one shows (several can be on screen at once); see useChatSession
 * @param agentOptions - the agent's model and approval mode beside Send, chosen per agent on this device
 */
const Chat = ({
  token,
  variant = 'page',
  header = false,
  threadsDrawer = false,
  greeting = true,
  attach = true,
  sources = true,
  onOpenSources,
  onOpenArtifact,
  documentHref = null,
  footnote = 'Answers cite their sources. AI can make mistakes.',
  poweredBy = false,
  chatSettings,
  placeholder,
  prefill,
  initialQuote,
  onAskSeparately,
  draftId,
  agentPicker,
  onNewThread,
  onOpenThread,
  onClose,
  mentions = false,
  agentOptions = false,
  chatKey = MAIN_CHAT
}) => {
  const dispatch = useDispatch()
  const router = useRouter()
  const auth = useAuth()
  const iFrameMessageManager = useIFrameMessageManager()
  const { organizationId, projectId } = router.query

  const threads = useSelector(state => state.gendoxChat.threads)
  const {
    currentThread,
    isSendingMessage,
    isLoadingMessages,
    isDeepThinking,
    currentMessageMetadata,
    isLoadingMetadata,
    completionStatus,
    isStreaming
  } = useSelector(state => selectChatSession(state, chatKey), shallowEqual)
  const { items: attachments, isUploading, isDeleting } = useSelector(
    state => selectChatAttachments(state, chatKey),
    shallowEqual
  )


  const [sourcesMessageId, setSourcesMessageId] = useState(null)
  const [openArtifact, setOpenArtifact] = useState(null) // { artifactId, version } in the sheet
  const [artifactTitle, setArtifactTitle] = useState('')
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [drawerSearch, setDrawerSearch] = useState('')
  const [isDragging, setIsDragging] = useState(false)

  const scrollRef = useRef(null)
  const visibilityRef = useRef(null)
  const inputRef = useRef(null)
  // Selecting an answer can reset the browser's textarea selection before Quote is clicked.
  const lastCaret = useRef(null)
  const dragDepth = useRef(0)
  const attachmentsRef = useRef([])

  const agent = currentThread?.agent
  const agentName = agent?.fullName || ''
  const messages = currentThread?.messages
  const lastReply = messages?.findLast(m => m.role === 'assistant' && !m.isStreaming)
  const threadId = currentThread?.threadId
  useVisibleThread(threadId, visibilityRef)

  const turns = useMemo(() => buildTurns(messages, auth.user?.id), [messages, auth.user?.id])
  const artifactVersions = useMemo(() => latestVersionsOf(messages), [messages])
  const threadArtifacts = useMemo(() => artifactsOf(messages), [messages])
  const latestWidget = useMemo(() => latestWidgetOf(messages), [messages])
  const uploaded = attachments.filter(a => a.status === 'uploaded')
  // A turn that runs without a stream on this page (after a reload, or while it waits for tools) is followed by polling
  const followsTurnByPolling = !isStreaming && ACTIVE_COMPLETION_STATUSES.includes(completionStatus)

  // Only this page's own request blocks a new question. A turn followed by polling may have stopped on the server
  // (its status is guessed from the last message for 5 minutes), and a new question ends a turn that waits for tools.
  const isBusy = (isSendingMessage && !followsTurnByPolling) || isDeepThinking
  const isChatting = turns.length > 0 || isBusy
  // Sending while the agent works stops its turn and starts a new one
  const canCompact = Boolean(lastReply) && !isBusy && !followsTurnByPolling && !attachments.length
  const workspace = Boolean(onAskSeparately && auth.user?.id && organizationId && projectId)
  const scope = workspace ? [auth.user.id, organizationId, projectId].join('.') : null
  const draftPrefix = 'gendox.draft.' + scope + '.'
  const draftKey = workspace ? draftPrefix + (threadId || draftId) : null
  const { message, setMessage } = useChatDraft(draftKey, draftPrefix + chatKey, initialQuote, attachments)
  const working = isBusy || followsTurnByPolling
  const canSend =
    Boolean(agent) && !attachments.some(a => a.status === 'failed') && !isDeepThinking && !isUploading && !isDeleting &&
    (message.trim() === '/compact' ? canCompact : message.trim() !== '' || uploaded.length > 0)

  // a different thread starts clean
  useEffect(() => {
    dispatch(clearAll(chatKey))
    setSourcesMessageId(null)
    setOpenArtifact(null)
    setDrawerOpen(false)
  }, [threadId, projectId, chatKey, dispatch])

  useEffect(() => {
    attachmentsRef.current = attachments
  }, [attachments])

  useEffect(() => {
    if (initialQuote) {
      requestAnimationFrame(() => inputRef.current?.focus())
      return
    }
    if (!prefill) return
    setMessage(previous => (workspace && previous) || prefill)
    const input = inputRef.current
    if (!input) return
    input.focus()
    input.setSelectionRange(prefill.length, prefill.length)
  }, [prefill, initialQuote])

  useEffect(() => {
    return () => {
      attachmentsRef.current.forEach(a => {
        if (a.previewUrl) URL.revokeObjectURL(a.previewUrl)
      })
    }
  }, [])

  const checkCompletion = () => {
    if (!currentThread?.threadId) return
    dispatch(
      recoverCompletion({
        threadId: currentThread.threadId,
        projectId: currentThread.projectId,
        organizationId: currentThread.organizationId,
        token,
        iFrameMessageManager,
        chatKey
      })
    )
  }

  // once per opened thread: a turn may still be running from before the page loaded
  useEffect(() => {
    checkCompletion()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [threadId, chatKey])

  useEffect(() => {
    if (!threadId || !followsTurnByPolling) return
    const timer = setInterval(checkCompletion, COMPLETION_POLL_MS)

    return () => clearInterval(timer)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [threadId, followsTurnByPolling, chatKey])

  // the host page answers the client tools it ran; their results continue the turn
  useEffect(() => {
    const manager = iFrameMessageManager?.messageManager
    if (!manager || !currentThread?.projectId) return
    const handler = event => {
      if (event.type !== 'gendox.events.chat.message.tool_calls.response') return
      for (const result of event.payload || []) {
        if (result.threadId !== currentThread.threadId) continue
        dispatch(
          submitClientToolResult({
            result,
            token,
            projectId: currentThread.projectId,
            organizationId: currentThread.organizationId,
            iFrameMessageManager,
            chatKey
          })
        )
      }
    }
    manager.addHandler(handler)
    manager.sendMessage({ type: 'gendox.events.chat.message.tool_calls.ready', payload: { threadId: currentThread.threadId } })

    return () => manager.removeHandler(handler)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [currentThread?.threadId, currentThread?.projectId, token, dispatch, iFrameMessageManager, chatKey])

  // Follow the conversation as it grows. Only the reader scrolling up stops it, and coming back to the bottom
  // (within 10px) resumes it: a scroll event that arrives after the content grew under a scroll to the bottom does not.
  const followRef = useRef(true)
  const lastScrollTopRef = useRef(0)
  const threadContentRef = useRef(null)
  const findRef = useRef(null)
  const atBottom = scroller => scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight < 10
  const onScroll = event => {
    const scroller = event.currentTarget
    if (atBottom(scroller)) followRef.current = true
    else if (scroller.scrollTop < lastScrollTopRef.current) followRef.current = false
    lastScrollTopRef.current = scroller.scrollTop
  }
  useEffect(() => {
    followRef.current = true
    lastScrollTopRef.current = 0
  }, [threadId])

  const scrollToEnd = () => {
    followRef.current = true
    const scroller = scrollRef.current
    if (scroller) scroller.scrollTop = scroller.scrollHeight
  }

  const jumpToTurn = index => {
    const scroller = scrollRef.current
    const turn = threadContentRef.current?.querySelectorAll(':scope > .gc-turn')[index]
    if (!scroller || !turn) return
    scroller.scrollTop = turn.offsetTop - 16
    followRef.current = atBottom(scroller)
  }

  // a tool that waits for the user's approval is brought into view
  const approvalsWaiting = useSelector(
    state => state.toolApprovals.pending.filter(request => request.threadId === threadId).length
  )
  useEffect(() => {
    if (approvalsWaiting > 0 && followRef.current) scrollToEnd()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [approvalsWaiting])

  useEffect(() => {
    const scroller = scrollRef.current
    const content = threadContentRef.current
    if (!scroller || !content) return
    const observer = new ResizeObserver(() => {
      if (followRef.current) scroller.scrollTop = scroller.scrollHeight
    })
    observer.observe(scroller)
    observer.observe(content)

    return () => observer.disconnect()
  }, [isLoadingMessages, threadId])

  function send(text, docs) {
    if (!agent || isDeepThinking) return
    scrollToEnd()
    return dispatch(
      sendMessage({
        user: auth.user,
        currentThread,
        message: text,
        uploadedDocs: docs,
        organizationId,
        iFrameMessageManager,
        token,
        chatKey
      })
    )
  }

  // the composer sends the text with its mentions as links
  const handleSend = (text = message) => {
    if (!canSend) return
    // Clearing the composer revokes its previews. The sent message owns its own URL for the same local file.
    const docs = uploaded.map(({ uploadedDoc, file, isImage }) =>
      isImage ? { ...uploadedDoc, previewUrl: URL.createObjectURL(file) } : uploadedDoc
    )
    send(text, docs)?.then(result => {
      if (workspace && sendMessage.rejected.match(result)) {
        setMessage(current => current || removeReferences(text, attachments.map(item => item.reference)))
      }
    })
    setMessage('')
    dispatch(clearAll(chatKey))
  }

  // Restore the selection before another keystroke or file selection can arrive.
  const pendingCaret = useRef(null)
  useLayoutEffect(() => {
    const offset = pendingCaret.current
    if (offset == null) return
    pendingCaret.current = null
    inputRef.current?.focus()
    inputRef.current?.setSelectionRange(offset, offset)
    lastCaret.current = { value: message, offset }
  }, [message])

  const insertInline = text =>
    setMessage(current => {
      const at = lastCaret.current?.value === current ? lastCaret.current.offset : current.length
      pendingCaret.current = at + text.length
      return current.slice(0, at) + text + current.slice(at)
    })

  const addFiles = async fileList => {
    const files = Array.from(fileList || [])
    if (!files.length || !currentThread) return

    // A file that is already attached is referenced again, not uploaded again
    const attached = await Promise.all(
      files.map(async file => {
        const same = await Promise.all(
          attachments.map(a => a.status !== 'deleting' && hasSameContent(a.file, file).catch(() => false))
        )
        return attachments[same.indexOf(true)]
      })
    )
    const counts = { image: 0, document: 0 }
    for (const item of attachments) {
      const kind = item.isImage ? 'image' : 'document'
      counts[kind] = Math.max(counts[kind], item.number || 0)
    }
    const items = files.map((original, i) => {
      if (attached[i]) return attached[i]
      const file = withUniqueFileName(original)
      const isImage = file.type?.startsWith('image/')
      const number = ++counts[isImage ? 'image' : 'document']

      return {
        id: `${file.name}-${file.size}-${file.lastModified}-${Math.random().toString(16).slice(2)}`,
        file,
        isImage,
        number,
        reference: fileReference(original, isImage, number),
        previewUrl: isImage ? URL.createObjectURL(file) : null,
        status: 'queued',
        error: null,
        uploadedDoc: null
      }
    })
    const newItems = items.filter(item => !attached.includes(item))
    insertInline(items.map(item => item.reference).join(' '))
    dispatch(enqueueFiles({ chatKey, items: newItems }))
    newItems.forEach(upload)
  }

  const upload = item => {
    dispatch(uploadQueuedAttachments({ items: [item], organizationId, projectId, token, chatKey }))
  }

  const removeAttachment = async attachmentId => {
    const item = attachments.find(a => a.id === attachmentId)
    if (!item) return

    if (item.uploadedDoc?.documentId) {
      const result = await dispatch(
        deleteUploadedAttachment({
          attachmentId,
          documentId: item.uploadedDoc.documentId,
          organizationId,
          projectId,
          token,
          chatKey
        })
      )
      if (deleteUploadedAttachment.rejected.match(result)) return
    } else {
      dispatch(removeLocalOnly({ chatKey, id: attachmentId }))
    }
    setMessage(current => removeReferences(current, [item.reference]))
  }

  const handlePaste = e => {
    if (!attach) return
    const imageFiles = imageFilesFromPaste(e)
    if (imageFiles.length > 0) {
      e.preventDefault()
      addFiles(imageFiles)
    }
  }

  const dragHandlers = attach
    ? {
        onDragEnter: e => {
          e.preventDefault()
          dragDepth.current++
          setIsDragging(true)
        },
        onDragLeave: () => {
          if (--dragDepth.current <= 0) {
            dragDepth.current = 0
            setIsDragging(false)
          }
        },
        onDragOver: e => e.preventDefault(),
        onDrop: e => {
          e.preventDefault()
          dragDepth.current = 0
          setIsDragging(false)
          if (e.dataTransfer?.files?.length) addFiles(e.dataTransfer.files)
        }
      }
    : {}

  const openSources = answer => {
    if (onOpenSources) return onOpenSources(threadId, answer)
    setOpenArtifact(null)
    dispatch(fetchMessageMetadata({ thread: currentThread, message: answer, token, chatKey }))
    setSourcesMessageId(answer.messageId)
  }

  const closeSources = () => {
    setSourcesMessageId(null)
    dispatch(chatActions.clearCurrentMessageMetadata(chatKey))
  }

  // one sheet at a time: an artifact replaces the sources
  const showArtifact = ref => {
    if (onOpenArtifact) return onOpenArtifact(threadId, ref)
    closeSources()
    setArtifactTitle('')
    setOpenArtifact(ref)
  }

  // An artifact the agent makes in this page's own turn opens beside the chat by itself (gendox-core#570); one
  // already in the conversation when it was opened never does.
  // A narrow chat has no room beside it: there the sheet would cover the answer, so it waits for Open.
  const knownArtifacts = useRef(null) // the artifacts this chat has seen, by id
  const showArtifactRef = useRef(showArtifact)
  showArtifactRef.current = showArtifact
  useEffect(() => {
    knownArtifacts.current = null
  }, [threadId])
  useEffect(() => {
    const ids = Object.keys(artifactVersions)
    if (knownArtifacts.current === null || !isSendingMessage) {
      knownArtifacts.current = new Set(ids)

      return
    }
    const made = ids.filter(id => !knownArtifacts.current.has(id))
    made.forEach(id => knownArtifacts.current.add(id))
    const toOpen = made.pop()
    const narrow = !onOpenArtifact && (scrollRef.current?.closest('.gc')?.clientWidth ?? 0) < 600
    if (toOpen && !narrow) showArtifactRef.current({ artifactId: toOpen, version: artifactVersions[toOpen] })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [artifactVersions, isSendingMessage])

  // the request goes to the composer; a narrow chat closes the sheet that covers it
  const askForChange = text => {
    if ((scrollRef.current?.closest('.gc')?.clientWidth ?? 0) < 600) setOpenArtifact(null)
    setMessage(text)
    const input = inputRef.current
    if (!input) return
    input.focus()
    setTimeout(() => input.setSelectionRange(text.length, text.length), 0)
  }

  const startNewThread = () => {
    setDrawerOpen(false)
    setOpenArtifact(null)
    closeSources()
    onNewThread?.()
    inputRef.current?.focus()
  }

  // the drawer belongs to one agent's widget: the organization's other agents keep their conversations to themselves
  const drawerProjectId = currentThread?.projectId || projectId
  const groupedThreads = useMemo(
    () => {
      const query = drawerSearch.trim().toLowerCase()
      return groupThreadsByDate((threads || []).filter(thread =>
        (!drawerProjectId || thread.agent?.projectId === drawerProjectId) &&
        (!query || [thread.threadName, thread.latestMessageValue].some(text => text?.toLowerCase().includes(query)))
      ))
    },
    [threads, drawerProjectId, drawerSearch]
  )
  const lastTurnIndex = turns.length - 1
  const turnActive = isBusy || ACTIVE_COMPLETION_STATUSES.includes(completionStatus)

  // the agent's chat settings (#527): welcome message, suggested questions and disclaimer everywhere,
  // the theme and colours in the widget, and the "Powered by" line where the chat shows one
  const look = chatSettings !== undefined ? chatSettings : agent?.chatSettings
  const agentBranding = look?.branding
  const suggestions = (look?.suggestedQuestions || []).filter(Boolean)
  const firstName = auth.user?.firstName || auth.user?.name?.trim().split(/\s+/)[0]
  const note = look?.disclaimer || footnote
  const powered = poweredBy && agentBranding !== 'NONE' ? (agentBranding === 'SMALL' ? 'small' : poweredBy) : false
  const { theme, style } = variant === 'widget' ? widgetLook(look) : {}

  const handleFeedback = (answer, feedback, feedbackComment) =>
    dispatch(
      setMessageFeedback({
        messageId: answer.messageId,
        feedback,
        feedbackComment,
        previous: { feedback: answer.feedback ?? null, feedbackComment: answer.feedbackComment ?? null },
        token,
        chatKey
      })
    )

  // the answer being written: it shows itself, so no "Searching" under it
  const streamingAnswer = isStreaming && messages?.some(m => m.isStreaming && m.message?.trim())

  // what is still happening, shown at the end of the last turn
  const progress = isDeepThinking ? (
    <ChatDeepThinking />
  ) : isSendingMessage && !streamingAnswer ? (
    <div className='row faint sm'>
      {completionStatus === 'WAITING_FOR_TOOLS'
        ? approvalsWaiting ? 'Needs your approval' : 'Waiting for tool results'
        : isStreaming || followsTurnByPolling ? 'Working…' : 'Connecting…'}
      <span className='typing'>
        <i />
        <i />
        <i />
      </span>
    </div>
  ) : null

  return (
    <ChatKeyContext.Provider value={chatKey}>
    <div
      ref={visibilityRef}
      className={`gc gc-${variant} ${isChatting ? 'chatting' : ''} ${isDragging ? 'dragover' : ''}`}
      data-theme={theme}
      style={style}
      {...dragHandlers}
    >
      {header && (
        <div className='gc-head'>
          <Avatar name={agentName} seed={agent?.projectId} size='s' />
          <div style={{ flex: 1, minWidth: 0 }}>
            <b className='trunc' style={{ display: 'block' }}>
              {agentName}
            </b>
            {variant !== 'widget' && agent?.description && (
              <span className='faint sm trunc' style={{ display: 'block' }}>
                {agent.description}
              </span>
            )}
          </div>
          <ChatArtifacts artifacts={threadArtifacts} onOpen={threadId ? showArtifact : null} />
          {threadsDrawer && (
            <button
              className='btn ghost s icon'
              title='Your conversations'
              onClick={() => {
                setDrawerSearch('')
                setDrawerOpen(open => !open)
              }}
            >
              <History className='lucide' />
            </button>
          )}
          {onNewThread && (
            <button className='btn ghost s icon' title='New conversation' onClick={startNewThread}>
              <SquarePen className='lucide' />
            </button>
          )}
          {onClose && (
            <button className='btn ghost s icon' title='Close' onClick={onClose}>
              {variant === 'widget' ? <ChevronDown className='lucide' /> : <X className='lucide' />}
            </button>
          )}
        </div>
      )}

      {!header && threadId && threadArtifacts.length > 1 && (
        <div className='gc-arts-bar'>
          <ChatArtifacts artifacts={threadArtifacts} onOpen={threadId ? showArtifact : null} />
        </div>
      )}

      <ChatFindBar ref={findRef} containerRef={threadContentRef} scrollRef={scrollRef} rootRef={visibilityRef} />

      {isLoadingMessages ? (
        <div className='gc-loading'>
          <Spinner />
        </div>
      ) : (
        <div className='gc-scroll' ref={scrollRef} onScroll={onScroll}>
          {greeting && (
            <div className='gc-greet'>
              {workspace && agentPicker ? agentPicker : <Avatar name={agentName} seed={agent?.projectId} size='l' />}
              <h1>
                {look?.welcomeMessage
                  ? look.welcomeMessage
                  : variant === 'widget'
                  ? agentName
                    ? `Hi, I’m ${agentName}`
                    : 'Hi'
                  : `Good ${greetingTime()}${firstName ? `, ${firstName}` : ''}`}
              </h1>
              {!agentPicker && <p className='muted'>
                {variant === 'widget'
                  ? `${agent?.description ? `${agent.description} ` : ''}Ask me anything. I’ll show you where each answer comes from.`
                  : `Ask ${agentName || 'the agent'} anything. It answers from its documents and shows where each answer comes from.`}
              </p>}
            </div>
          )}
          {workspace && (
            <QuoteActions
              scroll={scrollRef}
              content={threadContentRef}
              ask={onAskSeparately}
              quote={text => insertInline(inlineQuote(text))}
            />
          )}
          {workspace && turns.length > 1 && (
            <MessagePicker key={threadId} turns={turns} scroll={scrollRef} content={threadContentRef} onJump={jumpToTurn} />
          )}
          <div className='gc-thread' ref={threadContentRef}>
            {turns.map((turn, index) => (
              <ChatTurn
                key={turn.key}
                turn={turn}
                agentName={agentName}
                agentSeed={agent?.projectId}
                threadId={threadId}
                token={token}
                activeSourcesMessageId={sourcesMessageId}
                onSources={sources ? openSources : null}
                onOpenArtifact={threadId ? showArtifact : null}
                latestWidget={latestWidget}
                onAskArtifactFix={askForChange}
                onAskAgain={working ? null : text => send(text, [])}
                onFeedback={handleFeedback}
                active={index === lastTurnIndex && turnActive}
                unfinished={index === lastTurnIndex && Boolean(completionStatus) && !turnActive}
              >
                {index === lastTurnIndex ? progress : null}
              </ChatTurn>
            ))}
            <ClientToolApprovals threadId={threadId} />
            <RunningCommands threadId={threadId} />
            {turns.length === 0 && progress && <div className='gc-ai'>{progress}</div>}
          </div>
        </div>
      )}

      <div className='gc-foot'>
        {greeting && suggestions.length > 0 && (
          <div className='gc-suggest'>
            {suggestions.map(question => (
              <button key={question} type='button' disabled={!agent || isBusy} onClick={() => send(question, [])}>
                {question}
              </button>
            ))}
          </div>
        )}
        {workspace && (
          <ReplyShortcuts
            answer={lastReply}
            ready={!working && turns.at(-1)?.items.at(-1)?.message === lastReply}
            draft={message}
            change={setMessage}
          />
        )}
        {workspace && approvalsWaiting > 0 && <button className='btn s' onClick={scrollToEnd}>Review pending approval</button>}
        <ChatComposer
          onRetry={upload}
          inputRef={inputRef}
          value={message}
          onChange={setMessage}
          onSend={handleSend}
          mentions={mentions}
          onPaste={handlePaste}
          disabled={!canSend}
          placeholder={placeholder || (variant === 'widget' || !agentName ? 'Ask a question…' : `Ask ${agentName}…`)}
          attachments={attachments}
          onPickFiles={attach ? addFiles : null}
          onRemoveAttachment={removeAttachment}
          onFind={isChatting ? () => findRef.current?.open() : null}
          replacesWaitingTurn={completionStatus === 'WAITING_FOR_TOOLS' && canSend}
          replacesRunningTurn={working && completionStatus !== 'WAITING_FOR_TOOLS' && canSend}
          inlineQuotes={workspace}
          lastCaret={lastCaret}
          tools={workspace && (
            <WorkspaceTools scope={scope} turns={turns} onJump={jumpToTurn} draft={message} change={setMessage} />
          )}
          options={agentOptions && agent && <AgentOptions agent={agent} organizationId={organizationId} />}
          lastReply={agentOptions && lastReply}
          canCompact={canCompact}
        />
        {note && <p className='gc-note'>{note}</p>}
        {powered && (
          <a
            className={`gc-powered ${powered === 'small' ? 'small' : ''}`}
            href='https://gendox.dev'
            target='_blank'
            rel='noreferrer'
          >
            Powered by <span className='mark'>G</span>Gendox
          </a>
        )}
      </div>

      {sourcesMessageId && (
        <aside className='gc-sheet'>
          <div className='gc-sheet-h'>
            <button className='btn ghost s icon' data-act='unsheet' title='Back' onClick={closeSources}>
              <ArrowLeft className='lucide' />
            </button>
            <b style={{ flex: 1 }}>Sources</b>
            <button className='btn ghost s icon' data-act='unsheet' title='Close' onClick={closeSources}>
              <X className='lucide' />
            </button>
          </div>
          <div className='gc-sheet-b'>
            <ChatSources
              isLoading={isLoadingMetadata}
              metadata={currentMessageMetadata?.metadata}
              documentHref={documentHref}
            />
          </div>
        </aside>
      )}

      {openArtifact && threadId && (
        <aside className='gc-sheet wide'>
          <div className='gc-sheet-h'>
            <button className='btn ghost s icon' data-act='unsheet' title='Back' onClick={() => setOpenArtifact(null)}>
              <ArrowLeft className='lucide' />
            </button>
            <b className='trunc' style={{ flex: 1, paddingLeft: 6 }}>
              {artifactTitle || 'Artifact'}
            </b>
            <button className='btn ghost s icon' data-act='unsheet' title='Close' onClick={() => setOpenArtifact(null)}>
              <X className='lucide' />
            </button>
          </div>
          <div className='gc-sheet-b'>
            <ArtifactView
              threadId={threadId}
              artifactId={openArtifact.artifactId}
              version={openArtifact.version}
              knownVersion={artifactVersions[openArtifact.artifactId]}
              token={token}
              agentName={agentName}
              onAsk={askForChange}
              onTitle={setArtifactTitle}
            />
          </div>
        </aside>
      )}

      {threadsDrawer && drawerOpen && (
        <aside className='gc-drawer'>
          <div className='gc-sheet-h'>
            <b style={{ flex: 1, paddingLeft: 6 }}>Your conversations</b>
            <button className='btn ghost s icon' title='Close' onClick={() => setDrawerOpen(false)}>
              <X className='lucide' />
            </button>
          </div>
          <div className='gc-sheet-b'>
            <button className='btn s' style={{ width: '100%', marginBottom: 10 }} onClick={startNewThread}>
              <Plus className='lucide' />
              New conversation
            </button>
            <input
              type='search'
              className='input'
              placeholder='Search chats'
              aria-label='Search chats'
              value={drawerSearch}
              onChange={event => setDrawerSearch(event.target.value)}
            />
            {drawerSearch && !Object.values(groupedThreads).some(group => group.length) && (
              <p className='faint sm'>No matching chats</p>
            )}
            {Object.entries(groupedThreads).map(([label, items]) =>
              items.length === 0 ? null : (
                <div key={label}>
                  <div className='label' style={{ marginTop: 8 }}>
                    {label}
                  </div>
                  {items.map(thread => (
                    <button
                      key={thread.threadId}
                      className='gc-th'
                      onClick={() => {
                        setDrawerOpen(false)
                        onOpenThread?.(thread)
                      }}
                    >
                      <b className='trunc'>{thread.threadName}</b>
                      {thread.latestMessageValue && (
                        <span className='faint sm trunc'>{toPlainPreview(thread.latestMessageValue)}</span>
                      )}
                    </button>
                  ))}
                </div>
              )
            )}
          </div>
        </aside>
      )}

      <div className='gc-drop'>
        <FileUp className='lucide' />
        Drop files to attach
      </div>
    </div>
    </ChatKeyContext.Provider>
  )
}

export default Chat
