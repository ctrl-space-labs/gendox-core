// "Name — what it does"; the chat shows the name, the menus the whole label
export const MODES = Object.freeze({
  ask: 'Ask — before every command',
  auto: 'Auto — writes only in the folders allowed in Profile',
  full: 'Full access — can write anywhere on this computer',
  plan: 'Plan — no local commands'
})
export const DEFAULT_PREFERENCES = Object.freeze({
  mode: 'ask',
  notifications: false,
  answerNotifications: true,
  approvalNotifications: true
})
const KEY = 'gendox.client.preferences.v1'

export function readPreferences(storage) {
  try {
    const value = JSON.parse(storage?.getItem(KEY) || '{}')
    return {
      mode: Object.hasOwn(MODES, value?.mode) ? value.mode : 'ask',
      // per agent (projectId) on this device: { mode?, model? } chosen in the chat
      agents: value?.agents && typeof value.agents === 'object' ? value.agents : {},
      ...Object.fromEntries(
        ['notifications', 'answerNotifications', 'approvalNotifications'].map(key => [
          key,
          typeof value?.[key] === 'boolean' ? value[key] : DEFAULT_PREFERENCES[key]
        ])
      )
    }
  } catch {
    return { ...DEFAULT_PREFERENCES }
  }
}

export function savePreferences(storage, value) {
  const settings = { ...DEFAULT_PREFERENCES, ...value }
  if (!Object.hasOwn(MODES, settings.mode)) throw new Error('Choose a valid approval mode.')
  storage.setItem(KEY, JSON.stringify(settings))
  return settings
}

export function approvalDecision(mode) {
  return mode === 'auto' || mode === 'full' ? 'allow' : mode === 'plan' ? 'decline' : 'ask'
}

// Auto needs folder write protection (macOS, Linux); Full access is for where there is none yet (Windows)
export const modeDisabled = (mode, folders) =>
  (mode === 'auto' && !folders?.enforcement_available) || (mode === 'full' && !folders?.full_access_available)

export const listedModes = folders => Object.keys(MODES).filter(mode => mode !== 'full' || folders?.full_access_available)

/** The mode of an agent's commands: its own, else the default; one this computer cannot run is Ask. */
export function agentMode(preferences, folders, projectId) {
  const mode = preferences?.agents?.[projectId]?.mode ?? preferences?.mode
  return Object.hasOwn(MODES, mode) && !modeDisabled(mode, folders) ? mode : 'ask'
}
