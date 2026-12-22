import { useDispatch, useSelector } from 'react-redux'
import { Check, ChevronDown, Cpu, ShieldCheck } from 'lucide-react'
import Menu from 'src/components/ui/Menu'
import MenuList from 'src/components/ui/MenuList'
import useModels from 'src/components/agent/useModels'
import { providerLabel } from 'src/components/agent/ModelPicker'
import { saveClientPreferences } from 'src/store/clientDevice/clientDevice'
import { MODES, agentMode, listedModes, modeDisabled } from 'src/utils/clientTools/preferences'

/**
 * Beside Send: the agent's model and, in the desktop app, how its commands are approved. Both are saved
 * per agent in this device's preferences; choosing the agent's own model or the default mode clears them.
 */
const AgentOptions = ({ agent, organizationId }) => {
  const dispatch = useDispatch()
  const { preferences, folders } = useSelector(state => state.clientDevice)
  const { completion: models } = useModels(organizationId, agent.projectId)
  const chosen = preferences.agents?.[agent.projectId] || {}
  const modelName = chosen.model || agent.completionModelName
  const model = models.find(item => item.name === modelName)
  const mode = agentMode(preferences, folders, agent.projectId)

  const choose = patch => {
    const next = { ...chosen, ...patch }
    if (next.model === agent.completionModelName) delete next.model
    if (next.mode === preferences.mode) delete next.mode
    dispatch(saveClientPreferences({ agents: { ...preferences.agents, [agent.projectId]: next } }))
  }

  return (
    <>
      <Menu
        up
        align='right'
        width={340}
        trigger={({ onClick }) => (
          <button
            type='button'
            className='btn ghost s gc-opt'
            title='The model this agent answers with'
            onClick={onClick}
          >
            <Cpu className='lucide' />
            <span className='trunc'>{model?.model || modelName || 'Model'}</span>
            <ChevronDown className='lucide' />
          </button>
        )}
      >
        <div className='h'>Model</div>
        <MenuList
          items={models}
          currentId={model?.id}
          noun='models'
          searchText={item => `${item.model || item.name} ${providerLabel(item.aiModelProvider?.name)}`}
          maxHeight={320}
        >
          {item => (
            <button
              key={item.id}
              type='button'
              className='mi tall'
              data-close-menu
              onClick={() => choose({ model: item.name })}
            >
              <span className='gc-option-copy'>
                <span className='trunc'>{item.model || item.name}</span>
                <span className='faint sm'>{providerLabel(item.aiModelProvider?.name)}</span>
              </span>
              {item.name === agent.completionModelName && <span className='faint sm'>Default</span>}
              {item.name === modelName && <Check className='lucide' />}
            </button>
          )}
        </MenuList>
      </Menu>

      {/* only the desktop app knows its folders, and only it runs commands */}
      {folders && (
        <Menu
          up
          align='right'
          width={340}
          trigger={({ onClick }) => (
            <button
              type='button'
              className='btn ghost s gc-opt'
              title='How this agent’s commands are approved'
              onClick={onClick}
            >
              <ShieldCheck className='lucide' />
              <span className='trunc'>{MODES[mode].split(' — ')[0]}</span>
              <ChevronDown className='lucide' />
            </button>
          )}
        >
          <div className='h'>Command approvals</div>
          {listedModes(folders).map(value => (
            <button
              key={value}
              type='button'
              className='mi tall'
              disabled={modeDisabled(value, folders)}
              data-close-menu
              onClick={() => choose({ mode: value })}
            >
              <span className='gc-option-copy'>
                <span>{MODES[value].split(' — ')[0]}</span>
                <span className='faint sm'>{MODES[value].split(' — ')[1]}</span>
              </span>
              {value === mode && <Check className='lucide' />}
            </button>
          ))}
        </Menu>
      )}
    </>
  )
}

export default AgentOptions
