import { useEffect } from 'react'
import { useDispatch, useSelector } from 'react-redux'
import { Download, LoaderCircle } from 'lucide-react'
import toast from 'react-hot-toast'
import desktopBridge, { isDesktopApp } from 'src/services/desktopBridge'
import { desktopUpdate, updateChanged } from 'src/store/clientDevice/clientDevice'
import { updateAction, updateBusy } from 'src/utils/clientTools/desktopUpdates'

const selectUpdate = state => state.clientDevice.update

// The native app keeps the pending download across page reloads and server changes.
export const DesktopUpdates = () => {
  const dispatch = useDispatch()
  const status = useSelector(selectUpdate)

  useEffect(() => {
    if (!isDesktopApp()) return
    const unsubscribe = desktopBridge.onNativeEvent(event => {
      if (event.type === 'update') dispatch(updateChanged(event.status))
    })
    dispatch(desktopUpdate({ type: 'status' }))
    return unsubscribe
  }, [dispatch])

  useEffect(() => {
    if (updateAction(status) !== 'restart') return
    const id = toast(
      <span className='row'>
        Gendox {status.version} is ready
        <button className='btn primary s' onClick={() => dispatch(desktopUpdate({ type: 'install' }))}>
          Restart to update
        </button>
        <button className='btn ghost s' onClick={() => toast.dismiss(id)}>Later</button>
      </span>,
      { id: 'desktop-update', duration: Infinity }
    )
    return () => toast.dismiss(id)
  }, [dispatch, status])

  return null
}

export const UpdateButton = () => {
  const dispatch = useDispatch()
  const status = useSelector(selectUpdate)
  const action = updateAction(status)
  if (action !== 'download' && action !== 'busy') return null
  const busy = action === 'busy'
  const label = busy ? 'Updating Gendox…' : `Download Gendox ${status.version} and restart`
  return (
    <button className='btn ghost icon' title={label} aria-label={label} disabled={busy}
      onClick={() => dispatch(desktopUpdate({ type: 'install' }))}>
      {busy ? <LoaderCircle className='lucide turning' /> : <Download className='lucide' />}
    </button>
  )
}

export const UpdateSettings = () => {
  const dispatch = useDispatch()
  const status = useSelector(selectUpdate)
  if (!status) return null
  const { phase, channel, automatic, version, error } = status
  const busy = updateBusy(status)
  const configure = patch => dispatch(desktopUpdate({ type: 'configure', channel, automatic, ...patch }))
  const message = {
    idle: 'Gendox is up to date.',
    checking: 'Checking for updates…',
    available: `Gendox ${version} is available.`,
    downloading: 'Downloading and verifying…',
    ready: `Gendox ${version} will install when you quit.`,
    installing: 'Installing…'
  }[phase]
  return (
    <div className='field'>
      <label htmlFor='desktop-channel'>Update channel</label>
      <select id='desktop-channel' className='input' disabled={busy} value={channel}
        onChange={event => configure({ channel: event.target.value })}>
        <option value='stable'>Stable</option>
        <option value='beta'>Beta</option>
        <option value='alpha'>Alpha</option>
      </select>
      <label className='row'>
        <input type='checkbox' checked={automatic} disabled={busy}
          onChange={event => configure({ automatic: event.target.checked })} />
        Download updates automatically
      </label>
      <span className='help' role='status'>{error || message}</span>
      <div className='row'>
        <button className='btn s' disabled={busy} onClick={() => dispatch(desktopUpdate({ type: 'check' }))}>
          Check for updates
        </button>
        {version && !busy && (
          <button className='btn primary s' onClick={() => dispatch(desktopUpdate({ type: 'install' }))}>
            {phase === 'ready' ? 'Restart to update' : 'Download and restart'}
          </button>
        )}
      </div>
    </div>
  )
}
