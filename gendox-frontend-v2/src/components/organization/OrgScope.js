import { useEffect } from 'react'
import { useDispatch, useSelector } from 'react-redux'
import Link from 'next/link'
import useActiveScope from 'src/hooks/useActiveScope'
import { fetchOrganizationPlans } from 'src/store/activeOrganization/activeOrganization'
import { getToken } from 'src/components/agent/useAgent'
import Avatar from 'src/components/ui/Avatar'

// the organization's settings, one page each
export const ORG_TABS = [
  { id: 'general', title: 'General', path: '/gendox/organization-settings' },
  { id: 'members', title: 'Members', path: '/gendox/organization-members' },
  { id: 'plan', title: 'Plan', path: '/gendox/plan' },
  { id: 'usage', title: 'Usage', path: '/gendox/usage' },
  { id: 'api', title: 'API keys', path: '/gendox/api-keys' },
  { id: 'providers', title: 'Model providers', path: '/gendox/model-providers' },
  { id: 'connectors', title: 'Connected services', path: '/gendox/connectors' }
]

/**
 * The header of the organization's settings pages, with their tabs.
 * @param tab - the tab to highlight
 */
const OrgScope = ({ tab }) => {
  const { organization, organizationId, href } = useActiveScope()
  const dispatch = useDispatch()
  // through the store, so a page that needs the plan as well shares the request
  const planName = useSelector(state =>
    state.activeOrganization.organizationPlansFor === organizationId
      ? state.activeOrganization.organizationPlans?.subscriptionPlan?.name || ''
      : ''
  )

  useEffect(() => {
    if (organizationId) dispatch(fetchOrganizationPlans({ organizationId, token: getToken() }))
  }, [dispatch, organizationId])

  if (!organization) return null

  return (
    <div className='scope'>
      <div className='scope-top'>
        <Avatar name={organization.name} seed={organization.id} size='l' />
        <div style={{ minWidth: 0 }}>
          <h1>{organization.name}</h1>
          <p className='muted sm'>Organization settings{planName ? ` · ${planName}` : ''}</p>
        </div>
      </div>
      <nav className='subnav'>
        {ORG_TABS.map(t => (
          <Link key={t.id} href={href(t.path)} className={t.id === tab ? 'on' : ''}>
            {t.title}
          </Link>
        ))}
      </nav>
    </div>
  )
}

export default OrgScope
