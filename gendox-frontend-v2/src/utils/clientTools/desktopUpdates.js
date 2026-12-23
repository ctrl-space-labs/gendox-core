export const updateBusy = status => ['checking', 'downloading', 'installing'].includes(status?.phase)

export function updateAction(status) {
  if (!status) return null
  if (status.automatic) return status.phase === 'ready' ? 'restart' : null
  if (status.phase === 'available') return 'download'
  if (status.phase === 'downloading' || status.phase === 'installing') return 'busy'
  return null
}
