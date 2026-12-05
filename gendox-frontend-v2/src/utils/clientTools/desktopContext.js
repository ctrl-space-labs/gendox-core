// Client capability metadata only: no local paths, commands or saved note contents.
import { agentMode } from './preferences.js'

export const DESKTOP_CONTEXT_TYPE = 'GENDOX_DESKTOP'

export function desktopMessageContext(desktopApp, device, projectId) {
  if (!desktopApp) return null
  const mode = agentMode(device?.preferences, device?.folders, projectId)
  const localCommandsAvailable = device?.folders?.enforcement_available === true || device?.folders?.full_access_available === true
  return {
    contextType: DESKTOP_CONTEXT_TYPE,
    value: JSON.stringify({
      source: 'gendox-desktop',
      approvalMode: mode,
      localCommandsAvailable,
      // The system tools this app runs; the server offers the model only these (only run_command for now).
      // None in Plan, or where commands cannot run here: the agent is then never offered them.
      clientTools: localCommandsAvailable && mode !== 'plan' ? ['run_command'] : []
    })
  }
}
