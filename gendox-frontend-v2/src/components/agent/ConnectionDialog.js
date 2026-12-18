import { useEffect, useRef, useState } from 'react'
import { HardDrive, Mail, Plug } from 'lucide-react'
import Dialog from 'src/components/ui/Dialog'
import { getErrorMessage } from 'src/utils/errorHandler'
import { googleConsent } from './googleConsent'

export const providers = {
  GMAIL: { title: 'Gmail', icon: Mail, name: 'gmail', help: 'Search and read messages and threads.' },
  DRIVE: {
    title: 'Google Drive',
    icon: HardDrive,
    name: 'drive',
    help: 'Find recent changes and read supported files.'
  },
  MCP: {
    title: 'MCP server',
    icon: Plug,
    name: '',
    help: 'Choose tools from a registered server. Each call needs approval.'
  }
}

const toggle = (list, value) => (list.includes(value) ? list.filter(v => v !== value) : [...list, value])

function ProjectAccess({ projects, selected, onChange }) {
  const options = [...projects]
  for (const id of selected) {
    if (!projects.some(project => project.id === id)) options.push({ id, name: 'Other agent · ' + id })
  }
  return (
    <div className='field'>
      <span className='lab'>Agents with access · {selected.length} selected</span>
      <p className='help'>Only selected agents can use this account. Leave all unchecked to keep it unshared.</p>
      {options.map(project => (
        <label className='check' key={project.id}>
          <input
            type='checkbox'
            checked={selected.includes(project.id)}
            onChange={() => onChange(toggle(selected, project.id))}
          />
          {project.name}
        </label>
      ))}
    </div>
  )
}

export default function ConnectionDialog({ request, editing, items, projects, projectId, onClose, onSaved }) {
  const sharing = editing.share
  const existing = editing.item
  const [provider, setProvider] = useState(existing?.provider || 'GMAIL')
  const [name, setName] = useState(existing?.name || 'gmail')
  const [projectIds, setProjectIds] = useState(existing?.projectIds || [])
  const [endpoint, setEndpoint] = useState('')
  const [bearer, setBearer] = useState('')
  const [catalog, setCatalog] = useState([])
  const [tools, setTools] = useState([])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const authorization = useRef(null)
  useEffect(() => () => authorization.current?.abort(), [])

  const google = provider !== 'MCP'
  const setup = { endpoint: endpoint.trim(), bearer: bearer.trim() || null }
  const valid = /^[a-z][a-z0-9_-]{0,47}$/.test(name)
  const duplicate = !existing && items.some(item => item.name === name)
  const resetCatalog = () => {
    setCatalog([])
    setTools([])
    setError('')
  }

  const submit = async discover => {
    setBusy(true)
    setError('')
    try {
      if (sharing) {
        await request(api => api.share(name, { projectIds, revision: existing.revision }))
      } else if (discover) {
        resetCatalog()
        const tools = await request(api => api.discover(setup))
        if (!tools.length) throw new Error('This server returned no tools.')
        setCatalog(tools)
        return
      } else if (google) {
        authorization.current = new AbortController()
        const consent = await googleConsent(
          () => request(api => api.authorize(name, provider)),
          authorization.current.signal
        )
        await request(api => api.complete(name, { ...consent, projectIds }))
      } else {
        await request(api => api.save(name, { ...setup, enabled: true, tools, projectIds }))
      }
      onSaved()
    } catch (e) {
      setError(getErrorMessage(e))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog
      open
      busy={busy}
      onClose={onClose}
      title={sharing ? 'Share ' + name : existing ? 'Replace ' + name : 'Connect an account'}
      subtitle={projectId ? 'For this agent only' : 'Organization account'}
      footer={
        <>
          <button className='btn' onClick={onClose}>
            Cancel
          </button>
          <button
            className='btn primary'
            aria-busy={busy}
            disabled={busy || !valid || duplicate || (!sharing && !google && !tools.length)}
            onClick={() => submit(false)}
          >
            {busy ? 'Working…' : sharing ? 'Save access' : google ? 'Continue with Google' : 'Save connection'}
          </button>
        </>
      }
    >
      <div className='form'>
        {!sharing && (
          <>
            <div className='choice' style={{ gridTemplateColumns: 'repeat(auto-fit, minmax(110px, 1fr))' }}>
              {Object.entries(providers).map(([id, { title, icon: Icon }]) => (
                <label key={id}>
                  <input
                    type='radio'
                    name='provider'
                    checked={provider === id}
                    onChange={() => {
                      setProvider(id)
                      if (!existing) setName(providers[id].name)
                      resetCatalog()
                      setBearer('')
                    }}
                  />
                  <Icon className='lucide' />
                  <b>{title}</b>
                </label>
              ))}
            </div>
            <p className='muted sm'>
              {providers[provider].help}{' '}
              {google && 'Read-only access. Scheduled runs can read without further approval.'}
            </p>
            <label className='field'>
              <span className='lab'>Connection name</span>
              <input
                className='input mono'
                placeholder='work'
                maxLength={48}
                disabled={Boolean(existing)}
                value={name}
                onChange={event => setName(event.target.value)}
              />
              {duplicate ? (
                <span className='err'>Name already in use. Choose another or replace the existing account.</span>
              ) : (
                <span className='help'>
                  Start with a lowercase letter. Use lowercase letters, digits, hyphens or underscores.
                </span>
              )}
            </label>
            {!google && (
              <>
                <label className='field'>
                  <span className='lab'>Registered HTTPS endpoint</span>
                  <input
                    className='input mono'
                    type='url'
                    placeholder='https://example.com/mcp'
                    value={endpoint}
                    onChange={event => {
                      setEndpoint(event.target.value)
                      resetCatalog()
                    }}
                  />
                </label>
                <label className='field'>
                  <span className='lab'>Bearer token (optional)</span>
                  <input
                    className='input'
                    type='password'
                    autoComplete='new-password'
                    value={bearer}
                    onChange={event => {
                      setBearer(event.target.value)
                      resetCatalog()
                    }}
                  />
                </label>
                <button className='btn' disabled={!setup.endpoint} onClick={() => submit(true)}>
                  Discover tools
                </button>
                {catalog.length > 0 && (
                  <div className='field'>
                    <span className='lab'>Select up to 32 tools</span>
                    {catalog.map(tool => (
                      <label key={tool.name} className='check'>
                        <input
                          type='checkbox'
                          checked={tools.includes(tool.name)}
                          disabled={tools.length >= 32 && !tools.includes(tool.name)}
                          onChange={() => setTools(toggle(tools, tool.name))}
                        />
                        <span>
                          <b>{tool.name}</b> <span className='muted sm'>{tool.description}</span>
                        </span>
                      </label>
                    ))}
                  </div>
                )}
              </>
            )}
          </>
        )}
        {!projectId && <ProjectAccess projects={projects} selected={projectIds} onChange={setProjectIds} />}
        {(projectId || projectIds.length > 0) && (
          <div className='alert' style={{ '--c': 'var(--warn)' }}>
            <b>Shared account access</b>
            <p>
              Everyone who can chat with {projectId ? 'this agent' : 'the selected agents'} can use this account through
              the agent. Use a private, single-member agent for personal mail.
            </p>
          </div>
        )}
        {error && (
          <p className='err' role='alert'>
            {error}
          </p>
        )}
      </div>
    </Dialog>
  )
}
