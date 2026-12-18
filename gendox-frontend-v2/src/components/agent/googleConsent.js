// The popup receives the authorization code. Only the API exchanges it for tokens.
export async function googleConsent(authorize, signal) {
  const popup = window.open('about:blank', '_blank', 'popup,width=560,height=720')
  if (!popup) throw new Error('Allow pop-ups to connect Google.')
  try {
    const { url } = await authorize()
    const destination = new URL(url)
    const state = destination.searchParams.get('state')
    if (
      destination.origin !== 'https://accounts.google.com' ||
      !state ||
      destination.searchParams.get('redirect_uri') !== location.origin + '/google-callback/'
    ) {
      throw new Error('Check the Google redirect URI for this Gendox installation.')
    }
    signal.throwIfAborted()
    return await new Promise((resolve, reject) => {
      const finish = code => {
        window.removeEventListener('message', receive)
        signal.removeEventListener('abort', cancel)
        clearInterval(timer)
        if (code) resolve({ state, code })
        else reject(new Error('Google sign-in cancelled or expired.'))
      }
      const cancel = () => finish(null)
      const receive = event => {
        if (
          event.origin !== location.origin ||
          event.source !== popup ||
          event.data?.type !== 'gendox.google.consent' ||
          event.data.state !== state
        )
          return
        finish(event.data.code)
      }
      const expires = Date.now() + 600000
      const timer = setInterval(() => {
        if (popup.closed || Date.now() > expires) cancel()
      }, 1000)
      signal.addEventListener('abort', cancel)
      window.addEventListener('message', receive)
      popup.location.replace(url)
    })
  } finally {
    popup.close()
  }
}
