package com.khademul.voiceagent

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.khademul.voiceagent.util.FileManagerHelper
import com.khademul.voiceagent.util.WebControlBridge
import java.net.URLEncoder

/**
 * Ostad v10.0 Crash-Proof In-App Web Hub & Full Web UI Controller.
 * Fixes MaterialButton theme inflation crash, adds ARM32 low-RAM render-process crash recovery,
 * pre-mapped site shortcuts, live DOM site-map inspector, and instant AI Read + BN<->EN translation.
 */
class WebHubActivity : AppCompatActivity() {

    private var webView: WebView? = null
    private var currentUrl = "https://gemini.google.com"
    private lateinit var tvTitle: TextView
    private lateinit var etUrl: EditText
    private lateinit var pbLoading: ProgressBar

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_web_hub)
        } catch (e: Throwable) {
            Toast.makeText(this, "WebView চালু করতে সমস্যা হয়েছে — ব্রাউজারে খোলা হচ্ছে।", Toast.LENGTH_LONG).show()
            openExternally(intent.getStringExtra("TARGET_URL") ?: currentUrl)
            finish()
            return
        }

        currentUrl = intent.getStringExtra("TARGET_URL")?.takeIf { it.isNotBlank() } ?: "https://gemini.google.com"
        val title = intent.getStringExtra("TARGET_TITLE") ?: "Web Hub"
        tvTitle = findViewById(R.id.tvWebTitle)
        etUrl = findViewById(R.id.etWebUrl)
        pbLoading = findViewById(R.id.pbWebLoading)
        tvTitle.text = title
        etUrl.setText(currentUrl)

        buildShortcutStrip()

        val wv = findViewById<WebView>(R.id.webView)
        webView = wv
        configureWebView(wv)
        WebControlBridge.attach(wv)
        safeLoadUrl(currentUrl)

        findViewById<Button>(R.id.btnWebBack).setOnClickListener {
            if (webView?.canGoBack() == true) webView?.goBack() else finish()
        }
        findViewById<Button>(R.id.btnWebExternal).setOnClickListener {
            openExternally(webView?.url ?: currentUrl)
        }
        findViewById<Button>(R.id.btnWebGo).setOnClickListener {
            navigateFromInput(etUrl.text?.toString().orEmpty())
        }
        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH) {
                navigateFromInput(etUrl.text?.toString().orEmpty())
                true
            } else false
        }
        findViewById<Button>(R.id.btnWebSummarize).setOnClickListener {
            extractPageTextAndSend(translateOnly = false)
        }
        findViewById<Button>(R.id.btnWebTranslate).setOnClickListener {
            extractPageTextAndSend(translateOnly = true)
        }
        findViewById<Button>(R.id.btnWebMap).setOnClickListener {
            webView?.evaluateJavascript(WebControlBridge.extractDomMapJs()) { raw ->
                val clean = decodeJsString(raw).ifBlank { WebControlBridge.getCompactSiteMapSummary() }
                AlertDialog.Builder(this)
                    .setTitle("🗺️ Live Web UI Map & Shortcuts")
                    .setMessage(clean.take(2400))
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView) {
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        } catch (_: Exception) {}

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                pbLoading.progress = newProgress
                pbLoading.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    tvTitle.text = title.take(36)
                    WebControlBridge.updatePageMeta(view?.url, title)
                }
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString().orEmpty()
                if (u.startsWith("https://") || u.startsWith("http://")) return false
                if (u.startsWith("tel:") || u.startsWith("mailto:") || u.startsWith("whatsapp:")) {
                    openExternally(u)
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pbLoading.visibility = View.GONE
                if (!url.isNullOrBlank()) {
                    currentUrl = url
                    etUrl.setText(url)
                }
                val pageTitle = view?.title?.take(36).orEmpty()
                if (pageTitle.isNotBlank()) tvTitle.text = pageTitle
                WebControlBridge.updatePageMeta(url, pageTitle)
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    pbLoading.visibility = View.GONE
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // Prevent low-RAM ARM32 WebView renderer crash from killing the app
                Toast.makeText(this@WebHubActivity, "WebView মেমোরি রিফ্রেশ হচ্ছে…", Toast.LENGTH_SHORT).show()
                try {
                    val parent = view?.parent as? ViewGroup
                    val idx = parent?.indexOfChild(view) ?: -1
                    val lp = view?.layoutParams
                    if (view != null) {
                        WebControlBridge.detach(view)
                        parent?.removeView(view)
                        view.destroy()
                    }
                    if (parent != null && lp != null && idx >= 0) {
                        val fresh = WebView(this@WebHubActivity)
                        webView = fresh
                        configureWebView(fresh)
                        WebControlBridge.attach(fresh)
                        parent.addView(fresh, idx, lp)
                        fresh.loadUrl(currentUrl)
                    }
                } catch (_: Exception) {
                    finish()
                }
                return true
            }
        }

        wv.setDownloadListener { url, _, _, _, _ ->
            val msg = FileManagerHelper.downloadFile(this, url)
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun buildShortcutStrip() {
        val strip = findViewById<LinearLayout>(R.id.llWebShortcuts)
        strip.removeAllViews()
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        for (sc in WebControlBridge.SITE_SHORTCUTS) {
            val btn = Button(this).apply {
                text = sc.label
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.parseColor("#E2E8F0"))
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minWidth = 0
                minimumWidth = 0
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.parseColor("#111B33"))
                    setStroke(dp(1), Color.parseColor("#253659"))
                }
                setOnClickListener {
                    tvTitle.text = sc.label
                    safeLoadUrl(sc.homeUrl)
                }
            }
            strip.addView(btn, LinearLayout.LayoutParams(-2, dp(32)).apply { marginEnd = dp(6) })
        }
    }

    private fun navigateFromInput(rawInput: String) {
        val q = rawInput.trim()
        if (q.isEmpty()) return
        val shortcut = WebControlBridge.resolveShortcutUrl(q)
        val target = when {
            shortcut != null -> shortcut
            q.startsWith("http://") || q.startsWith("https://") -> q
            q.contains(".") && !q.contains(" ") -> "https://$q"
            else -> "https://www.google.com/search?q=${URLEncoder.encode(q, "UTF-8")}"
        }
        safeLoadUrl(target)
    }

    private fun safeLoadUrl(url: String) {
        currentUrl = url
        etUrl.setText(url)
        try {
            webView?.loadUrl(url)
        } catch (_: Exception) {
            openExternally(url)
        }
    }

    private fun openExternally(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {}
    }

    private fun extractPageTextAndSend(translateOnly: Boolean) {
        val js = "(function(){var t=document.title||''; var b=(document.body&&document.body.innerText||'').replace(/\\s+/g,' ').slice(0,2600); return t+' | '+location.href+'\\n'+b;})()"
        webView?.evaluateJavascript(js) { raw ->
            val text = decodeJsString(raw)
            if (text.length < 15) {
                Toast.makeText(this, "পড়ার মতো লেখা পাওয়া যায়নি।", Toast.LENGTH_SHORT).show()
            } else {
                val extraKey = if (translateOnly) "WEB_PAGE_TRANSLATE_TEXT" else "WEB_PAGE_SUMMARY_TEXT"
                startActivity(Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(extraKey, text)
                })
                finish()
            }
        }
    }

    private fun decodeJsString(raw: String?): String =
        raw?.trim()?.removePrefix("\"")?.removeSuffix("\"")
            ?.replace("\\n", "\n")?.replace("\\\"", "\"")?.replace("\\\\", "\\").orEmpty()

    override fun onDestroy() {
        webView?.let { wv ->
            WebControlBridge.detach(wv)
            try {
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            } catch (_: Exception) {}
        }
        webView = null
        super.onDestroy()
    }
}
