package com.adblocker.app

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayInputStream

/**
 * متصفح داخلي يحجب الإعلانات:
 * 1) يمنع الطلبات إلى نطاقات الإعلانات ومسارات الإعلانات المعروفة.
 * 2) يخفي عناصر الإعلانات في الصفحات.
 * 3) على يوتيوب: يتخطى إعلانات الفيديو تلقائياً ويخفي الإعلانات الجانبية.
 */
class BrowserActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var urlBar: EditText

    private val adPathParts = listOf(
        "/pagead/", "/api/stats/ads", "/ptracking", "get_midroll_", "/youtubei/v1/player/ad_break",
        "/doubleclick/", "/adserver/", "/ads/js/", "adsbygoogle.js", "/show_ads"
    )

    private val js = """
(function(){
  if (window.__abInjected) return; window.__abInjected = true;
  var css = [
    'ins.adsbygoogle','[id^="google_ads"]','iframe[src*="doubleclick"]','iframe[src*="googlesyndication"]',
    '[class*="ad-banner"]','[class*="adsbox"]','[id*="ad-container"]','[class*="sponsored"]',
    '.video-ads','.ytp-ad-module','.ytp-ad-overlay-container','.ytp-ad-image-overlay',
    'ytd-ad-slot-renderer','ytd-in-feed-ad-layout-renderer','ytd-promoted-sparkles-web-renderer',
    'ytd-display-ad-renderer','ytd-banner-promo-renderer','ytd-statement-banner-renderer','#masthead-ad',
    'ytm-promoted-sparkles-web-renderer','ytm-companion-ad-renderer','ad-slot-renderer',
    'ytm-promoted-video-renderer','ytd-player-legacy-desktop-watch-ads-renderer'
  ].join(',') + '{display:none !important;}';
  var st = document.createElement('style'); st.textContent = css;
  (document.head || document.documentElement).appendChild(st);

  if (/youtube\.com$/.test(location.hostname)) {
    setInterval(function(){
      var p = document.querySelector('.html5-video-player');
      var v = document.querySelector('video');
      if (p && v && p.classList.contains('ad-showing')) {
        v.muted = true;
        if (isFinite(v.duration) && v.duration > 0) { v.currentTime = v.duration; }
        v.playbackRate = 16;
      }
      var btn = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern, .ytp-ad-skip-button-container button');
      if (btn) btn.click();
      var close = document.querySelector('.ytp-ad-overlay-close-button');
      if (close) close.click();
    }, 300);
  }
})();
"""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BlockList.size() == 0) BlockList.load(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR
        }
        urlBar = EditText(this).apply {
            setSingleLine()
            hint = "ابحث أو اكتب رابط الموقع"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(32, 28, 32, 28)
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                ) {
                    load(text.toString()); true
                } else false
            }
        }
        web = WebView(this)
        root.addView(urlBar, LinearLayout.LayoutParams(-1, -2))
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                val host = u.host ?: return null
                val path = (u.path ?: "") + (u.query?.let { "?$it" } ?: "")
                val blocked = BlockList.isBlocked(host) || adPathParts.any { path.contains(it) }
                return if (blocked) {
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                } else null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                urlBar.setText(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(js, null)
            }
        }
        load(intent.getStringExtra("url") ?: "https://m.youtube.com")
    }

    private fun load(input: String) {
        val t = input.trim()
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains('.') && !t.contains(' ') -> "https://$t"
            else -> "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(t, "UTF-8")
        }
        web.loadUrl(url)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
