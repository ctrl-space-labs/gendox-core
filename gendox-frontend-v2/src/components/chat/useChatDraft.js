import { inlineQuote, removeReferences } from './workspace'
import { useEffect, useState } from 'react'

export default function useChatDraft(key, initialKey, initialQuote, attachments) {
  const [message, setMessage] = useState('')
  const [loaded, setLoaded] = useState(null)
  useEffect(() => {
    if (!key) return
    // The dock keeps its original key when the first reply assigns a thread ID.
    if (loaded === initialKey && key !== initialKey) {
      try {
        sessionStorage.removeItem(initialKey)
      } catch {}
      setLoaded(key)
      return
    }
    let saved
    try {
      saved = JSON.parse(sessionStorage.getItem(key))
    } catch {}
    // A reload restores text but cannot restore local File objects.
    const missing = saved?.files?.filter(ref => !attachments.some(item => item.reference === ref)) || []
    const quotes = saved?.quotes || (!saved && initialQuote ? [initialQuote] : [])
    setMessage([...quotes.map(inlineQuote), saved?.held, removeReferences(saved?.text || '', missing)].filter(Boolean).join('\n\n'))
    setLoaded(key)
  }, [key])

  useEffect(() => {
    if (!key || key !== loaded) return
    try {
      if (message) sessionStorage.setItem(key, JSON.stringify({ text: message, files: attachments.map(item => item.reference) }))
      else sessionStorage.removeItem(key)
    } catch {
      /* Storage is optional. */
    }
  }, [key, loaded, message, attachments])

  return { message, setMessage }
}
