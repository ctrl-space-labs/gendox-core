import { useMemo } from 'react'
import Link from 'next/link'
import {
  Bot,
  Check,
  ChevronsUpDown,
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
import { groupThreadsByDate } from 'src/components/chat/chatUtils'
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
const AgentSwitcher = () => {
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
            <ChevronsUpDown className='lucide' />
          </button>
        )}
      >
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
      <Link className='newchat' href={`${href('/gendox/agent-home')}#/chat/new`}>
        <SquarePen className='lucide' />
        New chat
      </Link>
    </>
  )
}

/** Recent chats with the current agent; each opens as a tab in the workspace */
const RecentChats = ({ focusedTab }) => {
  const { organizationId, projectId, href } = useActiveScope()
  const threads = useChatThreads(organizationId)
  const groups = useMemo(
    () => groupThreadsByDate((threads ?? []).filter(t => t.agent?.projectId === projectId).slice(0, 40)),
    [threads, projectId]
  )

  return (
    <div className='recents'>
      {Object.entries(groups).map(([label, list]) =>
        list.length ? (
          <div key={label}>
            <div className='nav-label'>{label}</div>
            {list.map(thread => (
              <Link
                key={thread.threadId}
                className={`trunc ${focusedTab === `/chat/${thread.threadId}` ? 'active' : ''}`}
                aria-current={focusedTab === `/chat/${thread.threadId}` ? 'page' : undefined}
                href={`${href('/gendox/agent-home')}#/chat/${thread.threadId}`}
                title={thread.threadName}
              >
                {thread.threadName || 'Untitled chat'}
              </Link>
            ))}
          </div>
        ) : null
      )}
      <Link href={href('/gendox/conversations')} className='more'>
        <MessagesSquare className='lucide' />
        All conversations
      </Link>
    </div>
  )
}

const Sidebar = ({ page, focusedTab, onToggle }) => {
  const { href } = useActiveScope()

  return (
    <aside className='sidebar'>
      <div className='side-head'>
        {/* in the desktop app, this row is the title bar: it moves the window */}
        <div className='side-titlebar' data-tauri-drag-region='deep'>
          {/* the same spot as the top bar's button when the sidebar is hidden, so it does not move */}
          <button className='btn ghost icon side-toggle' aria-label='Hide sidebar' title='Hide sidebar (⌘B)' onClick={onToggle}>
            <PanelLeft className='lucide' />
          </button>
          <Link className='brand' href={href('/gendox/agent-home')}>
            <span className='mark'>G</span>
            Gendox
          </Link>
        </div>
        <AgentSwitcher />
      </div>
      <div className='side-nav'>
        <div>
          <div className='nav-label'>Agent</div>
          <nav className='nav'>
            {agentNavigation.map(({ id, title, icon: Icon, path }) => (
              <Link key={id} href={href(path)} className={id === page ? 'active' : ''}>
                <Icon className='lucide' />
                {title}
              </Link>
            ))}
          </nav>
        </div>
      </div>
      <RecentChats focusedTab={focusedTab} />
      <div className='side-foot'>
        <AccountMenu />
      </div>
    </aside>
  )
}

export default Sidebar
