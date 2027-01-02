package com.khademul.voiceagent.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ostad v11.5 — HoloVoiceHud: deepx-জারভিস রেফারেন্সের মতো Iron-Man/Stark-স্টাইল
 * সিমূস্বচ্ছ হলোগ্রাফিক ভয়েস HUD (hardware WebView overlay)।
 *
 * - chamfered neon-cyan glass কার্ড, scanline, সুইপিং scan-beam, ঘূর্ণায়মান arc-ring
 * - লাইভ ওয়েভফর্ম বার (মাইক লেভেল + স্পিকিং পালস), স্টেট-রিবন, ব্যাজ (ASR/TTS ইঞ্জিন)
 * - সব অ্যাকশন JS-ব্রিজ দিয়ে Android সার্ভিসে ফেরত যায় (listen/stop/translate/model)
 * - WebView init ব্যর্থ হলে সার্ভিস নেটিভ গ্লাস প্যানেলে ফেলে (fallback, ক্র্যাশ নেই)
 */
class HoloVoiceHud(
    private val service: Service,
    private val bridgeListener: BridgeListener,
) {
    interface BridgeListener {
        fun onHudAction(action: String, payload: String)
    }

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    /** v11.6 — শুধু আসল সংযুক্ত (attached) হলেই true; আগের async বাগে show() true দিয়েও HUD অদৃশ্য থাকত। */
    @Volatile private var added = false
    private var lastMicPushMs = 0L

    private val view: View? get() = webView

    @SuppressLint("SetJavaScriptEnabled")
    fun show(): Boolean {
        // v11.6 — আগের সংযোগ টিকে আছে কি না যাচাই: WebView অবজেক্ট বেঁচে থাকলেও
        // উইন্ডো সংযোগ ভেঙে গেলে (MIUI ব্যাকগ্রাউন্ড-পপআপ ব্লক ইত্যাদি) পুনরায় সংযোগ দরকার।
        if (webView != null && added) return true
        val wv = webView ?: try {
            createWebView()
        } catch (_: Throwable) {
            webView = null
            return false
        }
        webView = wv
        return attach(wv)
    }

    /** v11.6 — HUD আসলেই স্ক্রিনে সংযুক্ত আছে কি না। */
    fun isActuallyAttached(): Boolean = webView != null && added

    private fun createWebView(): WebView {
        val dm = service.resources.displayMetrics
        val d = dm.density
        return WebView(service).apply {
            setBackgroundColor(Color.TRANSPARENT)
            // v11.6 — LAYER_TYPE_HARDWARE স্বচ্চ WebView-কে অনেক ডিভাইসে অদৃশ্য করে দেয়;
            // উইন্ডো নিজেই hardware-accelerated, তাই ভিউ-লেভেল হার্ডওয়্যার লেয়ার নেই।
            setLayerType(View.LAYER_TYPE_NONE, null)
            isVerticalScrollBarEnabled = false
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                blockNetworkLoads = true
                allowFileAccess = false
                allowContentAccess = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                textZoom = 100
            }
            addJavascriptInterface(Bridge(), "OstadHud")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = true
            }
            loadDataWithBaseURL(null, buildHtml((dm.widthPixels / d).toInt().coerceAtLeast(240)), "text/html", "utf-8", null)
        }
    }

    /** v11.6 — সিঙ্ক্রোনাস সংযোগ: মেইন থ্রেডে থাকলে এখনই addView, সফল হলেই true ফেরত। */
    private fun attach(wv: WebView): Boolean {
        val dm = service.resources.displayMetrics
        val d = dm.density
        val params = WindowManager.LayoutParams(
            minOf(dm.widthPixels - (24 * d).toInt(), (430 * d).toInt()),
            minOf((dm.heightPixels * 0.62f).toInt(), (480 * d).toInt()),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (18 * d).toInt()
        }
        return if (Looper.myLooper() == mainHandler.looper) {
            attachNow(wv, params)
        } else {
            // বিরল নন-মেইন কল: সিঙ্ক্রোনাস ফল সহ অপেক্ষা (সর্বোচ্চ ১ সেকেন্ড)।
            val latch = java.util.concurrent.CountDownLatch(1)
            var ok = false
            mainHandler.post {
                ok = attachNow(wv, params)
                latch.countDown()
            }
            try { latch.await(1, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) {}
            ok
        }
    }

    private fun attachNow(wv: WebView, params: WindowManager.LayoutParams): Boolean {
        return try {
            wm.addView(wv, params)
            added = true
            true
        } catch (_: Throwable) {
            added = false
            false
        }
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    fun hide() {
        val run = Runnable {
            try { webView?.let { wm.removeView(it) } } catch (_: Throwable) {}
            added = false
        }
        if (Looper.myLooper() == mainHandler.looper) run.run() else mainHandler.post(run)
    }

    fun release() {
        hide()
        val run = Runnable {
            try { webView?.destroy() } catch (_: Throwable) {}
            webView = null
            added = false
        }
        if (Looper.myLooper() == mainHandler.looper) run.run() else mainHandler.post(run)
    }

    val isShowing: Boolean get() = added

    // ───────────────────────── Android → JS state ─────────────────────────

    fun pushState(
        status: String? = null,
        heard: String? = null,
        answer: String? = null,
        asrBadge: String? = null,
        ttsBadge: String? = null,
        ttsBadgeColor: String? = null,
        micLevel: Float? = null,
        speaking: Boolean? = null,
        confirmVisible: Boolean? = null,
        confirmReason: String? = null,
        asrDownloadVisible: Boolean? = null,
        asrProgress: Int? = null,
        ttsDownloadVisible: Boolean? = null,
        ttsProgress: Int? = null,
        translateOn: Boolean? = null,
    ) {
        val wv = webView ?: return
        val obj = JSONObject()
        fun putStr(key: String, v: String?) { if (v != null) obj.put(key, v) }
        putStr("status", status); putStr("heard", heard); putStr("answer", answer)
        putStr("asrBadge", asrBadge); putStr("ttsBadge", ttsBadge); putStr("ttsBadgeColor", ttsBadgeColor)
        if (micLevel != null) obj.put("micLevel", micLevel.toDouble().coerceIn(0.0, 1.0))
        if (speaking != null) obj.put("speaking", speaking)
        if (confirmVisible != null) obj.put("confirmVisible", confirmVisible)
        putStr("confirmReason", confirmReason)
        if (asrDownloadVisible != null) obj.put("asrDownloadVisible", asrDownloadVisible)
        if (asrProgress != null) obj.put("asrProgress", asrProgress)
        if (ttsDownloadVisible != null) obj.put("ttsDownloadVisible", ttsDownloadVisible)
        if (ttsProgress != null) obj.put("ttsProgress", ttsProgress)
        if (translateOn != null) obj.put("translateOn", translateOn)
        val json = obj.toString()
        mainHandler.post {
            try { wv.evaluateJavascript("window.hudApi && window.hudApi.set($json)", null) } catch (_: Throwable) {}
        }
    }

    fun pushMicLevel(level: Float) {
        val now = System.currentTimeMillis()
        if (now - lastMicPushMs < 90) return
        lastMicPushMs = now
        pushState(micLevel = level)
    }

    // ───────────────────────── JS → Android ─────────────────────────

    private inner class Bridge {
        @JavascriptInterface fun listen() { bridgeListener.onHudAction("listen", "") }
        @JavascriptInterface fun stop() { bridgeListener.onHudAction("stop", "") }
        @JavascriptInterface fun translate() { bridgeListener.onHudAction("translate", "") }
        @JavascriptInterface fun screenTranslate() { bridgeListener.onHudAction("screenTranslate", "") }
        @JavascriptInterface fun chip(cmd: String) { bridgeListener.onHudAction("chip", cmd.orEmpty()) }
        @JavascriptInterface fun downloadAsr() { bridgeListener.onHudAction("downloadAsr", "") }
        @JavascriptInterface fun downloadTts() { bridgeListener.onHudAction("downloadTts", "") }
        @JavascriptInterface fun confirm() { bridgeListener.onHudAction("confirm", "") }
        @JavascriptInterface fun close() { bridgeListener.onHudAction("close", "") }
    }

    // ───────────────────────── HTML (deepx Stark-স্টাইল) ─────────────────────────

    private fun buildHtml(cssWidthPx: Int): String = """
<!DOCTYPE html>
<html lang="bn">
<head>
<meta charset="UTF-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no"/>
<style>
  :root {
    --cyan: #00F0FF;
    --cyan-dim: rgba(0, 240, 255, 0.24);
    --amber: #FFB020;
    --red: #FF3B5C;
    --green: #34F5A3;
    --glass: rgba(3, 16, 28, 0.50);
    --glass-strong: rgba(4, 22, 38, 0.72);
    --text: #E8FFFF;
  }
  * { box-sizing: border-box; user-select: none; -webkit-tap-highlight-color: transparent; }
  html, body { margin:0; padding:0; width:100%; height:100%; background: transparent !important;
    overflow: hidden; font-family: 'sans-serif', 'Noto Sans Bengali', sans-serif; color: var(--text); }
  #shell {
    position: absolute; inset: 0;
    background: var(--glass);
    backdrop-filter: blur(9px); -webkit-backdrop-filter: blur(9px);
    border: 1px solid rgba(0, 240, 255, 0.58);
    clip-path: polygon(0 16px, 16px 0, calc(100% - 22px) 0, 100% 22px, 100% calc(100% - 16px), calc(100% - 16px) 100%, 16px 100%, 0 calc(100% - 16px));
    box-shadow: 0 0 26px rgba(0, 240, 255, 0.22), inset 0 0 22px rgba(0, 240, 255, 0.10);
    display: flex; flex-direction: column; overflow: hidden;
  }
  #shell::before { content:""; position:absolute; inset:0; z-index:2; pointer-events:none;
    background: repeating-linear-gradient(to bottom, rgba(0,240,255,0.03) 0px, rgba(0,240,255,0.03) 1px, transparent 2px, transparent 4px); }
  .scan-beam { position:absolute; left:0; right:0; height:2px; z-index:3; pointer-events:none; opacity:0.42;
    background: linear-gradient(90deg, transparent, var(--cyan), transparent); box-shadow: 0 0 12px var(--cyan);
    animation: sweep 5.2s linear infinite; }
  @keyframes sweep { 0% { top: 0%; } 100% { top: 100%; } }

  .hdr { display:flex; align-items:center; justify-content:space-between; z-index:5;
    padding: 8px 12px 7px; border-bottom: 1px solid var(--cyan-dim);
    background: linear-gradient(90deg, rgba(0,240,255,0.14), transparent 72%); }
  .code-tag { font-family: monospace; font-size: 9.5px; color: var(--amber); letter-spacing: 1.4px;
    text-shadow: 0 0 8px rgba(255,158,0,0.7); }
  .title { font-size: 13.5px; font-weight: 800; color: #FFF; letter-spacing: 0.8px;
    text-shadow: 0 0 12px var(--cyan); margin-top: 1px; }
  .hbtn { background: rgba(0,240,255,0.10); border: 1px solid rgba(0,240,255,0.55); color: var(--cyan);
    font-family: monospace; font-size: 10.5px; padding: 5px 9px; cursor: pointer;
    clip-path: polygon(6px 0, 100% 0, 100% calc(100% - 6px), calc(100% - 6px) 100%, 0 100%, 0 6px);
    text-shadow: 0 0 6px var(--cyan); }
  .hbtn.amber { border-color: var(--amber); color: var(--amber); text-shadow: 0 0 6px var(--amber); }
  .hbtn.red { border-color: var(--red); color: var(--red); text-shadow: 0 0 6px var(--red); }
  .hbtn:active { background: rgba(0,240,255,0.34); color: #FFF; }

  .hero { display:flex; align-items:center; justify-content:space-between; padding: 7px 12px;
    border-bottom: 1px dashed rgba(0,240,255,0.22); z-index:5; }
  .status-text { font-size: 12.5px; font-weight: 700; color: var(--cyan);
    text-shadow: 0 0 10px rgba(0,240,255,0.8); line-height: 1.3; }
  .ringwrap { display:flex; align-items:center; gap:8px; }
  .arc-ring { width: 30px; height: 30px; border: 2px dashed var(--cyan); border-radius: 50%;
    box-shadow: 0 0 12px var(--cyan), inset 0 0 8px var(--cyan);
    animation: spin 9s linear infinite; position: relative; flex: 0 0 auto; }
  .arc-ring::after { content:""; position:absolute; inset:6px; border: 1.5px solid var(--amber); border-radius: 50%; }
  .arc-ring.busy { animation-duration: 2.2s; border-color: var(--green); }
  @keyframes spin { 100% { transform: rotate(360deg); } }

  .wave { display:flex; align-items:flex-end; gap:2px; height: 26px; z-index:5; }
  .wave .bar { width: 3px; background: linear-gradient(180deg, var(--cyan), rgba(0,240,255,0.25));
    border-radius: 2px; height: 3px; transition: height 90ms linear;
    box-shadow: 0 0 6px rgba(0,240,255,0.65); }

  .zone { padding: 7px 12px 0; z-index:5; display:flex; flex-direction:column; gap:6px; overflow:hidden; flex:1; }
  .card { background: rgba(0,240,255,0.07); border: 1px solid rgba(0,240,255,0.26);
    border-left: 3px solid var(--cyan); padding: 6px 9px; overflow: hidden; }
  .card.amber { border-left-color: var(--amber); }
  .card .lbl { font-family: monospace; font-size: 9px; letter-spacing: 1.1px; color: var(--amber);
    text-shadow: 0 0 6px rgba(255,158,0,0.6); margin-bottom: 2px; }
  .card .val { font-size: 13px; line-height: 1.4; color: #DFF9FF; word-wrap: break-word; }
  #heard .val { font-size: 14.5px; font-weight: 700; color: #FFF; text-shadow: 0 0 8px rgba(0,240,255,0.5); }
  #answerBox { flex: 1; min-height: 64px; max-height: 150px; overflow-y: auto; }
  #answerBox .val { font-size: 12.5px; }

  .badges { display:flex; flex-wrap: wrap; gap: 5px; padding: 6px 12px 0; z-index:5; }
  .badge { font-family: monospace; font-size: 9.5px; letter-spacing: 0.5px; padding: 3px 7px;
    background: rgba(0,240,255,0.09); border: 1px solid rgba(0,240,255,0.4); color: #BFF7FF; }
  .badge.warn { border-color: var(--amber); color: var(--amber); }
  .badge.ok { border-color: var(--green); color: var(--green); }

  .chips { display:flex; gap:5px; padding: 7px 12px 0; overflow-x:auto; z-index:5; }
  .chip { font-size: 11px; color: #CFE9FF; background: rgba(0,240,255,0.08);
    border: 1px solid rgba(0,240,255,0.35); padding: 5px 9px; white-space: nowrap; cursor: pointer;
    clip-path: polygon(5px 0, 100% 0, 100% calc(100% - 5px), calc(100% - 5px) 100%, 0 100%, 0 5px); }
  .chip:active { background: rgba(0,240,255,0.28); color:#FFF; }

  .dlrow { display:flex; gap:6px; padding: 7px 12px 0; z-index:5; }
  .dlbtn { flex:1; text-align:center; font-family: monospace; font-size: 10.5px; padding: 6px 8px;
    background: rgba(255,158,0,0.10); border: 1px dashed var(--amber); color: var(--amber); cursor: pointer; }
  .dlbtn.hidden { display: none; }

  .confirmbar { display:none; margin: 7px 12px 0; padding: 8px 10px; z-index:5;
    background: rgba(52,245,163,0.10); border: 1px solid var(--green); align-items:center; gap:8px; }
  .confirmbar.show { display:flex; }
  .confirmbar .why { flex:1; font-size: 11px; color: #D9FFEC; line-height: 1.35; }

  .ftr { display:flex; gap:6px; padding: 8px 12px 10px; z-index:6;
    border-top: 1px solid var(--cyan-dim); background: var(--glass-strong); margin-top: 7px; }
  .fbtn { flex:1; text-align:center; font-size: 11.5px; font-weight: 700; padding: 9px 4px; cursor: pointer;
    background: rgba(0,240,255,0.12); border: 1px solid rgba(0,240,255,0.55); color: var(--cyan);
    clip-path: polygon(7px 0, 100% 0, 100% calc(100% - 7px), calc(100% - 7px) 100%, 0 100%, 0 7px);
    text-shadow: 0 0 6px var(--cyan); }
  .fbtn.stop { border-color: var(--red); color: var(--red); text-shadow: 0 0 6px var(--red); background: rgba(255,59,92,0.10); }
  .fbtn.trans { border-color: var(--amber); color: var(--amber); text-shadow: 0 0 6px var(--amber); background: rgba(255,158,0,0.10); }
  .fbtn:active { background: rgba(0,240,255,0.32); color:#FFF; }
</style>
</head>
<body>
<div id="shell">
  <div class="scan-beam"></div>
  <div class="hdr">
    <div>
      <div class="code-tag">SYS.OSTAD // HOLO-VOICE v11.6</div>
      <div class="title">ওস্তাদ হ্যান্ডস-ফ্রি HUD</div>
    </div>
    <div style="display:flex; gap:6px;">
      <button class="hbtn amber" onclick="OstadHud.screenTranslate()">👁 অনুবাদ</button>
      <button class="hbtn red" onclick="OstadHud.close()">✕</button>
    </div>
  </div>

  <div class="hero">
    <div style="display:flex; align-items:center; gap:9px; flex:1; min-width:0;">
      <div class="arc-ring" id="ring"></div>
      <div class="status-text" id="status">🎙 শুনছি… বলুন</div>
    </div>
    <div class="wave" id="wave"></div>
  </div>

  <div class="zone">
    <div class="card" id="heard">
      <div class="lbl">🎙 আপনি বললেন</div>
      <div class="val" id="heardVal">—</div>
    </div>
    <div class="card amber" id="answerBox">
      <div class="lbl">✦ ওস্তাদের উত্তর</div>
      <div class="val" id="answerVal">ব্রাউজার, অ্যাপ, কল, সেটিংস — সব বলা যাবে। যেমন: "facebook খোলো" বা "রিমাইন্ডার দাও…"</div>
    </div>
  </div>

  <div class="badges">
    <span class="badge" id="asrBadge">☁ ASR চেক হচ্ছে…</span>
    <span class="badge" id="ttsBadge">🔊 ভয়েস চেক হচ্ছে…</span>
  </div>

  <div class="chips">
    <div class="chip" onclick="OstadHud.chip('স্ক্রিনে কী আছে বলো')">👁 স্ক্রিন বুঝিয়ে দাও</div>
    <div class="chip" onclick="OstadHud.chip('আজকের ব্রিফিং দাও')">☀️ ব্রিফিং</div>
    <div class="chip" onclick="OstadHud.chip('notification পড়ে শোনাও')">🔔 নোটিফিকেশন</div>
  </div>

  <div class="dlrow">
    <div class="dlbtn hidden" id="dlAsr" onclick="OstadHud.downloadAsr()">⬇ ASR মডেল</div>
    <div class="dlbtn hidden" id="dlTts" onclick="OstadHud.downloadTts()">⬇ নিউরাল ভয়েস মডেল</div>
  </div>

  <div class="confirmbar" id="confirmBar">
    <div class="why" id="confirmWhy"></div>
    <button class="hbtn" style="border-color:var(--green); color:var(--green);" onclick="OstadHud.confirm()">✅ হ্যাঁ</button>
  </div>

  <div class="ftr">
    <div class="fbtn" onclick="OstadHud.listen()">🎙 শুনুন</div>
    <div class="fbtn stop" onclick="OstadHud.stop()">⏹ স্টপ</div>
    <div class="fbtn trans" id="btnTrans" onclick="OstadHud.translate()">🌐 BN⇄EN</div>
  </div>
</div>
<script>
  var bars = [];
  var waveEl = document.getElementById('wave');
  for (var i = 0; i < 9; i++) { var b = document.createElement('div'); b.className = 'bar'; waveEl.appendChild(b); bars.push(b); }
  window.hudApi = {
    set: function(s) {
      try {
        if (s.status !== undefined && s.status !== null) document.getElementById('status').textContent = s.status;
        if (s.heard !== undefined && s.heard !== null && s.heard.length > 0) document.getElementById('heardVal').textContent = s.heard;
        if (s.answer !== undefined && s.answer !== null && s.answer.length > 0) {
          var av = document.getElementById('answerVal');
          av.textContent = s.answer;
          document.getElementById('answerBox').scrollTop = document.getElementById('answerBox').scrollHeight;
        }
        if (s.micLevel !== undefined && s.micLevel !== null) {
          for (var i = 0; i < bars.length; i++) {
            var f = 0.25 + Math.abs(Math.sin(i * 1.7 + Date.now() / 160)) * s.micLevel;
            bars[i].style.height = Math.max(3, Math.min(26, f * 26)) + 'px';
          }
        }
        if (s.speaking !== undefined && s.speaking !== null) {
          document.getElementById('ring').className = s.speaking ? 'arc-ring busy' : 'arc-ring';
        }
        if (s.asrBadge) document.getElementById('asrBadge').textContent = s.asrBadge;
        if (s.ttsBadge) {
          var tb = document.getElementById('ttsBadge');
          tb.textContent = s.ttsBadge;
          tb.className = 'badge ' + (s.ttsBadgeColor || '');
        }
        if (s.asrDownloadVisible !== undefined && s.asrDownloadVisible !== null) {
          document.getElementById('dlAsr').className = 'dlbtn' + (s.asrDownloadVisible ? '' : ' hidden');
        }
        if (s.asrProgress !== undefined && s.asrProgress !== null && s.asrProgress < 100) {
          document.getElementById('dlAsr').textContent = '⬇ ASR ' + s.asrProgress + '%';
        }
        if (s.ttsDownloadVisible !== undefined && s.ttsDownloadVisible !== null) {
          document.getElementById('dlTts').className = 'dlbtn' + (s.ttsDownloadVisible ? '' : ' hidden');
        }
        if (s.ttsProgress !== undefined && s.ttsProgress !== null && s.ttsProgress < 100) {
          document.getElementById('dlTts').textContent = '⬇ নিউরাল ভয়েস ' + s.ttsProgress + '%';
        }
        if (s.confirmVisible !== undefined && s.confirmVisible !== null) {
          document.getElementById('confirmBar').className = 'confirmbar' + (s.confirmVisible ? ' show' : '');
        }
        if (s.confirmReason) document.getElementById('confirmWhy').textContent = s.confirmReason;
        if (s.translateOn !== undefined && s.translateOn !== null) {
          document.getElementById('btnTrans').textContent = s.translateOn ? '🌐 লুপ: চালু' : '🌐 BN⇄EN';
        }
      } catch (e) {}
    }
  };
</script>
</body>
</html>"""
}