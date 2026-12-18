import { useRef, useState } from 'react'
import { CalendarClock, History, Pause, Play, Plus, Trash2 } from 'lucide-react'
import toast from 'react-hot-toast'
import AppLayout from 'src/layouts/AppLayout'
import AgentScope from 'src/components/agent/AgentScope'
import AgentPageSkeleton from 'src/components/agent/AgentPageSkeleton'
import ConfirmDialog from 'src/components/ui/ConfirmDialog'
import { SkeletonList } from 'src/components/ui/Skeleton'
import useHasOrgRole from 'src/authentication/hooks/useHasOrgRole'
import useAgent from 'src/components/agent/useAgent'
import { useAgentSettings, useSettingsList } from 'src/components/agent/useAgentSettings'
import { automationService } from 'src/gendox-sdk/agentSettingsService'
import { getErrorMessage } from 'src/utils/errorHandler'
import { describeSchedule, localTime } from 'src/components/agent/schedule'
import ScheduleDialog from 'src/components/agent/ScheduleDialog'
import RunHistory from 'src/components/agent/RunHistory'

function Schedules({ organizationId, projectId, href }) {
  const request = useAgentSettings(automationService, organizationId, projectId)
  const { items, error, reload } = useSettingsList(request)
  const [creating, setCreating] = useState(false)
  const [history, setHistory] = useState(null)
  const [removing, setRemoving] = useState(null)
  const [busy, setBusy] = useState(false)
  const runKeys = useRef(new Map())

  const change = async (item, action) => {
    if (busy) return
    setBusy(true)
    try {
      if (action === 'run') {
        // Keep the key for an ambiguous network failure so retrying cannot enqueue a second run.
        const keys = runKeys.current
        if (!keys.has(item.id)) keys.set(item.id, crypto.randomUUID())
        await request(api => api.run(item.id, keys.get(item.id)))
        keys.delete(item.id)
        setHistory(item)
      } else {
        if (action === 'remove') await request(api => api.remove(item.id))
        else await request(api => api.setEnabled(item.id, !item.enabled))
        reload()
      }
    } catch (e) {
      toast.error(getErrorMessage(e))
    } finally {
      setBusy(false)
    }
  }

  return (
    <>
      <div className='list-h'>
        <div style={{ flex: '1 1 270px' }}>
          <h2>My schedules</h2>
          <p className='muted sm'>Run this agent while you’re away. Each result opens in a private chat.</p>
        </div>
        <button className='btn primary' onClick={() => setCreating(true)}>
          <Plus className='lucide' />
          New schedule
        </button>
      </div>
      {error ? (
        <div role='alert'>
          {error}{' '}
          <button className='btn s' onClick={reload}>
            Retry
          </button>
        </div>
      ) : !items ? (
        <SkeletonList />
      ) : !items.length ? (
        <div className='card card-b stack'>
          <div className='row'>
            <CalendarClock className='lucide' />
            <b>No schedules yet</b>
          </div>
          <p className='muted sm'>Try a weekday morning briefing or save a prompt to run on demand.</p>
        </div>
      ) : (
        items.map(item => (
          <div className='card' key={item.id}>
            <div className='card-b stack' style={{ overflowWrap: 'anywhere' }}>
              <div className='row' style={{ flexWrap: 'wrap' }}>
                <b>{item.name}</b>
                <span className={item.enabled ? 'badge ok dot' : 'badge'}>{item.enabled ? 'Active' : 'Paused'}</span>
              </div>
              <p className='muted sm' style={{ whiteSpace: 'pre-wrap' }}>
                {item.prompt}
              </p>
              <div className='row sm' style={{ flexWrap: 'wrap' }}>
                <CalendarClock className='lucide' />
                {describeSchedule(item.cron)}
                {item.nextRun && <span className='muted'>Next run · {localTime(item.nextRun)}</span>}
              </div>
              <div className='row' style={{ flexWrap: 'wrap' }}>
                <button className='btn s' disabled={busy || !item.enabled} onClick={() => change(item, 'run')}>
                  <Play className='lucide' />
                  Run now
                </button>
                <button className='btn s' onClick={() => setHistory(item)}>
                  <History className='lucide' />
                  Run history
                </button>
                <span className='sp' />
                <button className='btn ghost s' disabled={busy} onClick={() => change(item, 'toggle')}>
                  {item.enabled ? (
                    <>
                      <Pause className='lucide' />
                      Pause
                    </>
                  ) : (
                    'Resume'
                  )}
                </button>
                <button
                  className='btn ghost s icon'
                  disabled={busy}
                  aria-label={'Remove ' + item.name}
                  onClick={() => setRemoving(item)}
                >
                  <Trash2 className='lucide' />
                </button>
              </div>
            </div>
          </div>
        ))
      )}
      {creating && (
        <ScheduleDialog
          request={request}
          href={href}
          onClose={() => setCreating(false)}
          onSaved={() => {
            setCreating(false)
            reload()
            toast.success('Schedule created')
          }}
        />
      )}
      {history && (
        <RunHistory
          schedule={history}
          request={request}
          onClose={() => {
            setHistory(null)
            reload()
          }}
        />
      )}
      {removing && (
        <ConfirmDialog
          open
          title={'Remove ' + removing.name + '?'}
          text='Future runs and queued requests will stop. Existing conversations will stay in your history.'
          confirmLabel='Remove'
          onClose={() => setRemoving(null)}
          onConfirm={() => change(removing, 'remove')}
        />
      )}
    </>
  )
}

function AgentSchedulesPage() {
  const { project, organizationId, projectId, href } = useAgent()
  const canEdit = useHasOrgRole({ organizationId, roles: ['OP_UPDATE_PROJECT'] })
  if (!project) return <AgentPageSkeleton tab='schedules' />

  return (
    <main className='content'>
      <AgentScope project={project} tab='schedules' />
      {canEdit ? (
        <Schedules key={projectId} organizationId={organizationId} projectId={projectId} href={href} />
      ) : (
        <p className='muted'>You need permission to edit this agent to manage your schedules.</p>
      )}
    </main>
  )
}

AgentSchedulesPage.getLayout = page => (
  <AppLayout page='agents' title='Schedules' crumb='Agents'>
    {page}
  </AppLayout>
)
AgentSchedulesPage.pageConfig = { applyEffectiveOrgAndProjectIds: true }

export default AgentSchedulesPage
