// The web app's server choice, mainly for development: the /server/ page saves it, and a script in
// _document.js applies it to window.__GENDOX_ENV__ before the app loads, as the desktop app does.
// Plain JavaScript, so tests/serverChoice.test.mjs can import it.

/** localStorage: { current: address or null, custom: [{ name, address, config: { apiUrl, oidcAuthority, clientId } }] } */
export const STORAGE_KEY = 'gendox.servers.v1'

export const webServers = info => {
  const site = { name: "This site's server", address: new URL(info.site).origin, custom: false }
  const custom = info.custom.map(server => ({ ...server, custom: true }))

  return { servers: [site, ...custom], current: custom.find(server => server.address === info.current) || site }
}

const LOOPBACK = /^(localhost|127\.0\.0\.1|\[::1\])$/

// Only infer a scheme for typed addresses. The browser and native shell still enforce their own HTTP policies.
export function serverAddress(input) {
  const address = input.trim()
  if (!address || address.includes('://')) return address
  const local = /^(?:localhost|[\w.-]+\.localhost|127\.0\.0\.1|\[::1\]|10\.0\.2\.2)(?=[:/]|$)/i.test(address)

  return `${local ? 'http' : 'https'}://${address}`
}

/** The API base of a server address, ending in a slash. The site's address means its /gendox/api/v1. */
export function apiBaseOf(address) {
  let url
  try {
    url = new URL(serverAddress(address))
  } catch {
    throw new Error('This is not a valid address.')
  }
  if (url.protocol !== 'https:' && !(url.protocol === 'http:' && LOOPBACK.test(url.hostname))) throw new Error('Use an https:// address.')
  const path = url.pathname.replace(/\/+$/, '')

  return `${url.origin}${path || '/gendox/api/v1'}/`
}

/** Whether an origin is in the site's allowlist. In an entry, * stands for one subdomain label or a port. */
export const isAllowed = (origin, patterns = []) =>
  patterns.some(pattern => {
    const parts = String(pattern).trim().replace(/\/$/, '').split('*')
    const escaped = parts.map(part => part.replace(/[.+?^${}()|[\]\\]/g, '\\$&'))

    return new RegExp(`^${escaped.join('[a-z0-9-]+')}$`, 'i').test(origin)
  })

/** A server's public client configuration. */
export async function clientConfig(apiBase) {
  const response = await fetch(`${apiBase}public/client-config`, { cache: 'no-store' })
  if (!response.ok) throw new Error(`The server answered ${response.status}.`)

  return response.json()
}
