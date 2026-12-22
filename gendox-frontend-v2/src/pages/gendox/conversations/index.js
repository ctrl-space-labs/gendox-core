import { useRouter } from 'next/router'
import { useEffect } from 'react'

// Keep old bookmarks working after moving conversation management into the sidebar.
export default function ConversationsRedirect() {
  const router = useRouter()
  useEffect(() => {
    if (router.isReady) router.replace({ pathname: '/gendox/agent-home', query: router.query })
  }, [router.isReady])
  return null
}
