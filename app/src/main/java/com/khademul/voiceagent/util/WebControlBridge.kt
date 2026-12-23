package com.khademul.voiceagent.util

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import java.lang.ref.WeakReference
import java.net.URLEncoder

/**
 * Ostad v10.0 Full Web UI Control Bridge & Built-In Site Shortcut Map.
 * Keeps a pre-mapped directory of popular websites, search templates, and JS DOM
 * automation commands so Ostad can navigate, search, click, fill, scroll, and read
 * pages inside WebHubActivity reliably without guessing URLs or crashing.
 */
object WebControlBridge {

    data class SiteShortcut(
        val id: String,
        val label: String,
        val homeUrl: String,
        val searchUrlTemplate: String = "",
        val category: String = "General"
    )

    val SITE_SHORTCUTS: List<SiteShortcut> = listOf(
        SiteShortcut("gemini", "✦ Gemini", "https://gemini.google.com", "", "AI"),
        SiteShortcut("google", "🔍 Google", "https://www.google.com", "https://www.google.com/search?q=%s", "Search"),
        SiteShortcut("youtube", "▶ YouTube", "https://m.youtube.com", "https://m.youtube.com/results?search_query=%s", "Video"),
        SiteShortcut("facebook", "📘 Facebook", "https://m.facebook.com", "https://m.facebook.com/search/top/?q=%s", "Social"),
        SiteShortcut("instagram", "📷 Insta", "https://www.instagram.com", "", "Social"),
        SiteShortcut("gmail", "✉️ Gmail", "https://mail.google.com", "", "Mail"),
        SiteShortcut("github", "🐙 GitHub", "https://github.com", "https://github.com/search?q=%s", "Dev"),
        SiteShortcut("wiki", "📚 Wiki", "https://bn.wikipedia.org", "https://bn.wikipedia.org/w/index.php?search=%s", "Knowledge"),
        SiteShortcut("news", "📰 Prothom Alo", "https://www.prothomalo.com", "https://www.prothomalo.com/search?q=%s", "News"),
        SiteShortcut("daraz", "🛒 Daraz", "https://www.daraz.com.bd", "https://www.daraz.com.bd/catalog/?q=%s", "Shopping")
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var activeWebViewRef: WeakReference<WebView>? = null
    @Volatile var currentUrl: String = ""
        private set
    @Volatile var currentTitle: String = ""
        private set

    fun attach(webView: WebView) {
        activeWebViewRef = WeakReference(webView)
    }

    fun detach(webView: WebView) {
        if (activeWebViewRef?.get() === webView) {
            activeWebViewRef = null
        }
    }

    fun updatePageMeta(url: String?, title: String?) {
        if (!url.isNullOrBlank()) currentUrl = url
        if (!title.isNullOrBlank()) currentTitle = title
    }

    fun resolveShortcutUrl(queryOrSite: String, searchTerm: String = ""): String? {
        val key = queryOrSite.trim().lowercase()
        val match = SITE_SHORTCUTS.firstOrNull {
            it.id == key || it.label.lowercase().contains(key)
        } ?: return null
        if (searchTerm.isNotBlank() && match.searchUrlTemplate.isNotBlank()) {
            val enc = URLEncoder.encode(searchTerm.trim(), "UTF-8")
            return match.searchUrlTemplate.replace("%s", enc)
        }
        return match.homeUrl
    }

    fun getCompactSiteMapSummary(): String =
        SITE_SHORTCUTS.joinToString(" | ") { "${it.id}:${it.homeUrl}" }

    fun navigateTo(url: String): Boolean {
        val wv = activeWebViewRef?.get() ?: return false
        val safeUrl = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        mainHandler.post { try { wv.loadUrl(safeUrl) } catch (_: Exception) {} }
        return true
    }

    fun clickByTextJs(label: String): Boolean {
        val wv = activeWebViewRef?.get() ?: return false
        val escaped = label.replace("\\", "\\\\").replace("'", "\\'").trim().lowercase()
        val js = """
            (function(){
              var els = document.querySelectorAll('a,button,input[type=submit],[role=button]');
              for(var i=0;i<els.length;i++){
                var t=(els[i].innerText||els[i].value||els[i].getAttribute('aria-label')||'').trim().toLowerCase();
                if(t && t.indexOf('$escaped')!==-1){ els[i].click(); return 'CLICKED:'+t.slice(0,40); }
              }
              return 'NOT_FOUND';
            })()
        """.trimIndent()
        mainHandler.post { try { wv.evaluateJavascript(js, null) } catch (_: Exception) {} }
        return true
    }

    fun scrollPageJs(down: Boolean): Boolean {
        val wv = activeWebViewRef?.get() ?: return false
        val delta = if (down) 650 else -650
        mainHandler.post { try { wv.evaluateJavascript("window.scrollBy({top:$delta,behavior:'smooth'});", null) } catch (_: Exception) {} }
        return true
    }

    fun extractDomMapJs(): String = """
        (function(){
          var out = [];
          var els = document.querySelectorAll('a,button,input,textarea,select,[role=button]');
          for(var i=0;i<els.length && out.length<35;i++){
            var el = els[i];
            var txt = (el.innerText||el.placeholder||el.getAttribute('aria-label')||el.value||'').replace(/\s+/g,' ').trim();
            if(txt.length>0){ out.push('['+out.length+'] '+el.tagName.toLowerCase()+': '+txt.slice(0,55)); }
          }
          return (document.title||'') + ' (' + location.href + ')\n' + out.join('\n');
        })()
    """.trimIndent()
}
