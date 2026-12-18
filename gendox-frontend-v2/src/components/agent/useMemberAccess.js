import { useEffect, useState } from 'react'
import useActiveScope from 'src/hooks/useActiveScope'
import { connectionService } from 'src/gendox-sdk/agentSettingsService'
import { useAgentSettings } from './useAgentSettings'

// Invitations and direct membership changes review the same effective project connections.
export default function useMemberAccess(open, recipients, selectedProject) {
  const { organizationId, projectId } = useActiveScope()
  const target = selectedProject ?? projectId
  const request = useAgentSettings(connectionService, organizationId, target)
  const [result, setResult] = useState(null)
  const [confirmed, setConfirmed] = useState(null)
  const [retry, setRetry] = useState(0)

  useEffect(() => {
    setResult(null)
    setConfirmed(null)
    if (!open || !target) return
    let current = true
    request(api => api.memberAccess()).then(
      data => current && setResult({ request, ...data }),
      () => current && setResult({ request, failed: true })
    )

    return () => {
      current = false
    }
  }, [open, request, retry, target])

  const access = open && result?.request === request ? result : null
  const checked = confirmed === recipients && Boolean(recipients)
  const ready = Boolean(access?.services && (!access.services.length || checked))
  let notice = null
  if (access?.failed) {
    notice = (
      <p className='err' role='alert'>
        Couldn’t check connected services.{' '}
        <button className='link' onClick={() => setRetry(n => n + 1)}>
          Retry
        </button>
      </p>
    )
  } else if (!access && target) {
    notice = (
      <p className='muted sm' role='status'>
        Checking connected services…
      </p>
    )
  } else if (access?.services.length) {
    notice = (
      <div className='alert' style={{ '--c': 'var(--warn)' }}>
        <b>New members can use connected accounts</b>
        <p>They can ask this agent to read data or use tools from {access.services.join(', ')}.</p>
        <label className='check'>
          <input type='checkbox' checked={checked} onChange={e => setConfirmed(e.target.checked ? recipients : null)} />
          I want to share this access with the selected people.
        </label>
      </div>
    )
  }

  return { ready, notice, review: access?.revision }
}
