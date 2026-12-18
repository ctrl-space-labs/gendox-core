import { useState } from 'react'
import Link from 'next/link'
import { Sunrise } from 'lucide-react'
import Dialog from 'src/components/ui/Dialog'
import { getErrorMessage } from 'src/utils/errorHandler'
import { scheduleCron } from './schedule'

export default function ScheduleDialog({ request, href, onClose, onSaved }) {
  const [name, setName] = useState('')
  const [prompt, setPrompt] = useState('')
  const [frequency, setFrequency] = useState('weekdays')
  const [time, setTime] = useState('06:00')
  const [custom, setCustom] = useState('0 0 6 * * MON-FRI')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const cron = scheduleCron(frequency, time, custom)

  const morning = () => {
    setName('Morning briefing')
    setPrompt(
      'What do I need to know for today? Use the morning-briefing skill to summarize new Gmail messages and changes in Google Drive. Highlight actions for me, deadlines and links to the sources.'
    )
    setFrequency('weekdays')
    setTime('06:00')
  }

  const create = async () => {
    setBusy(true)
    try {
      await request(api => api.create({ name: name.trim(), prompt: prompt.trim(), cron }))
      onSaved()
    } catch (e) {
      setError(getErrorMessage(e))
      setBusy(false)
    }
  }

  return (
    <Dialog
      open
      busy={busy}
      onClose={onClose}
      title='New schedule'
      subtitle='Each run starts a private chat as you. Your devices can be offline.'
      footer={
        <>
          <button className='btn' onClick={onClose}>
            Cancel
          </button>
          <button
            className='btn primary'
            onClick={create}
            disabled={
              !name.trim() ||
              !prompt.trim() ||
              (frequency === 'custom' ? !custom.trim() : frequency !== 'event' && !time)
            }
          >
            {busy ? 'Creating…' : 'Create schedule'}
          </button>
        </>
      }
    >
      <div className='form'>
        {!name && !prompt && (
          <button className='btn s' onClick={morning}>
            <Sunrise className='lucide' />
            Use morning briefing
          </button>
        )}
        <label className='field'>
          <span className='lab'>Name</span>
          <input className='input' maxLength={120} value={name} onChange={e => setName(e.target.value)} />
        </label>
        <label className='field'>
          <span className='lab'>Prompt</span>
          <textarea
            className='input'
            rows={5}
            maxLength={32000}
            value={prompt}
            onChange={e => setPrompt(e.target.value)}
            placeholder='What should this agent do?'
          />
        </label>
        {prompt.includes('morning-briefing') && (
          <p className='muted sm'>
            Before running, connect Gmail and Drive in{' '}
            <Link className='link' href={href('/gendox/agent-tools')}>
              Tools
            </Link>{' '}
            and add morning-briefing in{' '}
            <Link className='link' href={href('/gendox/agent-skills')}>
              Skills
            </Link>
            .
          </p>
        )}
        <div className='row' style={{ flexWrap: 'wrap' }}>
          <label className='field' style={{ flex: '1 1 160px' }}>
            <span className='lab'>Repeat</span>
            <select className='input' value={frequency} onChange={e => setFrequency(e.target.value)}>
              <option value='weekdays'>Weekdays</option>
              <option value='daily'>Every day</option>
              <option value='custom'>Custom cron</option>
              <option value='event'>On demand only</option>
            </select>
          </label>
          {frequency === 'custom' ? (
            <label className='field' style={{ flex: '1 1 190px' }}>
              <span className='lab'>Cron (UTC)</span>
              <input className='input mono' maxLength={120} value={custom} onChange={e => setCustom(e.target.value)} />
            </label>
          ) : (
            frequency !== 'event' && (
              <label className='field'>
                <span className='lab'>Time (UTC)</span>
                <input type='time' className='input' value={time} onChange={e => setTime(e.target.value)} />
              </label>
            )
          )}
        </div>
        <p className='muted sm'>
          {frequency === 'event'
            ? 'Start a run here or through the authenticated API.'
            : frequency === 'custom'
            ? 'Use six UTC fields, starting with 0 for seconds.'
            : 'UTC stays fixed. Your local time may shift with daylight saving.'}
        </p>
        <p className='muted sm'>
          Device tools are unavailable. If a tool needs approval, open the run’s chat to decide.
        </p>
        {error && (
          <p role='alert' className='err'>
            {error}
          </p>
        )}
      </div>
    </Dialog>
  )
}
