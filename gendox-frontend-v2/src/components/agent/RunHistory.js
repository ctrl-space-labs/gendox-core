import { useEffect, useState } from 'react'
import Link from 'next/link'
import { ExternalLink } from 'lucide-react'
import Dialog from 'src/components/ui/Dialog'
import { SkeletonList } from 'src/components/ui/Skeleton'
import { conversationPath } from 'src/utils/clientTools/deepLinks'
import { getErrorMessage } from 'src/utils/errorHandler'
import { localTime } from './schedule'

const statuses = {
  QUEUED: ['Queued', 'info'],
  RUNNING: ['Running', 'info'],
  COMPLETED: ['Completed', 'ok'],
  WAITING_FOR_TOOLS: ['Needs approval', 'warn'],
  RESUMED: ['Resumed', 'info'],
  FAILED: ['Failed', 'err'],
  CANCELLED: ['Cancelled', ''],
  NEEDS_REVIEW: ['Check outcome', 'warn'],
  ACCESS_DENIED: ['Access denied', 'err'],
  LIMIT_REACHED: ['Usage limit reached', 'warn']
}

export default function RunHistory({ schedule, request, onClose }) {
  const [runs, setRuns] = useState(null)
  const [error, setError] = useState('')
  const [version, setVersion] = useState(0)

  useEffect(() => {
    let current = true
    let timer
    const load = async () => {
      try {
        const items = await request(api => api.runs(schedule.id))
        if (!current) return
        setRuns(items)
        setError('')
        if (items.some(r => ['QUEUED', 'RUNNING', 'WAITING_FOR_TOOLS'].includes(r.status)))
          timer = setTimeout(load, 5000)
      } catch (e) {
        if (current) setError(getErrorMessage(e))
      }
    }
    load()
    return () => {
      current = false
      clearTimeout(timer)
    }
  }, [schedule.id, request, version])

  return (
    <Dialog
      open
      onClose={onClose}
      title='Run history'
      subtitle={schedule.name}
      footer={
        <>
          <button className='btn' onClick={() => setVersion(v => v + 1)}>
            Refresh
          </button>
          <button className='btn primary' onClick={onClose}>
            Done
          </button>
        </>
      }
    >
      {error ? (
        <p role='alert' className='err'>
          {error}
        </p>
      ) : !runs ? (
        <SkeletonList />
      ) : !runs.length ? (
        <p className='muted'>No runs yet.</p>
      ) : (
        runs.map(run => {
          const [label, tone] = statuses[run.status] || [run.status, '']
          return (
            <div key={run.id} className='item' style={{ flexWrap: 'wrap' }}>
              <div style={{ flex: '1 1 185px' }}>
                <span className={'badge dot ' + tone}>{label}</span>
                <p className='muted sm'>{localTime(run.createdAt)}</p>
              </div>
              {run.threadId && (
                <Link className='btn s' href={conversationPath({ ...schedule, threadId: run.threadId })}>
                  {run.status === 'WAITING_FOR_TOOLS' ? 'Review in chat' : 'Open chat'}
                  <ExternalLink className='lucide' />
                </Link>
              )}
            </div>
          )
        })
      )}
    </Dialog>
  )
}
