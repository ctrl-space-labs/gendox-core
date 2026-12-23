import { UpdateButton } from 'src/components/client-tools/DesktopUpdates'
import useConversationList from 'src/components/chat/useConversationList'
import { useMemo, useState } from 'react'
import Link from 'next/link'
import { useDispatch, useSelector } from 'react-redux'
import { fetchThreads } from 'src/store/chat/gendoxChat'
import { localStorageConstants } from 'src/utils/generalConstants'
import {
  Bot,
  Check,
  ChevronDown,
  ListFilter,
  Search,
  Layers,
  LayoutGrid,
  Library,
  ListChecks,
  ChevronRight,
  PanelLeft,
  Plus,
  Settings,
  SquarePen
} from 'lucide-react'
import useActiveScope from 'src/hooks/useActiveScope'
import { useChatThreads } from 'src/components/chat/useChat'
import ThreadMenu from 'src/components/chat/ThreadMenu'
import AccountMenu from 'src/layouts/components/AccountMenu'
import Avatar from 'src/components/ui/Avatar'
import Menu from 'src/components/ui/Menu'
import MenuList from 'src/components/ui/MenuList'

// the agent's pages; Settings stays lit on every agent settings page
const agentNavigation = [
  { id: 'tasks', title: 'Tasks', icon: ListChecks, path: '/gendox/tasks' },
  { id: 'knowledge', title: 'Knowledge', icon: Library, path: '/gendox/knowledge' },
  { id: 'artifacts', title: 'Artifacts', icon: Layers, path: '/gendox/artifacts' },
  { id: 'agents', title: 'Agent settings', icon: Settings, path: '/gendox/agent-behavior' }
]

/** Shared agent picker for the dock and page header. */
export const AgentSwitcher = () => {
  const { projects, project, href } = useActiveScope()

  return (
    <>
      <Menu
        width={260}
        trigger={({ onClick }) => (
          <button className='org' onClick={onClick}>
            {project ? (
              <>
                <Avatar name={project.name} seed={project.id} size='s' />
                <span className='trunc'>
                  {project.name}
                  <small>Agent · {project.projectAgent?.privateAgent === false ? 'Public' : 'Private'}</small>
                </span>
              </>
            ) : (
              // a new organization, or one whose agents were all deleted
              <>
                <Avatar size='s'>
                  <Bot className='lucide' />
                </Avatar>
                <span className='trunc'>
                  No agent yet
                  <small>Create one to start</small>
                </span>
              </>
            )}
            <ChevronDown className='lucide' />
          </button>
        )}
      >
        {project && (
          <Link className='mi' href={href('/gendox/agent-behavior')}>
            <Settings className='lucide' /> Agent settings
          </Link>
        )}
        <div className='h'>Agents</div>
        <MenuList items={projects} currentId={project?.id} noun='agents'>
          {p => (
            <Link key={p.id} className='mi' href={href('/gendox/agent-home', { projectId: p.id })}>
              <Avatar name={p.name} seed={p.id} size='s' />
              <span className='trunc' style={{ flex: 1 }}>
                {p.name}
              </span>
              {p.id === project?.id && <Check className='lucide' />}
            </Link>
          )}
        </MenuList>
        <hr />
        <Link className='mi' href={href('/gendox/agents')}>
          <LayoutGrid className='lucide' />
          All agents
        </Link>
        <Link className='mi' href={href('/gendox/create-project')}>
          <Plus className='lucide' />
          New agent
        </Link>
      </Menu>
    </>
  )
}

const chatTime = value => {
  if (!value) return ''
  const date = new Date(value)
  return date.toDateString() === new Date().toDateString()
    ? date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
    : date.toLocaleDateString([], { month: 'short', day: 'numeric' })
}

/** Recent chats across agents; each opens as a tab in the workspace */
const RecentChats = ({ focusedTab, workspace, onNewChat, onOpenBeside }) => {
  const { organizationId, projectId, href } = useActiveScope()
  const threads = useChatThreads(organizationId)
  const [query, setQuery] = useState('')
  const [currentOnly, setCurrentOnly] = useState(false)
  const dispatch = useDispatch()
  const nextPage = useSelector(state => state.gendoxChat.nextThreadPage)
  const loading = useSelector(state => state.gendoxChat.loadingThreadsFor === organizationId)
  const failedPage = useSelector(state => state.gendoxChat.failedThreadPage)
  const [collapsed, setCollapsed] = useState({ Settled: true })
  const [searchCollapsed, setSearchCollapsed] = useState({})
  const searching = Boolean(query.trim())
  const folded = searching ? searchCollapsed : collapsed
  const setFolded = searching ? setSearchCollapsed : setCollapsed
  const { groups: all, menu, drag, dropZone } = useConversationList(threads)
  const groups = useMemo(() => {
    const search = query.trim().toLowerCase()
    const matches = rows => rows.filter(
      t =>
        (!currentOnly || t.agent?.projectId === projectId) &&
        [t.threadName, t.agent?.fullName, t.latestMessageValue].some(
          value => !search || value?.toLowerCase().includes(search)
        )
    )
    return {
      'Needs you': matches(all.pending),
      Pinned: matches(all.PINNED),
      Unsettled: matches(all.ACTIVE),
      Settled: matches(all.SETTLED)
    }
  }, [all, query, currentOnly, projectId])

  const load = page => {
    const token = window.localStorage.getItem(localStorageConstants.accessTokenKey)
    dispatch(fetchThreads({ organizationId, token, page }))
  }
  const loadMore = nextPage != null && failedPage == null && (
    <button className='btn ghost s' disabled={loading} onClick={() => load(nextPage)}>
      {loading ? 'Loading…' : 'Load more conversations'}
    </button>
  )

  function section(label) {
    const list = groups[label]
    if ((searching || label === 'Needs you') && !list.length) return null
    const open = !folded[label]
    const Chevron = open ? ChevronDown : ChevronRight
    return (
      <section
        className={label === 'Settled' ? 'settled-chats' : undefined}
        {...(open && dropZone(list))}
      >
        <button
          className='chat-section'
          aria-expanded={open}
          onClick={() => setFolded(previous => ({ ...previous, [label]: open }))}
        >
          <Chevron className='lucide' />
          {label}
          {list.length > 0 && <span aria-hidden='true'>{list.length}</span>}
        </button>
        {open &&
          list.map(thread => (
            <div className='recent-chat' key={thread.threadId} {...drag(thread)}>
              <Link
                draggable={false}
                className={`trunc ${focusedTab === `/chat/${thread.threadId}` ? 'active' : ''}`}
                aria-current={focusedTab === `/chat/${thread.threadId}` ? 'page' : undefined}
                href={`${href('/gendox/agent-home', { projectId: thread.agent?.projectId })}#/chat/${thread.threadId}`}
                title={thread.threadName}
              >
                <span className='recent-meta'>
                  <Avatar name={thread.agent?.fullName || 'Agent'} seed={thread.agent?.projectId} />
                  <span className='trunc'>{thread.agent?.fullName || 'Agent'}</span>
                  <time>{chatTime(thread.latestMessageCreatedAt || thread.threadCreatedAt)}</time>
                </span>
                {thread.threadName || 'Untitled chat'}
              </Link>
              <div className='recent-menu'>
                {(label === 'Pinned' || label === 'Unsettled') && (
                  <button
                    type='button'
                    className='btn ghost s icon settle-chat'
                    title='Settle'
                    aria-label='Settle conversation'
                    onClick={() => menu(thread).onMark('SETTLED')}
                  >
                    <Check className='lucide' />
                  </button>
                )}
                <ThreadMenu
                  thread={thread}
                  {...menu(thread)}
                  onOpenBeside={
                    workspace && thread.agent?.projectId === projectId ? () => onOpenBeside(thread.threadId) : null
                  }
                />
              </div>
            </div>
          ))}
        {open && label === 'Settled' && !list.length && nextPage == null && (
          <p className='faint sm'>No settled chats</p>
        )}
        {open && label === 'Settled' && loadMore}
      </section>
    )
  }

  return (
    <>
      <div className='chat-search'>
        <label>
          <Search className='lucide' />
          <input
            type='search'
            aria-label='Search chats'
            placeholder='Search chats'
            value={query}
            onChange={e => {
              setQuery(e.target.value)
              setSearchCollapsed({})
            }}
          />
        </label>
        <button
          className='btn ghost icon s'
          title='Only this agent'
          aria-pressed={currentOnly}
          onClick={() => setCurrentOnly(!currentOnly)}
        >
          <ListFilter className='lucide' />
        </button>
        <a
          className='btn ghost icon s'
          href={workspace ? '#/chat/new' : href('/gendox/agent-home') + '#/chat/new'}
          onClick={onNewChat}
          aria-label='New chat'
          title='New chat'
        >
          <SquarePen className='lucide' />
        </a>
      </div>
      <div className='recents'>
        <div className='open-chats'>
          {failedPage != null && (
            <p className='muted sm' role='alert'>
              Your chats could not be loaded.{' '}
              <button className='linkbtn' onClick={() => load(failedPage)}>
                Try again
              </button>
            </p>
          )}
          {section('Needs you')}
          {section('Pinned')}
          {section('Unsettled')}
          {failedPage == null && (searching || currentOnly) && !Object.values(groups).some(list => list.length) && (
            <p className='faint sm'>No matching chats</p>
          )}
          {(folded.Settled || (searching && !groups.Settled.length)) && loadMore}
        </div>
        {section('Settled')}
      </div>
    </>
  )
}

const Sidebar = ({ page, focusedTab, onToggle, onNavigate, onNewChat, onOpenBeside }) => {
  const { href } = useActiveScope()
  const workspace = page === 'chat'
  return (
    <aside
      className='sidebar'
      onClick={event => {
        if (event.target.closest('a')) onNavigate()
      }}
    >
      <div className='side-head'>
        {/* in the desktop app, this row is the title bar: it moves the window */}
        <div className='side-titlebar' data-tauri-drag-region='deep'>
          {/* the same spot as the top bar's button when the sidebar is hidden, so it does not move */}
          <button
            className='btn ghost icon side-toggle'
            aria-label='Hide sidebar'
            title='Hide sidebar (⌘B)'
            onClick={onToggle}
          >
            <PanelLeft className='lucide' />
          </button>
          <Link className='brand' href={href('/gendox/agent-home')}>
            <span className='mark'>G</span>
            Gendox
          </Link>
        </div>
      </div>
      <div className='side-nav'>
        <nav className='nav' aria-label='Agent'>
          {agentNavigation.map(({ id, title, icon: Icon, path }) => (
            <Link key={id} href={href(path)} className={id === page ? 'active' : ''}>
              <Icon className='lucide' />
              {title}
            </Link>
          ))}
        </nav>
      </div>
      <RecentChats focusedTab={focusedTab} workspace={workspace} onNewChat={onNewChat} onOpenBeside={onOpenBeside} />
      <div className='side-foot'>
        <AccountMenu />
        <UpdateButton />
      </div>
    </aside>
  )
}

export default Sidebar
