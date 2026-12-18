import { useCallback, useEffect, useState } from 'react'
import { useDispatch } from 'react-redux'
import { getToken } from 'src/components/agent/useAgent'
import { getErrorMessage } from 'src/utils/errorHandler'

// Use a thunk closure so OAuth codes and bearer credentials never enter Redux actions or state.
export function useAgentSettings(service, organizationId, projectId) {
  const dispatch = useDispatch()

  return useCallback(
    operation => dispatch(() => operation(service(organizationId, projectId, getToken()))),
    [dispatch, service, organizationId, projectId]
  )
}

export function useSettingsList(request) {
  const [result, setResult] = useState({})
  const [version, setVersion] = useState(0)
  const reload = useCallback(() => setVersion(v => v + 1), [])

  useEffect(() => {
    let current = true
    request(api => api.list()).then(
      items => current && setResult({ request, items }),
      error => current && setResult({ request, error: getErrorMessage(error) })
    )

    return () => {
      current = false
    }
  }, [request, version])

  return { ...(result.request === request ? result : {}), reload }
}
