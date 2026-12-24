import { useEffect, useRef, useState } from 'react'
import { toPlainPreview } from './chatUtils'
import { messageTitle } from './workspace'

export default function MessagePicker({ turns, scroll, content, onJump }) {
  const rail = useRef(null)
  const list = useRef(null)
  const [current, setCurrent] = useState(-1)
  const [preview, setPreview] = useState(null)

  useEffect(() => {
    const pane = scroll.current
    const thread = content.current
    // Measure on resize (including streaming and expanding a tool), not on every scroll.
    let tops = []
    const update = () => {
      if (!tops.length) return
      const bottom = pane.scrollHeight - pane.scrollTop - pane.clientHeight < 10
      const index = bottom ? tops.length - 1 : tops.findLastIndex(top => top <= pane.scrollTop + 32)
      setCurrent(Math.max(0, index))
    }
    const observer = new ResizeObserver(() => {
      if (!rail.current?.offsetWidth || pane.scrollHeight <= pane.clientHeight) {
        tops = []
        setCurrent(-1)
        setPreview(null)
        return
      }
      tops = Array.from(thread.querySelectorAll(':scope > .gc-turn'), turn => turn.offsetTop)
      update()
    })
    observer.observe(rail.current)
    observer.observe(pane)
    observer.observe(thread)
    pane.addEventListener('scroll', update)

    return () => {
      observer.disconnect()
      pane.removeEventListener('scroll', update)
    }
  }, [scroll, content, turns.length])

  // Keep the reading position in view even when there are more markers than fit.
  useEffect(() => {
    const markers = list.current
    const marker = markers?.children[current]
    if (marker && !markers.matches(':hover') && !markers.querySelector(':focus-visible')) {
      markers.scrollTop = marker.offsetTop + (marker.offsetHeight - markers.clientHeight) / 2
    }
  }, [current])

  const show = (button, index) => {
    const rect = button.getBoundingClientRect()
    const center = rail.current.getBoundingClientRect().top
    setPreview({ index, top: rect.top + rect.height / 2 - center })
  }
  const reposition = () => {
    const button = list.current.children[preview?.index]
    if (button) show(button, preview.index)
  }
  const keyDown = (event, index) => {
    if (event.key === 'Escape') return setPreview(null)
    const next = { ArrowUp: index - 1, ArrowDown: index + 1, Home: 0, End: turns.length - 1 }[event.key]
    if (next === undefined) return
    event.preventDefault()
    list.current.children[next]?.focus()
  }

  const turn = turns[preview?.index]
  const reply = turn?.items.findLast(item => item.type === 'answer' && item.message.message?.trim())

  return (
    <div className='gc-picker' ref={rail}>
      {current >= 0 && (
        <nav aria-label='Conversation messages' onMouseLeave={() => setPreview(null)}>
          <div className='gc-markers' ref={list} onScroll={reposition}>
            {turns.map((turn, index) => (
              <button
                key={turn.key}
                type='button'
                aria-label={`Message ${index + 1}, ${messageTitle(turn)}`}
                aria-current={index === current || undefined}
                tabIndex={index === current ? 0 : -1}
                onMouseEnter={event => show(event.currentTarget, index)}
                onFocus={event => show(event.currentTarget, index)}
                onBlur={() => setPreview(null)}
                onKeyDown={event => keyDown(event, index)}
                onClick={() => {
                  setPreview(null)
                  onJump(index)
                }}
              />
            ))}
          </div>
          {turn && (
            <div className='gc-message-preview' style={{ '--marker-y': preview.top + 'px' }}>
              <div className='trunc'>{messageTitle(turn)}</div>
              {reply && <p className='muted'>{toPlainPreview(reply.message.message).slice(0, 320)}</p>}
            </div>
          )}
        </nav>
      )}
    </div>
  )
}
