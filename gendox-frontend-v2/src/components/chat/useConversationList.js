import { useMemo, useState } from 'react'
import { useDispatch, useSelector } from 'react-redux'
import toast from 'react-hot-toast'
import { saveConversationPreference } from 'src/store/chat/gendoxChat'
import { localStorageConstants } from 'src/utils/generalConstants'
import { moveRank, organize } from './workspace'

const labels = { PINNED: 'pinned', SETTLED: 'done' }

export default function useConversationList(threads, view = 'active') {
  const dispatch = useDispatch()
  const requests = useSelector(state => state.toolApprovals.pending)
  const pending = useMemo(() => new Set(requests.map(r => r.threadId)), [requests])
  const prefs = useMemo(() => Object.fromEntries((threads || []).map(t => [t.threadId, labels[t.status]])), [threads])
  const rows = useMemo(() => organize(threads || [], prefs, pending, view), [threads, prefs, pending, view])
  const [dragged, setDragged] = useState(null)
  const [target, setTarget] = useState(null)
  const [saving, setSaving] = useState(false)

  async function save(thread, status, sortRank) {
    if (saving) return
    setSaving(true)
    try {
      const token = window.localStorage.getItem(localStorageConstants.accessTokenKey)
      await dispatch(
        saveConversationPreference({ threadId: thread.threadId, preference: { status, sortRank }, token })
      ).unwrap()
    } catch {
      toast.error('Could not save conversation order. Please try again.')
    } finally {
      setSaving(false)
    }
  }

  function mark(thread, value) {
    const status = value === 'pinned' ? 'PINNED' : value === 'done' ? 'SETTLED' : 'ACTIVE'
    const first = rows.find(row => row.status === status && !pending.has(row.threadId))
    return save(thread, status, status === 'SETTLED' ? null : moveRank(null, first))
  }

  // Keep the original neighbors when a search hides some chats.
  const neighbors = useMemo(() => {
    const result = new Map()
    const previous = new Map()
    for (const row of rows) {
      if (row.status === 'SETTLED' || pending.has(row.threadId)) continue
      const above = previous.get(row.status)
      if (above) result.get(above).below = row
      result.set(row, { above })
      previous.set(row.status, row)
    }
    return result
  }, [rows, pending])

  // Both drop and the keyboard-accessible menu use the same insertion point.
  function move(thread, destination, after) {
    const pair = neighbors.get(destination)
    if (!pair || !neighbors.has(thread) || thread.status !== destination.status) return
    const above = after ? destination : pair.above
    const below = after ? pair.below : destination
    if (thread === above || thread === below) return
    return save(thread, thread.status, moveRank(above, below))
  }

  function menu(thread) {
    const { above, below } = neighbors.get(thread) || {}
    return {
      status: prefs[thread.threadId],
      onMark: value => mark(thread, value),
      onUp: above ? () => move(thread, above, false) : undefined,
      onDown: below ? () => move(thread, below, true) : undefined
    }
  }

  function clearDrag() {
    setDragged(null)
    setTarget(null)
  }

  function drag(thread) {
    return {
      draggable: !saving && neighbors.has(thread),
      'data-thread-id': thread.threadId,
      'data-insert': target?.id === thread.threadId ? target.edge : undefined,
      onDragStart: event => {
        event.dataTransfer.effectAllowed = 'move'
        event.dataTransfer.setData('application/x-gendox-thread', thread.threadId)
        setDragged(thread.threadId)
      },
      onDragEnd: clearDrag
    }
  }

  // Resolve the same insertion point for the indicator and the drop, including
  // the heading, gaps between rows and empty space below the last chat.
  function dropZone(list) {
    const source = list.find(thread => thread.threadId === dragged)
    if (!source || saving) return {}

    function position(event) {
      const row = event.target.closest('[data-thread-id]')
      const rect = row?.getBoundingClientRect()
      if (row && row.parentElement === event.currentTarget) {
        const thread = list.find(item => item.threadId === row.dataset.threadId)
        return { thread, after: event.clientY >= rect.top + rect.height / 2 }
      }
      const next = Array.from(event.currentTarget.querySelectorAll('[data-thread-id]')).findIndex(
        item => item.getBoundingClientRect().top > event.clientY
      )
      return next < 0 ? { thread: list.at(-1), after: true } : { thread: list[next], after: false }
    }

    return {
      onDragOver: event => {
        event.preventDefault()
        event.dataTransfer.dropEffect = 'move'
        const { thread, after } = position(event)
        const edge = after ? 'after' : 'before'
        if (thread === source) setTarget(null)
        else if (target?.id !== thread.threadId || target.edge !== edge) setTarget({ id: thread.threadId, edge })
      },
      onDragLeave: event => {
        if (!event.currentTarget.contains(event.relatedTarget)) setTarget(null)
      },
      onDrop: event => {
        event.preventDefault()
        const { thread, after } = position(event)
        move(source, thread, after)
        clearDrag()
      }
    }
  }

  return { rows, pending, prefs, menu, drag, dropZone }
}
