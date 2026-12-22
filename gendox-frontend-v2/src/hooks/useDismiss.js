import { useEffect, useRef } from 'react'

const layers = []

function dismiss(event) {
  if (event.defaultPrevented || event.isComposing) return
  if (event.type === 'keydown' && event.key !== 'Escape') return
  // The dock keeps hidden tabs mounted. Skip their search bars and mention pickers.
  const layer = layers.find(({ anchor }) => !anchor || anchor.current?.getClientRects().length)
  if (!layer) return

  event.preventDefault()
  layer.close.current()
}

/** Escape and Android Back close one layer, in reverse order of opening. */
export default function useDismiss(open, onClose, anchor) {
  const close = useRef(onClose)
  close.current = onClose

  useEffect(() => {
    if (!open) return
    const layer = { close, anchor }
    layers.unshift(layer)
    window.addEventListener('keydown', dismiss)
    window.addEventListener('gendox:back', dismiss)

    return () => {
      layers.splice(layers.indexOf(layer), 1)
      if (layers.length) return
      window.removeEventListener('keydown', dismiss)
      window.removeEventListener('gendox:back', dismiss)
    }
  }, [open, anchor])
}
