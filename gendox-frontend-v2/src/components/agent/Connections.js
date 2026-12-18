import { useState } from 'react'
import { Plus, Unplug } from 'lucide-react'
import toast from 'react-hot-toast'
import ConfirmDialog from 'src/components/ui/ConfirmDialog'
import { SkeletonList } from 'src/components/ui/Skeleton'
import { connectionService } from 'src/gendox-sdk/agentSettingsService'
import { getErrorMessage } from 'src/utils/errorHandler'
import { useAgentSettings, useSettingsList } from './useAgentSettings'
import ConnectionDialog, { providers } from './ConnectionDialog'

export default function Connections({ organizationId, projectId, projects = [], isPublic }) {
  const request = useAgentSettings(connectionService, organizationId, projectId)
  const { items, error, reload } = useSettingsList(request)
  const [editing, setEditing] = useState(null)
  const [action, setAction] = useState(null)

  const confirm = async () => {
    try {
      await request(api => (action.restore ? api.useOrganization(action.name) : api.remove(action.name)))
      toast.success(action.restore ? 'Organization connection selected' : 'Account disconnected')
      reload()
    } catch (e) {
      toast.error(getErrorMessage(e))
    }
  }

  return (
    <>
      <div className='list-h'>
        <div style={{ flex: '1 1 260px' }}>
          <h2>Agent connections</h2>
          <p className='muted sm'>
            {projectId
              ? 'Use Gmail, Google Drive and MCP tools in private chats and schedules.'
              : 'Connect an account once, then choose which agents may use it. Access starts empty.'}
          </p>
        </div>
        <button className='btn primary' disabled={!items} onClick={() => setEditing({})}>
          <Plus className='lucide' />
          Connect account
        </button>
      </div>
      {isPublic && (
        <p className='alert' style={{ '--c': 'var(--warn)' }}>
          This agent is public. Connected tools are available only when the agent is private.
        </p>
      )}
      <div className='card'>
        {error ? (
          <div role='alert' className='card-b'>
            {error}{' '}
            <button className='btn s' onClick={reload}>
              Retry
            </button>
          </div>
        ) : !items ? (
          <SkeletonList rows={1} />
        ) : items.length === 0 ? (
          <div className='item'>
            <Unplug className='lucide' />
            <span className='muted'>No accounts connected. Add Gmail and Drive for a morning briefing.</span>
          </div>
        ) : (
          items.map(item => {
            const shared = projectId && !item.projectId
            const { icon: Icon, title } = providers[item.provider]
            return (
              <div key={item.name} className='item' style={{ flexWrap: 'wrap' }}>
                <span className='avatar' style={{ '--h': item.enabled ? 205 : 30 }}>
                  <Icon className='lucide' />
                </span>
                <div style={{ flex: '1 1 210px', overflowWrap: 'anywhere' }}>
                  <div className='row' style={{ flexWrap: 'wrap' }}>
                    <b>{item.name}</b>
                    <span className={item.enabled ? 'badge ok dot' : 'badge'}>
                      {item.enabled ? title : 'Disabled here'}
                    </span>
                    {projectId ? (
                      <span className='badge'>{shared ? 'Organization' : 'This agent'}</span>
                    ) : (
                      <span className='badge'>
                        {item.projectIds.length} {item.projectIds.length === 1 ? 'agent' : 'agents'}
                      </span>
                    )}
                  </div>
                  {item.enabled && <p className='muted sm'>{item.tools.join(' · ')}</p>}
                </div>
                <div className='row' style={{ flexWrap: 'wrap' }}>
                  {!projectId && item.enabled && (
                    <button className='btn s' onClick={() => setEditing({ item, share: true })}>
                      Manage access
                    </button>
                  )}
                  {projectId && !shared && (
                    <button className='btn s' onClick={() => setAction({ name: item.name, restore: true })}>
                      Use organization
                    </button>
                  )}
                  <button className='btn s' onClick={() => setEditing({ item })}>
                    {shared ? 'Override' : item.enabled ? 'Replace' : 'Set up'}
                  </button>
                  {(item.enabled || !projectId) && (
                    <button className='btn ghost s' onClick={() => setAction({ name: item.name })}>
                      {shared ? 'Disable here' : 'Disconnect'}
                    </button>
                  )}
                </div>
              </div>
            )
          })
        )}
      </div>
      {editing && (
        <ConnectionDialog
          editing={editing}
          request={request}
          items={items}
          projects={projects}
          projectId={projectId}
          onClose={() => setEditing(null)}
          onSaved={() => {
            setEditing(null)
            reload()
            toast.success('Connection saved')
          }}
        />
      )}
      {action && (
        <ConfirmDialog
          open
          onClose={() => setAction(null)}
          onConfirm={confirm}
          title={action.restore ? 'Use the shared account?' : 'Disconnect ' + action.name + '?'}
          text={
            action.restore
              ? 'If the organization has granted access, this replaces the agent’s settings with the shared account for all members.'
              : projectId
              ? 'This agent and its schedules will lose access. Other agents keep their settings.'
              : 'Agents and schedules using this shared account will lose access. To revoke Google consent, also remove access in your Google account.'
          }
          danger={!action.restore}
          confirmLabel={action.restore ? 'Use shared account' : 'Disconnect'}
        />
      )}
    </>
  )
}
