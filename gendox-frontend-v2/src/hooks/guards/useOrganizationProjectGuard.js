import { useEffect } from 'react'
import { useRouter } from 'next/router'
import { useAuth } from 'src/authentication/useAuth'
import { localStorageConstants } from 'src/utils/generalConstants'
import { useDispatch } from 'react-redux'
import { fetchOrganization } from 'src/store/activeOrganization/activeOrganization'
import { fetchProject } from 'src/store/activeProject/activeProject'

const useOrganizationProjectGuard = (authProviderOption, pageConfig) => {
  const dispatch = useDispatch()
  const router = useRouter()
  const { user } = useAuth()
  const { organizationId: urlOrgId, projectId: urlProjId } = router.query

  const redirectPath = router.pathname
  const { isReady } = router
  useEffect(() => {
    // Only run if the auth provider is the one for which guard is applicable.
    if (authProviderOption === 'IFrameAuthProvider') return

    // Only run if a user is present.
    if (!user || !isReady) return

    // Only run the guard if pageConfig.runGuard is explicitly set to true.
    if (!pageConfig?.applyEffectiveOrgAndProjectIds) return
    if (redirectPath === '/oidc-callback') return
    if (typeof window === 'undefined') return
    const token = window.localStorage.getItem(localStorageConstants.accessTokenKey)

    //////    Organizations Validation   //////
    const organizations = user.organizations
    if (!organizations || organizations.length === 0) {
      router.push('/gendox/create-organization')
      return
    }
    // An unknown organization in the URL is a missing page, unless it is the one remembered from before
    // (on another server, or one the user has left): that one is dropped and the first organization taken.
    const localOrgId = window.localStorage.getItem(localStorageConstants.selectedOrganizationId)
    const staleOrg = Boolean(urlOrgId) && !organizations.find(o => o.id === urlOrgId)
    if (staleOrg && urlOrgId !== localOrgId) {
      router.push('/404')
      return
    }
    const candidateOrgId = staleOrg ? null : urlOrgId || localOrgId
    const effectiveOrg = organizations.find(o => o.id === candidateOrgId) || organizations[0]
    window.localStorage.setItem(localStorageConstants.selectedOrganizationId, effectiveOrg.id)

    //////    Projects Validation   //////
    const projects = effectiveOrg.projects
    if (!projects || projects.length === 0) {
      // creating the first agent still needs the organization
      dispatch(fetchOrganization({ organizationId: effectiveOrg.id, token }))
      router.push(`/gendox/create-project/?organizationId=${effectiveOrg.id}`)
      return
    }

    // The same for the project; after a dropped organization its project is dropped too.
    const localProjId = window.localStorage.getItem(localStorageConstants.selectedProjectId)
    const urlProjMissing = Boolean(urlProjId) && !projects.find(p => p.id === urlProjId)
    if (urlProjMissing && !staleOrg && urlProjId !== localProjId) {
      router.push('/404')
      return
    }
    const candidateProjId = staleOrg || urlProjMissing ? null : urlProjId || localProjId
    const effectiveProj = projects.find(p => p.id === candidateProjId) || projects[0]
    window.localStorage.setItem(localStorageConstants.selectedProjectId, effectiveProj.id)

    // update the url only if the effective organization or project is different from the original URL.
    // The new url runs this guard again, which loads them then; loading them now as well loaded both twice.
    if (urlOrgId !== effectiveOrg.id || urlProjId !== effectiveProj.id) {
      const slash = redirectPath.endsWith('/') ? '' : '/'
      // the page's own parameters are kept, and its hash
      const { organizationId, projectId, ...pageParams } = router.query
      const params = new URLSearchParams({ organizationId: effectiveOrg.id, projectId: effectiveProj.id, ...pageParams })
      const newUrl = `${redirectPath}${slash}?${params}${window.location.hash}`
      // replace, so Back does not return to the corrected URL
      router.replace(newUrl)
      return
    }

    dispatch(
      fetchOrganization({
        organizationId: effectiveOrg.id,
        token
      })
    )
    dispatch(
      fetchProject({
        organizationId: effectiveOrg.id,
        projectId: effectiveProj.id,
        token
      })
    )
  }, [urlOrgId, urlProjId, user, dispatch, redirectPath, isReady])
}

export default useOrganizationProjectGuard
