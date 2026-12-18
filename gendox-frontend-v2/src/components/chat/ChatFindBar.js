import { useCallback, useEffect, useImperativeHandle, useRef, useState } from 'react'
import { flushSync } from 'react-dom'
import { ChevronDown, ChevronUp, Search, X } from 'lucide-react'

const MAX_MATCHES = 2000
const MAX_VISIBLE_RECTS = 400
const VIEWPORT_BUFFER = 200
const SLICE_MS = 6
const PROGRESS_MS = 50
const MUTATION_DEBOUNCE_MS = 250

// Lowercase without changing the length: İ lowercases to two characters, which would shift every position
// after it and put a match outside its text. The Greek final ς counts as σ, so a word matches in any case.
const foldCase = text => {
  const lower = text.toLowerCase()
  const folded =
    lower.length === text.length
      ? lower
      : Array.from(text, char => char.toLowerCase().slice(0, char.length)).join('')
  return folded.replace(/ς/g, 'σ')
}

const createTextWalker = root =>
  document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
    acceptNode: node => {
      if (!node.nodeValue) return NodeFilter.FILTER_REJECT
      const parent = node.parentElement
      if (!parent) return NodeFilter.FILTER_REJECT
      const tag = parent.tagName
      if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT') return NodeFilter.FILTER_REJECT
      if (parent.closest('[hidden]')) return NodeFilter.FILTER_REJECT
      const closedDetails = parent.closest('details:not([open])')
      if (closedDetails && !parent.closest('summary')) return NodeFilter.FILTER_REJECT
      return NodeFilter.FILTER_ACCEPT
    }
  })

const scrollMatchIntoView = (match, scrollEl) => {
  if (!match || !match.node.isConnected) return
  const len = match.node.nodeValue?.length ?? 0
  if (match.start > len || match.end > len) return
  const range = document.createRange()
  range.setStart(match.node, match.start)
  range.setEnd(match.node, match.end)
  const rect = range.getBoundingClientRect()
  range.detach?.()
  if (!rect || (rect.width === 0 && rect.height === 0)) return
  if (scrollEl) {
    const scRect = scrollEl.getBoundingClientRect()
    const targetTop = scrollEl.scrollTop + (rect.top - scRect.top) - scRect.height / 2 + rect.height / 2
    scrollEl.scrollTo({ top: Math.max(0, targetTop), behavior: 'smooth' })
  } else {
    match.node.parentElement?.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'smooth' })
  }
}

/** Opens with Cmd/Ctrl+F, or through `ref.current.open()` where there is no keyboard. */
const ChatFindBar = ({ ref, containerRef, scrollRef, rootRef }) => {
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [total, setTotal] = useState(0)
  const [capped, setCapped] = useState(false)
  const [index, setIndex] = useState(0)
  const inputRef = useRef(null)
  const overlayRef = useRef(null)
  const matchesRef = useRef([])
  const indexRef = useRef(0)
  const searchIdRef = useRef(0)
  const sliceTimerRef = useRef(null)
  const paintRafRef = useRef(null)

  const clearOverlay = useCallback(() => {
    if (paintRafRef.current) {
      cancelAnimationFrame(paintRafRef.current)
      paintRafRef.current = null
    }
    overlayRef.current?.replaceChildren()
  }, [])

  const ensureOverlay = useCallback(scrollEl => {
    let el = overlayRef.current
    if (!el) {
      el = document.createElement('div')
      el.className = 'gc-find-overlay'
      el.setAttribute('aria-hidden', 'true')
      overlayRef.current = el
    }
    if (el.parentNode !== scrollEl) {
      scrollEl.appendChild(el)
    }
    return el
  }, [])

  const paintOverlay = useCallback((matches, activeIndex) => {
    const scrollEl = scrollRef?.current
    if (!scrollEl || !matches.length) {
      clearOverlay()
      return
    }
    const overlay = ensureOverlay(scrollEl)
    const scRect = scrollEl.getBoundingClientRect()
    if (scRect.width === 0 && scRect.height === 0) {
      overlay.replaceChildren()
      return
    }

    const clamped = ((activeIndex % matches.length) + matches.length) % matches.length
    const viewTop = scRect.top - VIEWPORT_BUFFER
    const viewBottom = scRect.bottom + VIEWPORT_BUFFER
    const offsetX = scrollEl.scrollLeft - scRect.left
    const offsetY = scrollEl.scrollTop - scRect.top

    const parentVisible = new Map()
    const clipCache = new Map()
    const frag = document.createDocumentFragment()
    const range = document.createRange()
    let rectCount = 0

    try {
      for (let i = 0; i < matches.length; i++) {
        const isCurrent = i === clamped
        if (!isCurrent && rectCount >= MAX_VISIBLE_RECTS) continue
        const m = matches[i]
        if (!m.node.isConnected) continue
        const len = m.node.nodeValue?.length ?? 0
        if (m.start > len || m.end > len) continue
        const parent = m.node.parentElement
        if (!parent) continue

        let visible = parentVisible.get(parent)
        if (visible === undefined) {
          const pRect = parent.getBoundingClientRect()
          visible = pRect.bottom >= viewTop && pRect.top <= viewBottom && (pRect.width > 0 || pRect.height > 0)
          parentVisible.set(parent, visible)
        }
        if (!visible) continue

        let clip = clipCache.get(parent)
        if (clip === undefined) {
          const hScroller = parent.closest('pre, .gc-table')
          if (hScroller) {
            const hRect = hScroller.getBoundingClientRect()
            clip = [Math.max(scRect.left, hRect.left), Math.min(scRect.right, hRect.right)]
          } else {
            clip = [scRect.left, scRect.right]
          }
          clipCache.set(parent, clip)
        }

        range.setStart(m.node, m.start)
        range.setEnd(m.node, m.end)
        const rects = range.getClientRects()
        for (let rIdx = 0; rIdx < rects.length; rIdx++) {
          const r = rects[rIdx]
          if (r.width <= 0 || r.height <= 0 || r.bottom < viewTop || r.top > viewBottom) continue
          const left = Math.max(r.left, clip[0])
          const right = Math.min(r.right, clip[1])
          if (right <= left) continue
          const mark = document.createElement('div')
          mark.className = isCurrent ? 'gc-find-mark current' : 'gc-find-mark'
          mark.style.cssText =
            'top:' + (r.top + offsetY) + 'px;left:' + (left + offsetX) + 'px;width:' + (right - left) + 'px;height:' + r.height + 'px'
          frag.appendChild(mark)
          rectCount += 1
          if (!isCurrent && rectCount >= MAX_VISIBLE_RECTS) break
        }
      }
    } finally {
      range.detach?.()
    }

    overlay.replaceChildren(frag)
  }, [clearOverlay, ensureOverlay, scrollRef])

  const schedulePaint = useCallback(() => {
    if (paintRafRef.current) return
    paintRafRef.current = requestAnimationFrame(() => {
      paintRafRef.current = null
      paintOverlay(matchesRef.current, indexRef.current)
    })
  }, [paintOverlay])

  const cancelSearch = useCallback(() => {
    searchIdRef.current += 1
    if (sliceTimerRef.current) {
      clearTimeout(sliceTimerRef.current)
      sliceTimerRef.current = null
    }
  }, [])

  const applyMatch = useCallback((matches, activeIndex, shouldScroll) => {
    if (!matches.length) {
      clearOverlay()
      return
    }
    const clamped = ((activeIndex % matches.length) + matches.length) % matches.length
    paintOverlay(matches, clamped)
    if (shouldScroll) scrollMatchIntoView(matches[clamped], scrollRef?.current)
  }, [clearOverlay, paintOverlay, scrollRef])

  const close = useCallback(() => {
    cancelSearch()
    setOpen(false)
    matchesRef.current = []
    indexRef.current = 0
    setTotal(0)
    setCapped(false)
    setIndex(0)
    clearOverlay()
  }, [cancelSearch, clearOverlay])

  // Focused in the same event: phones open the keyboard only for a focus that follows a tap directly.
  const show = useCallback(() => {
    flushSync(() => setOpen(true))
    inputRef.current?.focus()
    inputRef.current?.select()
  }, [])
  useImperativeHandle(ref, () => ({ open: show }), [show])

  // Asynchronous, time-sliced, cancelable search: yields every SLICE_MS so typing never stalls,
  // and streams match count / visible highlights every PROGRESS_MS.
  const startSearch = useCallback((nextQuery, keepIndex, shouldScroll) => {
    cancelSearch()
    const runId = searchIdRef.current
    const root = containerRef?.current
    const needle = nextQuery ? foldCase(nextQuery) : ''

    if (!root || !needle.length) {
      matchesRef.current = []
      indexRef.current = 0
      setTotal(0)
      setCapped(false)
      setIndex(0)
      clearOverlay()
      return
    }

    const walker = createTextWalker(root)
    const matches = []
    let isCapped = false
    let scrolled = !shouldScroll
    let lastFlush = performance.now()

    const flush = final => {
      if (runId !== searchIdRef.current) return
      matchesRef.current = matches
      setTotal(matches.length)
      setCapped(isCapped)
      const nextIdx = matches.length ? Math.min(keepIndex, matches.length - 1) : 0
      indexRef.current = nextIdx
      setIndex(nextIdx)
      const scrollNow = !scrolled && matches.length > 0
      if (scrollNow) scrolled = true
      if (final || matches.length > 0) applyMatch(matches, nextIdx, scrollNow)
    }

    const stepChunk = () => {
      sliceTimerRef.current = null
      if (runId !== searchIdRef.current) return
      const sliceStart = performance.now()
      let node
      while ((node = walker.nextNode())) {
        const text = foldCase(node.nodeValue)
        let pos = 0
        while (pos <= text.length - needle.length) {
          const idx = text.indexOf(needle, pos)
          if (idx === -1) break
          if (matches.length >= MAX_MATCHES) {
            isCapped = true
            flush(true)
            return
          }
          matches.push({ node, start: idx, end: idx + needle.length })
          pos = idx + needle.length
        }
        const now = performance.now()
        if (now - lastFlush >= PROGRESS_MS) {
          lastFlush = now
          flush(false)
        }
        if (now - sliceStart >= SLICE_MS) {
          sliceTimerRef.current = setTimeout(stepChunk, 0)
          return
        }
      }
      flush(true)
    }

    // Yield once before starting so the keystroke always paints in the input first.
    sliceTimerRef.current = setTimeout(stepChunk, 0)
  }, [applyMatch, cancelSearch, clearOverlay, containerRef])

  useEffect(() => {
    const onKeyDown = e => {
      if ((e.metaKey || e.ctrlKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'f') {
        if (!rootRef?.current || rootRef.current.offsetParent === null) return
        e.preventDefault()
        show()
      } else if (open && e.key === 'Escape') {
        e.preventDefault()
        close()
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [open, close, show, rootRef])

  useEffect(() => {
    if (!open) {
      cancelSearch()
      clearOverlay()
      return
    }
    startSearch(query, 0, true)
  }, [open, query, cancelSearch, clearOverlay, startSearch])

  useEffect(() => {
    if (!open || !query) return
    const scrollEl = scrollRef?.current
    const contentEl = containerRef?.current
    if (!scrollEl) return
    scrollEl.addEventListener('scroll', schedulePaint, { passive: true, capture: true })
    const resizeObserver = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(schedulePaint) : null
    resizeObserver?.observe(scrollEl)
    if (contentEl) resizeObserver?.observe(contentEl)
    return () => {
      scrollEl.removeEventListener('scroll', schedulePaint, { capture: true })
      resizeObserver?.disconnect()
    }
  }, [open, query, scrollRef, containerRef, schedulePaint])

  useEffect(() => {
    if (!open || !query || !containerRef?.current) return
    let timer = null
    const observer = new MutationObserver(() => {
      clearTimeout(timer)
      timer = setTimeout(() => startSearch(query, indexRef.current, false), MUTATION_DEBOUNCE_MS)
    })
    observer.observe(containerRef.current, { childList: true, subtree: true, characterData: true })
    return () => {
      clearTimeout(timer)
      observer.disconnect()
    }
  }, [open, query, containerRef, startSearch])

  useEffect(() => () => {
    cancelSearch()
    clearOverlay()
    overlayRef.current?.remove()
    overlayRef.current = null
  }, [cancelSearch, clearOverlay])

  const step = delta => {
    const matches = matchesRef.current
    if (!matches.length) return
    const next = ((indexRef.current + delta) % matches.length + matches.length) % matches.length
    indexRef.current = next
    setIndex(next)
    applyMatch(matches, next, true)
  }

  if (!open) return null

  const totalLabel = capped ? total + '+' : String(total)

  return (
    <div className='gc-find' role='search' aria-label='Find in chat'>
      <Search className='lucide' />
      <input
        ref={inputRef}
        type='text'
        value={query}
        onChange={e => setQuery(e.target.value)}
        onKeyDown={e => {
          if (e.key === 'Enter') {
            e.preventDefault()
            step(e.shiftKey ? -1 : 1)
          } else if (e.key === 'Escape') {
            e.preventDefault()
            close()
          }
        }}
        placeholder='Find in chat…'
        aria-label='Find in chat'
      />
      {query && <span className='gc-find-count'>{total ? (index + 1) + ' / ' + totalLabel : '0 / 0'}</span>}
      <button type='button' className='btn ghost s icon' title='Previous match' disabled={!total} onClick={() => step(-1)}>
        <ChevronUp className='lucide' />
      </button>
      <button type='button' className='btn ghost s icon' title='Next match' disabled={!total} onClick={() => step(1)}>
        <ChevronDown className='lucide' />
      </button>
      <button type='button' className='btn ghost s icon' title='Close' onClick={close}>
        <X className='lucide' />
      </button>
    </div>
  )
}

export default ChatFindBar
