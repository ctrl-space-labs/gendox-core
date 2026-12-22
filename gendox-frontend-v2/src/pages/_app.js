import { useEffect } from 'react'
import Head from 'next/head'
import { Provider } from 'react-redux'

// Design tokens first, then the components that use them
import 'src/styles/themes.css'
import 'src/styles/base.css'
import 'src/styles/app.css'
import 'src/styles/chat-workspace.css'

import { store } from 'src/store'
import RouteHandler from 'src/authentication/components/RouteHandler'
import OrganizationProjectGuard from 'src/authentication/components/OrganizationProjectGuard'
import { AuthProvider } from 'src/authentication/context/AuthContext'
import { IFrameMessageManagerProvider } from 'src/authentication/context/IFrameMessageManagerContext'
import { registerAxiosInterceptors } from 'src/configs/axiosInterceptors'
import Toasts from 'src/components/ui/Toasts'
import RouteProgress from 'src/components/ui/RouteProgress'
import OptionalAnalyticsTracking from 'src/components/analytics/OptionalAnalyticsTracking'
import ClientToolsProvider from 'src/components/client-tools/ClientToolsProvider'
import useAppTheme from 'src/hooks/useAppTheme'

// Register the global 401 -> '/' redirect interceptor once for the whole app
registerAxiosInterceptors()

const App = props => {
  const { Component, pageProps } = props
  const theme = useAppTheme()
  const themeColor = theme && getComputedStyle(document.documentElement).getPropertyValue('--bg').trim()

  // Keep Android's status and navigation icons readable over the app theme.
  useEffect(() => {
    if (themeColor) window.GendoxAndroid?.postMessage(themeColor)
  }, [themeColor])

  const getLayout = Component.getLayout ?? (page => page)
  const pageConfig = Component.pageConfig ?? undefined
  const routeType = pageConfig?.routeType ?? 'private'
  // By default it is PKCE, for /embed pages it is IFrameAuthProvider
  const authProviderOption = pageConfig?.authProviderOption ?? 'PKCEAuthProvider'

  // Not in embeds: the chat runs inside other websites, where Gendox's own tags don't belong,
  // and the gtag linker would add `_gl` to every link a visitor clicks in an answer.
  const showAnalytics =
    authProviderOption !== 'IFrameAuthProvider' &&
    Boolean(process.env.NEXT_PUBLIC_GTAG_ID || process.env.NEXT_PUBLIC_META_PIXEL_ID)

  return (
    <Provider store={store}>
      <Head>
        <title>Gendox</title>
        <meta name='viewport' content='initial-scale=1, width=device-width, viewport-fit=cover' />
        {themeColor && <meta name='theme-color' content={themeColor} />}
      </Head>

      <IFrameMessageManagerProvider>
        <AuthProvider option={authProviderOption}>
          <ClientToolsProvider>
            {showAnalytics && <OptionalAnalyticsTracking />}
            <OrganizationProjectGuard authProviderOption={authProviderOption} pageConfig={pageConfig}>
              <RouteHandler routeType={routeType}>{getLayout(<Component {...pageProps} />)}</RouteHandler>
            </OrganizationProjectGuard>
            <Toasts />
            <RouteProgress />
            {/* the desktop app has no title bar: this strip moves the window on every page */}
            <div className='window-drag' data-tauri-drag-region />
          </ClientToolsProvider>
        </AuthProvider>
      </IFrameMessageManagerProvider>
    </Provider>
  )
}

export default App
