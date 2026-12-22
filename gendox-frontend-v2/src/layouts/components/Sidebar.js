import useConversationList from 'src/components/chat/useConversationList'
import { useMemo, useState } from 'react'
import Link from 'next/link'
import {
  Bot,
  Check,
  ChevronDown,
  ChevronsUpDown,
  ListFilter,
  Search,
  Layers,
  LayoutGrid,
  Library,
  ListChecks,
  MessagesSquare,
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
  { id: 'agents', title: 'Settings', icon: Settings, path: '/gendox/agent-behavior' }
]

/** The sidebar's top: which agent, and a new chat in its workspace */
export const AgentSwitcher = ({ compact = false }) => {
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
            {compact ? <ChevronDown className='lucide' /> : <ChevronsUpDown className='lucide' />}
          </button>
        )}
      >
        {compact && project && (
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
      {!compact && (
        <Link className='newchat' href={`${href('/gendox/agent-home')}#/chat/new`}>
          <SquarePen className='lucide' />
          New chat
        </Link>
      )}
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
  const { rows, prefs, pending, menu, drag } = useConversationList(threads)
  const groups = useMemo(() => {
    const search = query.trim().toLowerCase()
    const matches = rows.filter(
      t =>
        (!currentOnly || t.agent?.projectId === projectId) &&
        [t.threadName, t.agent?.fullName, t.latestMessageValue].some(
          value => !search || value?.toLowerCase().includes(search)
        )
    )
    const recent = matches.filter(t => !pending.has(t.threadId))
    return {
      'Needs you': matches.filter(t => pending.has(t.threadId)),
      Pinned: recent.filter(t => prefs[t.threadId] === 'pinned'),
      Chats: recent.filter(t => prefs[t.threadId] !== 'pinned').slice(0, 40)
    }
  }, [rows, prefs, pending, query, currentOnly, projectId])

  const hasSections = groups.Pinned.length > 0 || groups['Needs you'].length > 0

  return (
    <>
      {workspace && (
        <div className='chat-search'>
          <label>
            <Search className='lucide' />
            <input
              type='search'
              aria-label='Search chats'
              placeholder='Search chats'
              value={query}
              onChange={e => setQuery(e.target.value)}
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
          <a className='btn ghost icon s' href='#/chat/new' onClick={onNewChat} aria-label='New chat' title='New chat'>
            <SquarePen className='lucide' />
          </a>
        </div>
      )}
      <div className='recents'>
        {workspace && !Object.values(groups).some(list => list.length) && (query || currentOnly) && (
          <p className='faint sm'>No matching chats</p>
        )}
        {Object.entries(groups).map(([label, list]) =>
          list.length ? (
            <div key={label}>
              {(!workspace || hasSections) && <div className='nav-label'>{label}</div>}
              {list.map(thread => (
                <div className='recent-chat' key={thread.threadId} {...drag(thread)}>
                  <Link
                    draggable={false}
                    className={`trunc ${focusedTab === `/chat/${thread.threadId}` ? 'active' : ''}`}
                    aria-current={focusedTab === `/chat/${thread.threadId}` ? 'page' : undefined}
                    href={`${href('/gendox/agent-home', { projectId: thread.agent?.projectId })}#/chat/${
                      thread.threadId
                    }`}
                    title={thread.threadName}
                  >
                    {workspace ? (
                      <span className='recent-meta'>
                        <Avatar name={thread.agent?.fullName || 'Agent'} seed={thread.agent?.projectId} />
                        <span className='trunc'>{thread.agent?.fullName || 'Agent'}</span>
                        <time>{chatTime(thread.latestMessageCreatedAt || thread.threadCreatedAt)}</time>
                      </span>
                    ) : thread.agent?.projectId !== projectId ? (
                      (thread.agent?.fullName || 'Agent') + ' · '
                    ) : (
                      ''
                    )}
                    {thread.threadName || 'Untitled chat'}
                  </Link>
                  <ThreadMenu
                    thread={thread}
                    {...menu(thread)}
                    className='recent-menu'
                    onOpenBeside={
                      workspace && thread.agent?.projectId === projectId ? () => onOpenBeside(thread.threadId) : null
                    }
                  />
                </div>
              ))}
            </div>
          ) : null
        )}
        <Link href={href('/gendox/conversations')} className='more'>
          <MessagesSquare className='lucide' />
          All conversations
        </Link>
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
        {!workspace && <AgentSwitcher />}
      </div>
      <div className='side-nav'>
        {!workspace && <div className='nav-label'>Agent</div>}
        <nav className='nav' aria-label='Agent'>
          {agentNavigation.map(({ id, title, icon: Icon, path }) => (
            <Link key={id} href={href(path)} className={id === page ? 'active' : ''}>
              <Icon className='lucide' />
              {workspace && id === 'agents' ? 'Agent settings' : title}
            </Link>
          ))}
        </nav>
      </div>
      <RecentChats focusedTab={focusedTab} workspace={workspace} onNewChat={onNewChat} onOpenBeside={onOpenBeside} />
      <div className='side-foot'>
        <AccountMenu />
      </div>
    </aside>
  )
}

export default Sidebar
