package dev.gendox.app

import android.graphics.Color
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

private const val APP_ORIGIN = "http://tauri.localhost"

class MainActivity : TauriActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
  }

  // The page draws under the system bars. Android controls the foreground icons.
  override fun onWebViewCreate(webView: WebView) {
    super.onWebViewCreate(webView)
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
    WebViewCompat.addWebMessageListener(webView, "GendoxAndroid", setOf(APP_ORIGIN)) { _, message, _, main, _ ->
      if (!main) return@addWebMessageListener
      val color = runCatching { Color.parseColor(message.data) }.getOrNull() ?: return@addWebMessageListener
      val light = Color.luminance(color) > 0.5f
      WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
      }
    }
  }

  private var backRegistered = false

  // Register after Tauri's own history callback. Give the page first refusal, just like Escape.
  override fun onWebViewHistoryChanged(webView: WebView) {
    super.onWebViewHistoryChanged(webView)
    if (backRegistered) return
    backRegistered = true
    onBackPressedDispatcher.addCallback(this) {
      webView.evaluateJavascript("window.dispatchEvent(new Event('gendox:back', {cancelable:true}))") { navigate ->
        if (navigate != "false") goBack(webView)
      }
    }
  }

  // From the app, never back to the server's sign-in page, which is used up, or to the page shown while
  // connecting: Back leaves the app there.
  private fun goBack(webView: WebView) {
    val history = webView.copyBackForwardList()
    val previous = if (history.currentIndex > 0) history.getItemAtIndex(history.currentIndex - 1)?.url else null
    if (previous == null || (isApp(history.currentItem?.url) && !isScreen(previous))) moveTaskToBack(true)
    else webView.goBack()
  }

  private fun isApp(url: String?) = url?.startsWith("$APP_ORIGIN/") == true

  private fun isScreen(url: String) = isApp(url) && !url.startsWith("$APP_ORIGIN/__desktop/")
}
