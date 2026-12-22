#import <WebKit/WebKit.h>

void configure_gendox_webview(void *handle) {
    WKWebView *webView = (__bridge WKWebView *)handle;
    webView.scrollView.pinchGestureRecognizer.enabled = NO;
}
