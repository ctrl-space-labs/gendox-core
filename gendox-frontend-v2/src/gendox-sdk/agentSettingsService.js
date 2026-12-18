import axios from 'axios'
import apiRequests from 'src/configs/apiRequest'

const request = (token, method, url, data, headers) =>
  axios({ method, url, data, headers: { Authorization: `Bearer ${token}`, ...headers } }).then(
    response => response.data
  )

export function connectionService(organizationId, projectId, token) {
  const base = apiRequests.agentConnections(organizationId, projectId)
  const path = name => base + '/' + encodeURIComponent(name)

  return {
    list: () => request(token, 'get', base),
    memberAccess: () => request(token, 'get', base + '/member-access'),
    discover: setup => request(token, 'post', base + '/discover', setup),
    save: (name, setup) => request(token, 'put', path(name), setup),
    remove: name => request(token, 'delete', path(name)),
    share: (name, access) => request(token, 'put', path(name) + '/projects', access),
    useOrganization: name => request(token, 'post', path(name) + '/use-organization'),
    authorize: (name, provider) => request(token, 'post', path(name) + '/authorize', { provider }),
    complete: (name, consent) => request(token, 'post', path(name) + '/complete', consent)
  }
}

export function automationService(organizationId, projectId, token) {
  const base = apiRequests.agentAutomations(organizationId, projectId)
  const path = id => base + '/' + encodeURIComponent(id)

  return {
    list: () => request(token, 'get', base),
    create: definition => request(token, 'post', base, definition),
    setEnabled: (id, enabled) => request(token, 'patch', path(id), { enabled }),
    remove: id => request(token, 'delete', path(id)),
    runs: id => request(token, 'get', path(id) + '/runs'),
    run: (id, key) => request(token, 'post', path(id) + '/runs', undefined, { 'Idempotency-Key': key })
  }
}
