import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import useDismiss from 'src/hooks/useDismiss'

/**
 * A popover menu. It renders on <body>, so a scrolling parent cannot clip it.
 *
 * @param trigger - ({ onClick, open }) => the button that opens it
 * @param children - the menu content, or (close) => content
 * @param align - 'left' | 'right' edge of the trigger
 * @param up - open above the trigger
 * @param width - minimum width in px
 *
 * It keeps to the part of the window the phone's keyboard leaves free, and moves with its trigger when that changes.
 * A click on a `.mi` link or on `[data-close-menu]` closes the menu.
 */
const Menu = ({ trigger, children, align = 'left', up = false, width = 272 }) => {
  const [open, setOpen] = useState(false)
  const [position, setPosition] = useState(null)
  const anchorRef = useRef(null)
  const popRef = useRef(null)

  const close = () => setOpen(false)
  useDismiss(open, close)

  useLayoutEffect(() => {
    if (!open || !anchorRef.current) return
    const viewport = window.visualViewport
    // The wrapper has display: contents. Measure the trigger itself.
    const trigger = anchorRef.current.firstElementChild ?? anchorRef.current
    const place = () => {
      const r = trigger.getBoundingClientRect()
      const style = getComputedStyle(document.documentElement)
      const inset = side => parseFloat(style.getPropertyValue(`--safe-${side}`)) || 0
      // With the iOS keyboard open, trigger rectangles can be relative to the visible viewport.
      // Measure the space there, then convert the chosen edge to a fixed position.
      const visibleTop = viewport ? viewport.pageTop - window.scrollY : 0
      const fixedOffset = (viewport?.offsetTop ?? 0) - visibleTop
      const top = visibleTop + inset('top') + 8
      const bottom = visibleTop + (viewport?.height ?? window.innerHeight) - inset('bottom') - 8
      const minLeft = inset('left') + 8
      const right = window.innerWidth - inset('right') - 8
      const above = Math.min(r.top - 6, bottom) - top
      const below = bottom - Math.max(r.bottom + 6, top)
      const opensUp = above > 0 && (up || (below < popRef.current.scrollHeight && above > below))
      const w = Math.min(Math.max(r.width, width), right - minLeft)
      const left = align === 'right' ? r.right - w : r.left
      setPosition({
        width: w,
        left: Math.max(minLeft, Math.min(left, right - w)),
        maxHeight: `min(80vh, ${opensUp ? above : below}px)`,
        top: (opensUp ? top + above : bottom - below) + fixedOffset,
        translate: opensUp ? '0 -100%' : undefined
      })
    }
    place()
    const screen = viewport ?? window
    screen.addEventListener('resize', place)
    screen.addEventListener('scroll', place)

    return () => {
      screen.removeEventListener('resize', place)
      screen.removeEventListener('scroll', place)
    }
  }, [open, align, up, width])

  useEffect(() => {
    if (!open) return
    const onPointerDown = e => {
      if (popRef.current?.contains(e.target) || anchorRef.current?.contains(e.target)) return
      close()
    }
    document.addEventListener('mousedown', onPointerDown)

    return () => document.removeEventListener('mousedown', onPointerDown)
  }, [open])

  const onPopClick = e => {
    if (e.target.closest('a.mi, [data-close-menu]')) close()
  }

  return (
    <>
      <span ref={anchorRef} style={{ display: 'contents' }}>
        {trigger({ onClick: () => setOpen(o => !o), open })}
      </span>
      {open &&
        createPortal(
          <div className='pop' ref={popRef} style={position ?? { width, opacity: 0 }} onClick={onPopClick}>
            {typeof children === 'function' ? children(close) : children}
          </div>,
          document.body
        )}
    </>
  )
}

export default Menu
