package com.ishu.unkisbrowser

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.*
import android.text.TextUtils
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Shared leak-free WebView & state host: stays alive in background (Recents intact), dies instantly when removed from Recents
object UnkisEngine {

    interface HostCallback {
        fun onMediaPlayingChanged(playing: Boolean)
        fun onShowFullscreen(view: View?, callback: WebChromeClient.CustomViewCallback?)
        fun onHideFullscreen()
        fun getOrientation(): Int
        fun getDisplayMetrics(): android.util.DisplayMetrics
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var contextWrapper: MutableContextWrapper? = null

    var webView: BackgroundWebView? = null
        private set

    @Volatile
    var host: HostCallback? = null
        private set

    val hasHost: Boolean
        get() = host != null

    @Volatile
    var isVideoPlaying: Boolean = false
        private set

    @Volatile
    var isAppInForeground: Boolean = false
        private set

    @Volatile
    var isShuttingDown: Boolean = false
        private set

    private var isStateLoaded = false
    private var lastSavedStateKey = ""
    private var defaultMobileUa = ""
    private var desktopUa = ""

    val tabUrls = arrayOf("", "", "")
    val tabNames = arrayOf("Empty Tab", "Empty Tab", "Empty Tab")
    val desktopMode = booleanArrayOf(false, false, false)
    var activeTab = 0

    private val emptyBytes = ByteArray(0)
    private val emptyJsonBytes = "{}".toByteArray(Charsets.UTF_8)
    private val emptyVastBytes = "<VAST version=\"3.0\"></VAST>".toByteArray(Charsets.UTF_8)

    // Fast-path video CDN, thumbnail, font & login hosts so stream chunks bypass keyword scanning completely
    private val fastAllowHosts = hashSetOf(
        "googlevideo.com", "ggpht.com", "ytimg.com", "gstatic.com",
        "fonts.googleapis.com", "fonts.gstatic.com", "accounts.google.com", "lh3.googleusercontent.com"
    )

    private val adHosts = hashSetOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google.com", "pagead2.googlesyndication.com", "ads.youtube.com",
        "tpc.googlesyndication.com", "ade.googlesyndication.com", "fundingchoicesmessages.google.com",
        "googleads.g.doubleclick.net", "securepubads.g.doubleclick.net", "pubads.g.doubleclick.net",
        "static.doubleclick.net", "cm.g.doubleclick.net", "stats.g.doubleclick.net",
        "ad.doubleclick.net", "fls.doubleclick.net", "imasdk.googleapis.com",
        "2mdn.net", "s0.2mdn.net", "s1.2mdn.net", "innovid.com", "fwmrm.net",
        "app-measurement.com", "adobedtm.com", "assets.adobedtm.com", "segment.io",
        "api.segment.io", "adnxs.com", "advertising.com", "taboola.com", "outbrain.com",
        "mgid.com", "scorecardresearch.com", "zedo.com", "popads.net", "popcash.net",
        "propellerads.com", "exoclick.com", "exosrv.com", "adsterra.com",
        "highperformanceformat.com", "profitabledisplaynetwork.com", "topcreativeformat.com",
        "juicyads.com", "trafficjunky.net", "hilltopads.net", "admaven.com", "clickadu.com",
        "monetag.com", "richads.com", "revcontent.com", "criteo.com", "criteo.net",
        "pubmatic.com", "rubiconproject.com", "openx.net", "casalemedia.com", "indexww.com",
        "adsafeprotected.com", "moatads.com", "amazon-adsystem.com", "aax.amazon-adsystem.com",
        "media.net", "bidswitch.net", "smartadserver.com", "yieldmo.com", "sharethrough.com",
        "33across.com", "unityads.unity3d.com", "applovin.com", "vungle.com", "chartboost.com",
        "inmobi.com", "ironsrc.com", "supersonicads.com", "tapjoy.com", "adcolony.com",
        "facebook.net", "connect.facebook.net", "an.facebook.com", "ads-twitter.com",
        "analytics.google.com", "google-analytics.com", "googletagmanager.com",
        "analytics.tiktok.com", "ads.tiktok.com", "bat.bing.com", "hotjar.com",
        "mixpanel.com", "appsflyer.com", "adjust.com", "branch.io", "quantserve.com",
        "omtrdc.net", "sc.omtrdc.net", "demdex.net", "everesttech.net", "adroll.com",
        "teads.tv", "spotxchange.com", "triplelift.com", "gumgum.com", "sovrn.com",
        "lijit.com", "shareaholic.com", "addthis.com", "clarity.ms", "onesignal.com",
        "pushwoosh.com", "onclickads.net", "onclkds.com", "syndication.realsrv.com",
        "realsrv.com", "syndication.exdynsrv.com", "exdynsrv.com", "a.magsrv.com",
        "magsrv.com", "creative.xlivrdr.com", "plugrush.com", "trafficfactory.biz",
        "tsyndicate.com", "ad-delivery.net", "adform.net", "serving-sys.com",
        "flashtalking.com", "doubleverify.com", "adsrvr.org", "rlcdn.com", "agkn.com",
        "bluekai.com", "krxd.net", "exelator.com", "mathtag.com", "turn.com", "simpli.fi",
        "stackadapt.com", "zemanta.com", "nativo.com", "dianomi.com", "colombiaonline.com",
        "clmbtech.com", "adgebra.co.in", "timesinternet.in"
    )

    // Tight ad-endpoint keywords (removed &oad=, adformat=, ad_type=, /ptracking that stall video playback)
    private val adUrlKeywords = arrayOf(
        "/pagead/", "/api/stats/ads", "/get_midroll_info", "/youtubei/v1/player/ad_break",
        "/adserver/", "/adclick", "popunder", "banner_ad", "/vast.xml", "/vmap.xml",
        "/vast?", "/vmap?", "/ima3.js", "/ad_break", "/ad-break", "/addecision",
        "/ad_decision", "/ad_pod", "/ssai/beacon", "/adbeacon", "/ad_tracking"
    )

    private val jsonAdKeywords = arrayOf(
        "ad_break", "ad-break", "addecision", "ad_decision", "get_midroll_info", "ad_pod"
    )

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!isStateLoaded) {
            loadSavedState(ctx)
            isStateLoaded = true
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun attachHost(activity: MainActivity, callback: HostCallback): Boolean {
        init(activity)
        isShuttingDown = false
        host = callback

        val existing = webView
        if (existing != null) {
            contextWrapper?.baseContext = activity
            (existing.parent as? ViewGroup)?.removeView(existing)
            existing.allowBackgroundPlay = isVideoPlaying || MediaPlaybackService.isRunning
            val curUrl = existing.url
            return tabUrls[activeTab].isNotEmpty() && !curUrl.isNullOrBlank() && curUrl != "about:blank"
        }

        val wrapper = MutableContextWrapper(activity)
        contextWrapper = wrapper
        val am = activity.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

        val created = BackgroundWebView(wrapper).apply {
            setBackgroundColor(Color.parseColor("#0D0D0F"))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            allowBackgroundPlay = false
            addJavascriptInterface(MediaBridge(), "UnkisMedia")

            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            defaultMobileUa = settings.userAgentString
                .replace("; wv", "")
                .replace(Regex("\\s+Version/[\\d.]+"), "")
            desktopUa = buildDesktopUa(defaultMobileUa)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                setSupportMultipleWindows(false)
                setNeedInitialFocus(false)
                @Suppress("DEPRECATION")
                setGeolocationEnabled(false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !am.isLowRamDevice) {
                    offscreenPreRaster = true
                }
                userAgentString = defaultMobileUa
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase() ?: return false
                    if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "blob" || scheme == "data") {
                        return false
                    }
                    if (scheme == "intent") {
                        try {
                            val parsed = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                            val fallback = parsed.getStringExtra("browser_fallback_url")
                            if (fallback != null && (fallback.startsWith("https://") || fallback.startsWith("http://"))) {
                                view?.loadUrl(fallback)
                            }
                        } catch (_: Exception) {}
                    }
                    return true
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    val scheme = uri.scheme?.lowercase() ?: return null
                    if (scheme != "http" && scheme != "https") return null
                    val reqHost = uri.host?.lowercase()?.trimEnd('.') ?: return null

                    // 1. Instant pass-through for video streams, thumbnails & logins
                    if (matchesDomainSet(reqHost, fastAllowHosts)) return null

                    // 2. Fast-fail ad SDKs (404 triggers immediate onerror fallback) & drop trackers (204)
                    if (matchesDomainSet(reqHost, adHosts)) {
                        val path = uri.path?.lowercase().orEmpty()
                        val isScriptSdk = reqHost == "imasdk.googleapis.com" ||
                            path.endsWith(".js") ||
                            path.contains("/ima3")
                        return if (isScriptSdk) {
                            buildBlockedResponse(request, "application/javascript", 404, "Not Found", emptyBytes)
                        } else {
                            buildBlockedResponse(request, "text/plain", 204, "No Content", emptyBytes)
                        }
                    }

                    // 3. Narrow ad-endpoint keyword filter (never touches protected video streams)
                    if (!request.isForMainFrame) {
                        val fullUrl = uri.toString().lowercase()
                        if (isProtectedStreamUrl(fullUrl)) return null
                        for (kw in adUrlKeywords) {
                            if (fullUrl.contains(kw)) {
                                return when {
                                    kw.contains("vast") || kw.contains("vmap") ->
                                        buildBlockedResponse(request, "application/xml", 200, "OK", emptyVastBytes)
                                    jsonAdKeywords.any { fullUrl.contains(it) } ->
                                        buildBlockedResponse(request, "application/json", 200, "OK", emptyJsonBytes)
                                    kw.endsWith(".js") || kw.contains("ima3") ->
                                        buildBlockedResponse(request, "application/javascript", 404, "Not Found", emptyBytes)
                                    else ->
                                        buildBlockedResponse(request, "text/plain", 204, "No Content", emptyBytes)
                                }
                            }
                        }
                    }
                    return null
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    injectAdBlockerAndBackgroundPlay(view, desktopMode[activeTab])
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    super.onPageCommitVisible(view, url)
                    injectAdBlockerAndBackgroundPlay(view, desktopMode[activeTab])
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    injectAdBlockerAndBackgroundPlay(view, desktopMode[activeTab])
                    if (view != null && view.visibility == View.VISIBLE && url != null && url != "about:blank" && url == view.url) {
                        tabUrls[activeTab] = url
                        val hostName = Uri.parse(url).host?.removePrefix("m.")?.removePrefix("www.")
                            ?.substringBefore(".")?.replaceFirstChar { it.uppercase() } ?: "Web"
                        if (tabNames[activeTab] == "Empty Tab" || tabNames[activeTab] == "Loading...") {
                            tabNames[activeTab] = hostName
                        }
                        saveState()
                    }
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest?) {
                    request ?: return
                    val protectedMedia = request.resources.filter {
                        it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                    }.toTypedArray()
                    mainHandler.post {
                        try {
                            if (protectedMedia.isNotEmpty()) {
                                request.grant(protectedMedia)
                            } else {
                                request.deny()
                            }
                        } catch (_: Exception) {}
                    }
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    super.onReceivedTitle(view, title)
                    val curUrl = view?.url ?: return
                    if (curUrl == "about:blank" || !curUrl.startsWith("http")) return
                    if (!title.isNullOrBlank() && !title.startsWith("http")) {
                        val clean = title.replace(" - YouTube", "").trim()
                        if (clean.isNotEmpty()) {
                            tabNames[activeTab] = clean.take(18)
                        }
                    }
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    val h = host
                    if (h != null) {
                        h.onShowFullscreen(view, callback)
                    } else {
                        callback?.onCustomViewHidden()
                    }
                }

                override fun onHideCustomView() {
                    host?.onHideFullscreen()
                }
            }
        }
        webView = created
        return false
    }

    private fun buildBlockedResponse(
        request: WebResourceRequest,
        mime: String,
        statusCode: Int,
        reason: String,
        bytes: ByteArray
    ): WebResourceResponse {
        val headers = HashMap<String, String>(3)
        val origin = request.requestHeaders?.get("Origin")
            ?: request.requestHeaders?.get("origin")
        if (!origin.isNullOrBlank()) {
            headers["Access-Control-Allow-Origin"] = origin
            headers["Access-Control-Allow-Credentials"] = "true"
        } else {
            headers["Access-Control-Allow-Origin"] = "*"
        }
        return WebResourceResponse(
            mime,
            "utf-8",
            statusCode,
            reason,
            headers,
            ByteArrayInputStream(bytes)
        )
    }

    fun detachHost(keepWebViewAlive: Boolean) {
        host = null
        val wv = webView
        if (!isShuttingDown && keepWebViewAlive && wv != null) {
            (wv.parent as? ViewGroup)?.removeView(wv)
            appContext?.let { contextWrapper?.baseContext = it }
            wv.allowBackgroundPlay = isVideoPlaying || MediaPlaybackService.isRunning
        } else {
            destroyWebViewNow()
        }
    }

    fun beginTaskShutdown() {
        isShuttingDown = true
        isVideoPlaying = false
        MediaPlaybackService.isCurrentlyPlaying = false
        mainHandler.removeCallbacksAndMessages(null)
        host?.onMediaPlayingChanged(false)
        destroyWebViewNow()
    }

    fun destroyWebViewNow() {
        val cleanup = {
            isVideoPlaying = false
            val wv = webView
            webView = null
            if (wv != null) {
                try {
                    wv.allowBackgroundPlay = false
                    wv.stopLoading()
                    wv.evaluateJavascript(
                        "(function(){ document.querySelectorAll('video,audio').forEach(v => { try { v.pause(); v.muted = true; } catch(e){} }); })();",
                        null
                    )
                    wv.onPause()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.destroy()
                } catch (_: Exception) {}
            }
            contextWrapper = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanup()
        } else {
            mainHandler.post { cleanup() }
        }
    }

    fun setAppInForeground(foreground: Boolean) {
        isAppInForeground = foreground
        val wv = webView ?: return
        mainHandler.post {
            try {
                if (foreground) {
                    wv.evaluateJavascript(
                        "window._unkisAppBg = false; if (window._unkisTickNow) window._unkisTickNow();",
                        null
                    )
                } else {
                    wv.evaluateJavascript("window._unkisAppBg = true;", null)
                }
            } catch (_: Exception) {}
        }
    }

    fun setPlayingFlag(playing: Boolean) {
        if (isShuttingDown && playing) return
        isVideoPlaying = playing
        webView?.allowBackgroundPlay = playing || MediaPlaybackService.isRunning
        mainHandler.post { host?.onMediaPlayingChanged(playing) }
    }

    fun pushMediaStateNow() {
        if (isShuttingDown) return
        val wv = webView ?: return
        mainHandler.post {
            if (isShuttingDown) return@post
            try {
                wv.evaluateJavascript("if (window._unkisPushMediaNow) window._unkisPushMediaNow();", null)
            } catch (_: Exception) {}
        }
    }

    fun onStoppedByService() {
        mainHandler.post {
            isVideoPlaying = false
            webView?.allowBackgroundPlay = false
            host?.onMediaPlayingChanged(false)
            val wv = webView
            if (wv != null) {
                try {
                    wv.evaluateJavascript(
                        "(function(){ document.querySelectorAll('video').forEach(v => { try { v.pause(); } catch(e){} }); window._unkisLastMediaKey = ''; window._unkisHasActiveVideo = false; window._unkisConfirmedYtKey = ''; })();",
                        null
                    )
                } catch (_: Exception) {}
            }
        }
    }

    fun togglePlayPause() {
        if (isShuttingDown) return
        mainHandler.post {
            val wv = webView ?: return@post
            try {
                wv.evaluateJavascript(
                    "(function(){ const vs = Array.from(document.querySelectorAll('video')); const v = vs.find(x => !x.paused) || vs.find(x => x.readyState >= 1) || vs[0]; if(v){ if(v.paused) v.play(); else v.pause(); } })();",
                    null
                )
            } catch (_: Exception) {}
        }
    }

    fun skipPrevious() {
        if (isShuttingDown) return
        mainHandler.post {
            val wv = webView ?: return@post
            if (wv.visibility != View.VISIBLE && hasHost) return@post
            val prevJs = """
                (function() {
                    const vs = Array.from(document.querySelectorAll('video'));
                    const v = vs.find(x => !x.paused) || vs[0];
                    if (v && v.currentTime > 4) {
                        v.currentTime = 0;
                        return 'RESTART';
                    }
                    const selectors = [
                        '.ytp-prev-button',
                        'button[aria-label*="Previous video" i]',
                        '.player-controls-middle button[aria-label*="Previous" i]',
                        '[data-testid*="prev" i]'
                    ];
                    for (let i = 0; i < selectors.length; i++) {
                        const b = document.querySelector(selectors[i]);
                        if (b && !b.disabled && b.getAttribute('aria-disabled') !== 'true') {
                            b.click();
                            return 'CLICKED';
                        }
                    }
                    return 'BACK';
                })();
            """.trimIndent()
            try {
                wv.evaluateJavascript(prevJs) { raw ->
                    val res = raw?.trim()?.removeSurrounding("\"") ?: ""
                    if (res == "BACK" && wv.canGoBack()) {
                        wv.goBack()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun skipNext() {
        if (isShuttingDown) return
        mainHandler.post {
            val wv = webView ?: return@post
            if (wv.visibility != View.VISIBLE && hasHost) return@post
            val nextJs = """
                (function() {
                    const selectors = [
                        '.ytp-next-button',
                        'button[aria-label*="Next video" i]',
                        '.player-controls-middle button[aria-label*="Next" i]',
                        '[data-testid="next-episode"]',
                        '[data-testid*="next-button" i]',
                        '[aria-label*="Next episode" i]'
                    ];
                    for (let i = 0; i < selectors.length; i++) {
                        const b = document.querySelector(selectors[i]);
                        if (b && !b.disabled && b.getAttribute('aria-disabled') !== 'true') {
                            b.click();
                            return 'CLICKED';
                        }
                    }
                    const vs = Array.from(document.querySelectorAll('video'));
                    const v = vs.find(x => !x.paused) || vs[0];
                    if (v && isFinite(v.duration) && v.duration > 1) {
                        v.currentTime = Math.max(0, v.duration - 0.1);
                        return 'ENDED';
                    }
                    return 'NONE';
                })();
            """.trimIndent()
            try {
                wv.evaluateJavascript(nextJs, null)
            } catch (_: Exception) {}
        }
    }

    fun applyDesktopSettings(isDesktop: Boolean) {
        val wv = webView ?: return
        wv.settings.apply {
            userAgentString = if (isDesktop) desktopUa else defaultMobileUa
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
    }

    fun switchMobileDesktopUrl(url: String, toDesktop: Boolean): String {
        return try {
            val uri = Uri.parse(url)
            val h = uri.host?.lowercase() ?: return url
            val newHost = if (toDesktop) {
                when {
                    h == "m.youtube.com" -> "www.youtube.com"
                    h == "m.facebook.com" -> "www.facebook.com"
                    h == "m.reddit.com" -> "www.reddit.com"
                    h == "m.imdb.com" -> "www.imdb.com"
                    h == "m.cricbuzz.com" -> "www.cricbuzz.com"
                    h == "mobile.twitter.com" || h == "m.twitter.com" -> "x.com"
                    h.endsWith(".m.wikipedia.org") -> h.replace(".m.wikipedia.org", ".wikipedia.org")
                    else -> h
                }
            } else {
                when {
                    h == "www.youtube.com" -> "m.youtube.com"
                    h == "www.facebook.com" -> "m.facebook.com"
                    h == "www.reddit.com" -> "m.reddit.com"
                    h == "www.imdb.com" -> "m.imdb.com"
                    h == "www.cricbuzz.com" -> "m.cricbuzz.com"
                    h != "www.wikipedia.org" && h.endsWith(".wikipedia.org") &&
                        !h.endsWith(".m.wikipedia.org") && h.count { it == '.' } == 2 ->
                        h.replace(".wikipedia.org", ".m.wikipedia.org")
                    else -> h
                }
            }
            if (newHost == h) url else uri.buildUpon().authority(newHost).build().toString()
        } catch (_: Exception) {
            url
        }
    }

    fun getRootUrl(url: String): String {
        return try {
            val uri = Uri.parse(url)
            "${uri.scheme}://${uri.host}/"
        } catch (_: Exception) {
            url
        }
    }

    fun saveState() {
        val ctx = appContext ?: return
        val sb = StringBuilder().append(activeTab)
        for (i in 0..2) {
            val root = getRootUrl(tabUrls[i]).takeIf { tabUrls[i].isNotEmpty() } ?: ""
            sb.append('|').append(root).append('#').append(tabNames[i]).append('#').append(desktopMode[i])
        }
        val key = sb.toString()
        if (key == lastSavedStateKey) return
        lastSavedStateKey = key

        val prefs = ctx.getSharedPreferences("unkis_prefs_v2", Context.MODE_PRIVATE).edit()
        prefs.putInt("active_tab", activeTab)
        for (i in 0..2) {
            prefs.putString("url_$i", getRootUrl(tabUrls[i]).takeIf { tabUrls[i].isNotEmpty() } ?: "")
            prefs.putString("name_$i", tabNames[i])
            prefs.putBoolean("desktop_$i", desktopMode[i])
        }
        prefs.apply()
    }

    private fun loadSavedState(ctx: Context) {
        val prefs = ctx.getSharedPreferences("unkis_prefs_v2", Context.MODE_PRIVATE)
        activeTab = prefs.getInt("active_tab", 0)
        val sb = StringBuilder().append(activeTab)
        for (i in 0..2) {
            val savedUrl = prefs.getString("url_$i", null)
            val savedName = prefs.getString("name_$i", null)
            if (savedUrl != null) tabUrls[i] = savedUrl
            if (savedName != null) tabNames[i] = savedName
            desktopMode[i] = prefs.getBoolean("desktop_$i", false)
            sb.append('|').append(tabUrls[i]).append('#').append(tabNames[i]).append('#').append(desktopMode[i])
        }
        lastSavedStateKey = sb.toString()
    }

    private fun startOrUpdateMediaService(
        playing: Boolean,
        title: String,
        artist: String,
        artworkUrl: String
    ) {
        if (isShuttingDown) return
        val ctx = appContext ?: return
        if (!playing && !MediaPlaybackService.isRunning) return

        MediaPlaybackService.isCurrentlyPlaying = playing
        val cleanTitle = title.replace(" - YouTube", "").trim().ifEmpty { "UNKIS Browser" }
        val cleanArtist = artist.trim().ifEmpty { "UNKIS Browser" }
        val intent = Intent(ctx, MediaPlaybackService::class.java).apply {
            action = MediaPlaybackService.ACTION_UPDATE
            putExtra("playing", playing)
            putExtra("title", cleanTitle)
            putExtra("artist", cleanArtist)
            putExtra("artwork", artworkUrl.trim())
        }
        try {
            if (MediaPlaybackService.isRunning) {
                ctx.startService(intent)
            } else {
                ContextCompat.startForegroundService(ctx, intent)
            }
        } catch (_: Exception) {
            try {
                ctx.startService(intent)
            } catch (_: Exception) {}
        }
    }

    class MediaBridge {
        @JavascriptInterface
        fun onMediaState(playing: Boolean, title: String, artist: String, artworkUrl: String) {
            if (isShuttingDown) return
            mainHandler.post {
                if (isShuttingDown) return@post
                isVideoPlaying = playing
                webView?.allowBackgroundPlay = playing || MediaPlaybackService.isRunning
                host?.onMediaPlayingChanged(playing)
                startOrUpdateMediaService(playing, title, artist, artworkUrl)
            }
        }

        @JavascriptInterface
        fun clearMediaState() {
            if (isShuttingDown) return
            mainHandler.post {
                if (isShuttingDown) return@post
                if (isVideoPlaying || MediaPlaybackService.isRunning || MediaPlaybackService.isCurrentlyPlaying) {
                    isVideoPlaying = false
                    MediaPlaybackService.isCurrentlyPlaying = false
                    webView?.allowBackgroundPlay = false
                    host?.onMediaPlayingChanged(false)
                    appContext?.let { MediaPlaybackService.stopFromApp(it) }
                }
            }
        }
    }

    private fun isProtectedStreamUrl(fullUrl: String): Boolean {
        return fullUrl.contains("/videoplayback") ||
            fullUrl.contains(".m3u8") ||
            fullUrl.contains(".mpd") ||
            fullUrl.contains(".m4s") ||
            fullUrl.contains(".mp4") ||
            fullUrl.contains(".webm") ||
            fullUrl.contains(".ts?") ||
            fullUrl.endsWith(".ts") ||
            fullUrl.contains("/license") ||
            fullUrl.contains("/widevine") ||
            fullUrl.contains("/drm/") ||
            fullUrl.contains("/playback/")
    }

    private fun matchesDomainSet(rawHost: String, set: HashSet<String>): Boolean {
        var h = rawHost
        while (true) {
            if (set.contains(h)) return true
            val dot = h.indexOf('.')
            if (dot < 0 || dot == h.length - 1) return false
            h = h.substring(dot + 1)
        }
    }

    private fun buildDesktopUa(mobileUa: String): String {
        val chromeToken = Regex("Chrome/([\\d.]+)").find(mobileUa)?.value ?: "Chrome/145.0.0.0"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) $chromeToken Safari/537.36"
    }

    private fun injectAdBlockerAndBackgroundPlay(view: WebView?, isDesktop: Boolean) {
        val ctx = appContext ?: return
        val dm = host?.getDisplayMetrics() ?: ctx.resources.displayMetrics
        val density = if (dm.density > 0f) dm.density else 2.5f
        val portCssW = (min(dm.widthPixels, dm.heightPixels) / density).coerceAtLeast(320f)
        val landCssW = (max(dm.widthPixels, dm.heightPixels) / density).coerceAtLeast(640f)
        val portScaleStr = String.format(Locale.US, "%.4f", (portCssW / 1280f).coerceIn(0.24f, 1.0f))
        val landScaleStr = String.format(Locale.US, "%.4f", (landCssW / 1280f).coerceIn(0.40f, 1.0f))
        val isLandNow = (host?.getOrientation() ?: ctx.resources.configuration.orientation) ==
            Configuration.ORIENTATION_LANDSCAPE

        val js = """
            (function() {
                const wantDesktop = $isDesktop;
                const portScaleVal = '$portScaleStr';
                const landScaleVal = '$landScaleStr';
                window._unkisIsLandscape = $isLandNow;
                window._unkisAppBg = ${!isAppInForeground};

                if (wantDesktop) {
                    const origSetAttr = window._unkisOrigSetAttr || Element.prototype.setAttribute;
                    window._unkisOrigSetAttr = origSetAttr;

                    const getTargetViewport = () => {
                        const s = window._unkisIsLandscape ? landScaleVal : portScaleVal;
                        return 'width=1280, initial-scale=' + s + ', minimum-scale=' + s + ', maximum-scale=4.0, user-scalable=yes';
                    };

                    const enforceDesktopViewport = () => {
                        try {
                            const target = getTargetViewport();
                            const metas = document.querySelectorAll('meta[name="viewport"], meta[name="VIEWPORT"]');
                            let primary = metas[0];
                            if (!primary) {
                                const hEl = document.head || document.documentElement;
                                if (!hEl) return;
                                primary = document.createElement('meta');
                                origSetAttr.call(primary, 'name', 'viewport');
                                origSetAttr.call(primary, 'content', target);
                                hEl.insertBefore(primary, hEl.firstChild);
                                return;
                            }
                            if (primary.getAttribute('content') !== target) {
                                origSetAttr.call(primary, 'content', target);
                            }
                            for (let i = 1; i < metas.length; i++) {
                                metas[i].remove();
                            }
                        } catch(e) {}
                    };

                    window._unkisEnforceViewport = enforceDesktopViewport;
                    window._unkisUpdateDesktopScale = function(isLand) {
                        window._unkisIsLandscape = Boolean(isLand);
                        enforceDesktopViewport();
                    };

                    if (!window._unkisDesktopLocked) {
                        window._unkisDesktopLocked = true;
                        try {
                            Element.prototype.setAttribute = function(name, value) {
                                try {
                                    if (this && this.tagName === 'META' && typeof name === 'string') {
                                        const attr = name.toLowerCase();
                                        const curName = (this.getAttribute('name') || '').toLowerCase();
                                        if (attr === 'content' && curName === 'viewport') {
                                            return origSetAttr.call(this, name, getTargetViewport());
                                        }
                                        if (attr === 'name' && String(value || '').toLowerCase() === 'viewport') {
                                            const r = origSetAttr.call(this, name, value);
                                            origSetAttr.call(this, 'content', getTargetViewport());
                                            return r;
                                        }
                                    }
                                } catch(e) {}
                                return origSetAttr.apply(this, arguments);
                            };
                        } catch(e) {}

                        try {
                            const desc = Object.getOwnPropertyDescriptor(HTMLMetaElement.prototype, 'content');
                            if (desc && desc.get && desc.set) {
                                Object.defineProperty(HTMLMetaElement.prototype, 'content', {
                                    configurable: true,
                                    get: function() {
                                        try {
                                            if ((this.getAttribute('name') || '').toLowerCase() === 'viewport') {
                                                return getTargetViewport();
                                            }
                                        } catch(e) {}
                                        return desc.get.call(this);
                                    },
                                    set: function(val) {
                                        try {
                                            if ((this.getAttribute('name') || '').toLowerCase() === 'viewport') {
                                                return desc.set.call(this, getTargetViewport());
                                            }
                                        } catch(e) {}
                                        return desc.set.call(this, val);
                                    }
                                });
                            }
                        } catch(e) {}

                        const attachHeadViewportGuard = () => {
                            try {
                                const head = document.head;
                                if (!head || window._unkisHeadObs) return;
                                window._unkisHeadObs = new MutationObserver(() => {
                                    enforceDesktopViewport();
                                });
                                window._unkisHeadObs.observe(head, {
                                    childList: true,
                                    subtree: true,
                                    attributes: true,
                                    attributeFilter: ['content', 'name']
                                });
                            } catch(e) {}
                        };
                        attachHeadViewportGuard();
                        document.addEventListener('DOMContentLoaded', () => {
                            attachHeadViewportGuard();
                            enforceDesktopViewport();
                        }, { once: true });
                    }
                    enforceDesktopViewport();
                }

                if (window._unkisAdShieldV8) return;
                window._unkisAdShieldV8 = true;
                window._unkisLastMediaKey = '';
                window._unkisHasActiveVideo = false;
                window._unkisConfirmedYtKey = '';

                let mutedByAdBlock = false;
                let hsInAd = false;

                const pageHost = (location.hostname || '').toLowerCase();
                const isYouTube = pageHost.indexOf('youtube.com') !== -1;
                const isYouTubeMusic = pageHost.indexOf('music.youtube.com') !== -1;
                const isHotstar = pageHost.indexOf('hotstar.com') !== -1 ||
                    pageHost.indexOf('jiohotstar.com') !== -1 ||
                    pageHost.indexOf('jiocinema.com') !== -1;

                // 1. Background & Lockscreen Play
                try {
                    Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
                    Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
                    document.hasFocus = () => true;
                    document.addEventListener('visibilitychange', e => e.stopImmediatePropagation(), true);
                    window.addEventListener('blur', e => e.stopImmediatePropagation(), true);
                } catch(e) {}

                // 2. Block Ad/Popunder window.open popups safely
                try {
                    const popupBlockKeys = [
                        'doubleclick', 'googlesyndication', 'popads', 'popcash', 'propellerads',
                        'adsterra', 'exoclick', 'monetag', 'clickadu', 'admaven', 'hilltopads',
                        'trafficjunky', 'juicyads', 'onclickads', 'onclkds', 'realsrv', 'exdynsrv',
                        'magsrv', 'plugrush', 'tsyndicate', 'imasdk', '2mdn.net', 'innovid.com', 'fwmrm.net'
                    ];
                    const origOpen = window.open;
                    window.open = function(url) {
                        try {
                            if (url) {
                                const u = String(url).toLowerCase();
                                for (let i = 0; i < popupBlockKeys.length; i++) {
                                    if (u.indexOf(popupBlockKeys[i]) !== -1) return null;
                                }
                            }
                        } catch(e) {}
                        return origOpen.apply(this, arguments);
                    };
                } catch(e) {}

                // 3. Fast Pre-Filtered Ad-Array Stripping (skips 99% of unrelated JSON calls)
                const stripYouTubeAds = (obj) => {
                    if (!obj || typeof obj !== 'object') return obj;
                    if (Array.isArray(obj.adPlacements)) obj.adPlacements = [];
                    if (Array.isArray(obj.playerAds)) obj.playerAds = [];
                    if (Array.isArray(obj.adSlots)) obj.adSlots = [];
                    if (obj.adBreakHeartbeatParams) delete obj.adBreakHeartbeatParams;
                    if (obj.playerResponse && typeof obj.playerResponse === 'object') {
                        stripYouTubeAds(obj.playerResponse);
                    }
                    return obj;
                };

                const stripHotstarAdArrays = (obj) => {
                    if (!obj || typeof obj !== 'object') return obj;
                    if (Array.isArray(obj.adPlacements)) obj.adPlacements = [];
                    if (Array.isArray(obj.playerAds)) obj.playerAds = [];
                    if (Array.isArray(obj.adSlots)) obj.adSlots = [];
                    if (Array.isArray(obj.adBreaks)) obj.adBreaks = [];
                    if (Array.isArray(obj.prerollAds)) obj.prerollAds = [];
                    if (Array.isArray(obj.midrollAds)) obj.midrollAds = [];
                    return obj;
                };

                if (isYouTube || isHotstar) {
                    const cleaner = isYouTube ? stripYouTubeAds : stripHotstarAdArrays;
                    if (isYouTube) {
                        try {
                            let _ytInitResp = stripYouTubeAds(window.ytInitialPlayerResponse);
                            Object.defineProperty(window, 'ytInitialPlayerResponse', {
                                configurable: true,
                                get: () => _ytInitResp,
                                set: (val) => { _ytInitResp = stripYouTubeAds(val); }
                            });
                        } catch(e) {}
                    }
                    try {
                        const origParse = JSON.parse;
                        JSON.parse = function(text, reviver) {
                            const data = origParse.call(this, text, reviver);
                            if (data && typeof text === 'string') {
                                if (isYouTube) {
                                    if (text.indexOf('adPlacements') !== -1 ||
                                        text.indexOf('playerAds') !== -1 ||
                                        text.indexOf('adSlots') !== -1 ||
                                        text.indexOf('adBreakHeartbeatParams') !== -1) {
                                        return stripYouTubeAds(data);
                                    }
                                } else {
                                    if (text.indexOf('adBreaks') !== -1 ||
                                        text.indexOf('prerollAds') !== -1 ||
                                        text.indexOf('midrollAds') !== -1 ||
                                        text.indexOf('adPlacements') !== -1 ||
                                        text.indexOf('playerAds') !== -1 ||
                                        text.indexOf('adSlots') !== -1) {
                                        return stripHotstarAdArrays(data);
                                    }
                                }
                            }
                            return data;
                        };
                    } catch(e) {}
                    try {
                        const origResJson = Response.prototype.json;
                        Response.prototype.json = function() {
                            const resUrl = (this && this.url) ? this.url : '';
                            const shouldClean = isYouTube
                                ? (resUrl === '' ||
                                   resUrl.indexOf('/youtubei/v1/player') !== -1 ||
                                   resUrl.indexOf('/youtubei/v1/next') !== -1 ||
                                   resUrl.indexOf('/youtubei/v1/reel') !== -1 ||
                                   resUrl.indexOf('/youtubei/v1/browse') !== -1 ||
                                   resUrl.indexOf('/youtubei/v1/search') !== -1)
                                : (resUrl === '' ||
                                   resUrl.indexOf('ad') !== -1 ||
                                   resUrl.indexOf('play') !== -1 ||
                                   resUrl.indexOf('watch') !== -1);
                            if (!shouldClean) return origResJson.call(this);
                            return origResJson.call(this).then(data => cleaner(data));
                        };
                    } catch(e) {}
                }

                // 4. TrustedTypes-safe CSS Injection
                const injectCss = () => {
                    try {
                        if (document.getElementById('unkis-ad-css')) return;
                        const style = document.createElement('style');
                        style.id = 'unkis-ad-css';
                        style.textContent = `
                            ytm-promoted-sparkles-web-renderer,
                            ytm-promoted-video-renderer,
                            ytm-in-feed-ad-layout-renderer,
                            ytm-banner-promo-renderer,
                            ytm-statement-banner-renderer,
                            ytm-mealbar-promo-renderer,
                            ytm-companion-ad-renderer,
                            ytd-action-companion-ad-renderer,
                            ytd-display-ad-renderer,
                            ytd-banner-promo-renderer,
                            ytd-promoted-sparkles-web-renderer,
                            ytd-promoted-video-renderer,
                            ytd-video-masthead-ad-v3-renderer,
                            ytd-primetime-promo-renderer,
                            ytd-ad-slot-renderer,
                            ad-slot-renderer,
                            #masthead-ad,
                            #player-ads,
                            .ytp-ad-module,
                            .ytp-ad-overlay-container,
                            .ad-showing .video-ads,
                            [data-testid*="banner-ad"],
                            [data-testid*="ad-companion"],
                            [data-testid*="ad-container"],
                            [data-testid*="display-ad"],
                            [id*="ad-container"],
                            ins.adsbygoogle,
                            [id^="google_ads_"],
                            iframe[src*="doubleclick"],
                            iframe[src*="googlesyndication"],
                            iframe[src*="imasdk"],
                            iframe[src*="adsterra"],
                            iframe[src*="exoclick"] {
                                display: none !important;
                                height: 0 !important;
                                max-height: 0 !important;
                                visibility: hidden !important;
                            }
                        `;
                        (document.head || document.documentElement).appendChild(style);
                    } catch(e) {}
                };
                injectCss();

                // 5. Strict Real Playback Filter (ignores YouTube search/feed previews & silent hero loops)
                const isYouTubePlaybackPage = () => {
                    if (!isYouTube) return false;
                    if (isYouTubeMusic) return true;
                    const p = location.pathname || '';
                    if (p === '/watch' || p.indexOf('/watch/') === 0 ||
                        p.indexOf('/shorts/') === 0 ||
                        p.indexOf('/live/') === 0 ||
                        p.indexOf('/embed/') === 0) {
                        return true;
                    }
                    return /[?&]v=[a-zA-Z0-9_-]{11}/.test(location.search || '');
                };

                const getYtVideoKey = () => {
                    const m = location.href.match(/[?&]v=([a-zA-Z0-9_-]{11})/) ||
                        location.pathname.match(/\/(?:shorts|live|embed)\/([a-zA-Z0-9_-]{11})/);
                    return m && m[1] ? m[1] : (location.pathname + location.search);
                };

                const isInsideInlinePreview = (v) => {
                    try {
                        return Boolean(v.closest(
                            'ytd-video-preview, ytm-video-preview, #inline-preview-player, .ytp-inline-preview-ui, ' +
                            '[class*="inline-preview" i], [id*="inline-preview" i], ' +
                            'ytm-media-item-thumbnail-overlay-view-model, ytd-rich-item-renderer, ' +
                            'ytm-video-with-context-renderer, ytm-compact-video-renderer, ' +
                            'ytd-video-renderer, ytd-compact-video-renderer, ytd-search-pyv-renderer, ytd-reel-item-renderer'
                        ));
                    } catch(e) {
                        return false;
                    }
                };

                const isTinyVisibleVideo = (v) => {
                    if (window._unkisAppBg) return false;
                    try {
                        const r = v.getBoundingClientRect();
                        if (r.width > 0 && r.height > 0 && (r.width < 120 || r.height < 80)) {
                            return true;
                        }
                    } catch(e) {}
                    return false;
                };

                const getRealActiveVideo = () => {
                    if (isYouTube && !isYouTubePlaybackPage()) return null;

                    const ytKey = isYouTube ? getYtVideoKey() : '';
                    const vs = document.querySelectorAll('video');
                    for (let i = 0; i < vs.length; i++) {
                        const v = vs[i];
                        if (v.paused || v.ended) continue;
                        if (v.readyState < 1 || (v.readyState < 2 && v.currentTime <= 0)) continue;
                        if (isTinyVisibleVideo(v)) continue;

                        if (isYouTube) {
                            if (isInsideInlinePreview(v)) continue;
                            const isUnmuted = !v.muted && v.volume > 0;
                            const isAdMuted = mutedByAdBlock && Boolean(document.querySelector('.ad-showing, .ad-interrupting'));
                            const alreadyConfirmed = ytKey !== '' && window._unkisConfirmedYtKey === ytKey;
                            if (!isUnmuted && !isAdMuted && !alreadyConfirmed) continue;
                            if (isUnmuted && ytKey !== '') {
                                window._unkisConfirmedYtKey = ytKey;
                            }
                            return v;
                        } else {
                            const isShortLoop = v.loop && isFinite(v.duration) && v.duration > 0 && v.duration <= 20;
                            if (isShortLoop) continue;
                            const isUnmuted = !v.muted && v.volume > 0;
                            if (!isUnmuted && !(isHotstar && hsInAd)) continue;
                            return v;
                        }
                    }
                    return null;
                };

                const extractMediaMetadata = () => {
                    let title = '';
                    let artist = '';
                    let artwork = '';
                    try {
                        const ms = navigator.mediaSession && navigator.mediaSession.metadata;
                        if (ms) {
                            if (ms.title) title = String(ms.title).trim();
                            if (ms.artist) artist = String(ms.artist).trim();
                            if (ms.artwork && ms.artwork.length) {
                                let chosen = '';
                                for (let i = 0; i < ms.artwork.length; i++) {
                                    const item = ms.artwork[i];
                                    if (!item || !item.src || item.src.indexOf('http') !== 0) continue;
                                    const sz = (item.sizes || '').split('x')[0];
                                    const w = parseInt(sz, 10) || 0;
                                    chosen = item.src;
                                    if (w >= 300 && w <= 800) break;
                                }
                                artwork = chosen;
                            }
                        }
                    } catch(e) {}

                    if (!title) title = (document.title || 'UNKIS Browser').replace(' - YouTube', '').trim();
                    if (!artist && isYouTube) {
                        try {
                            const ch = document.querySelector('#owner #channel-name a, ytd-channel-name a, .slim-owner-channel-name');
                            if (ch && ch.textContent) artist = ch.textContent.trim();
                        } catch(e) {}
                    }
                    if (!artist) artist = 'UNKIS Browser';

                    if (!artwork && isYouTube) {
                        try {
                            const m = location.href.match(/[?&]v=([a-zA-Z0-9_-]{11})/) ||
                                location.pathname.match(/\/(?:shorts|live|embed)\/([a-zA-Z0-9_-]{11})/);
                            if (m && m[1]) {
                                artwork = 'https://i.ytimg.com/vi/' + m[1] + '/mqdefault.jpg';
                            }
                        } catch(e) {}
                    }
                    if (!artwork && !isYouTube) {
                        try {
                            const og = document.querySelector('meta[property="og:image"]');
                            const c = og && og.getAttribute('content');
                            if (c && c.indexOf('http') === 0) artwork = c;
                        } catch(e) {}
                    }
                    return { title, artist, artwork };
                };

                const syncMediaState = (forceCheckClear) => {
                    try {
                        if (!window.UnkisMedia) return;

                        if (isYouTube && !isYouTubePlaybackPage()) {
                            const shouldClear = (window._unkisLastMediaKey !== '') || Boolean(forceCheckClear);
                            window._unkisHasActiveVideo = false;
                            window._unkisConfirmedYtKey = '';
                            window._unkisLastMediaKey = '';
                            if (shouldClear && window.UnkisMedia.clearMediaState) {
                                window.UnkisMedia.clearMediaState();
                            }
                            return;
                        }

                        const active = Boolean(getRealActiveVideo());
                        window._unkisHasActiveVideo = active;

                        if (!active && window._unkisLastMediaKey === '') return;

                        const info = extractMediaMetadata();
                        const key = (active ? '1|' : '0|') + info.title + '|' + info.artist + '|' + info.artwork;
                        if (key === window._unkisLastMediaKey) return;
                        window._unkisLastMediaKey = key;
                        window.UnkisMedia.onMediaState(active, info.title, info.artist, info.artwork);
                    } catch(e) {}
                };

                window._unkisPushMediaNow = () => {
                    const hadKey = window._unkisLastMediaKey !== '';
                    window._unkisLastMediaKey = '';
                    syncMediaState(hadKey);
                };

                const hookVideo = (v) => {
                    try {
                        if (!v || v._unkisHooked) return;
                        v._unkisHooked = true;
                        v.addEventListener('play', () => {
                            syncMediaState();
                            setTimeout(syncMediaState, 250);
                        });
                        v.addEventListener('playing', () => {
                            syncMediaState();
                            setTimeout(syncMediaState, 200);
                        });
                        v.addEventListener('pause', () => syncMediaState());
                        v.addEventListener('ended', () => syncMediaState());
                        if (!v.paused && !v.ended) syncMediaState();
                    } catch(e) {}
                };

                if (isYouTube) {
                    window.addEventListener('yt-navigate-finish', () => setTimeout(syncMediaState, 150));
                    window.addEventListener('popstate', () => setTimeout(syncMediaState, 150));
                }

                // 6. Fast, Cooldown-Safe YouTube Ad Skip (prevents buffering/seek-storm stalls)
                const ytSkipSelectors = [
                    '.ytp-ad-skip-button',
                    '.ytp-ad-skip-button-modern',
                    '.ytp-skip-ad-button',
                    'button.ytp-skip-ad-button',
                    '.ytp-ad-skip-button-slot button',
                    '.videoAdUiSkipButton',
                    '.ytp-ad-overlay-close-button',
                    '[id^="skip-button"] button'
                ];
                let observedPlayer = null;
                let playerClassObs = null;
                let playerChildObs = null;
                let adPassQueued = false;
                let lastYtAdSeekTs = 0;
                let ytSavedMuted = false;

                const scheduleYouTubeAdPass = (delayMs) => {
                    if (adPassQueued) return;
                    adPassQueued = true;
                    setTimeout(() => {
                        adPassQueued = false;
                        runYouTubeAdPass();
                    }, delayMs);
                };

                const runYouTubeAdPass = () => {
                    if (!isYouTube) return;
                    try {
                        const player = observedPlayer ||
                            document.getElementById('movie_player') ||
                            document.querySelector('.html5-video-player');
                        const ad = player
                            ? (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'))
                            : Boolean(document.querySelector('.ad-showing, .ad-interrupting'));

                        if (!ad && !mutedByAdBlock) {
                            const overlayClose = document.querySelector('.ytp-ad-overlay-close-button');
                            if (overlayClose) overlayClose.click();
                            return;
                        }

                        const video = (player && player.querySelector('video')) || document.querySelector('video');
                        if (!video) return;

                        if (ad) {
                            if (!mutedByAdBlock) {
                                ytSavedMuted = Boolean(video.muted);
                                mutedByAdBlock = true;
                            }
                            if (!video.muted) video.muted = true;

                            for (let i = 0; i < ytSkipSelectors.length; i++) {
                                const btn = document.querySelector(ytSkipSelectors[i]);
                                if (btn) {
                                    btn.click();
                                    break;
                                }
                            }

                            // Only speed-up & single-jump AFTER buffering (readyState >= 2) with 1200ms cooldown
                            if (video.readyState >= 2) {
                                if (video.playbackRate !== 16) video.playbackRate = 16;
                                const now = Date.now();
                                if (isFinite(video.duration) &&
                                    video.duration > 0.6 &&
                                    video.duration < 600 &&
                                    video.currentTime < video.duration - 0.5 &&
                                    now - lastYtAdSeekTs > 1200) {
                                    lastYtAdSeekTs = now;
                                    try { video.currentTime = Math.max(0, video.duration - 0.15); } catch(e) {}
                                }
                            }
                        } else if (mutedByAdBlock) {
                            video.muted = ytSavedMuted;
                            video.playbackRate = 1;
                            mutedByAdBlock = false;
                            lastYtAdSeekTs = 0;
                        }
                    } catch(e) {}
                };

                const attachPlayerObserver = () => {
                    if (!isYouTube) return;
                    try {
                        const player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                        if (player && player !== observedPlayer) {
                            if (playerClassObs) playerClassObs.disconnect();
                            if (playerChildObs) playerChildObs.disconnect();
                            observedPlayer = player;

                            // Watch class changes ONLY on the player container itself (zero spinner/bar spam)
                            playerClassObs = new MutationObserver(() => {
                                if (window._unkisAppBg && !window._unkisHasActiveVideo) return;
                                scheduleYouTubeAdPass(80);
                            });
                            playerClassObs.observe(player, {
                                attributes: true,
                                attributeFilter: ['class']
                            });

                            // Watch child skip buttons ONLY when an ad is actually active
                            playerChildObs = new MutationObserver(() => {
                                if (window._unkisAppBg && !window._unkisHasActiveVideo) return;
                                if (!player.classList.contains('ad-showing') && !player.classList.contains('ad-interrupting')) return;
                                scheduleYouTubeAdPass(150);
                            });
                            playerChildObs.observe(player, {
                                childList: true,
                                subtree: true
                            });
                            window._unkisPlayerObs = playerClassObs;
                        }
                    } catch(e) {}
                };

                // 7. Optimized Hotstar Ultra Ad Module (text-first check avoids forced layout reflows)
                let hsAdMissCount = 0;
                let hsSavedMuted = false;
                let hsSavedRate = 1;
                let hsAdVideo = null;
                let hsBadge = null;
                let hsPromoDismissed = false;
                let hsFastTimer = null;
                let lastHsSeekTs = 0;

                const updateHsBadge = (visible, label) => {
                    try {
                        if (!visible) {
                            if (hsBadge) hsBadge.style.display = 'none';
                            return;
                        }
                        if (!hsBadge) {
                            hsBadge = document.createElement('div');
                            hsBadge.id = 'unkis-hs-ad-badge';
                            hsBadge.style.cssText = 'position:fixed;top:14px;right:14px;z-index:2147483647;background:rgba(13,13,15,0.88);color:#fff;font-family:sans-serif;font-size:12px;font-weight:600;padding:6px 11px;border-radius:999px;border:1px solid rgba(255,255,255,0.22);pointer-events:none;';
                            (document.body || document.documentElement).appendChild(hsBadge);
                        }
                        hsBadge.textContent = label;
                        hsBadge.style.display = 'block';
                    } catch(e) {}
                };

                const dismissHotstarPromo = () => {
                    if (!isHotstar || hsPromoDismissed) return;
                    try {
                        const buttons = document.querySelectorAll('button, [role="button"]');
                        for (let i = 0; i < buttons.length; i++) {
                            const btn = buttons[i];
                            const rect = btn.getBoundingClientRect();
                            if (rect.width === 0 || rect.height === 0 || rect.top > 110) continue;
                            const bar = (btn.parentElement && btn.parentElement.parentElement) ? btn.parentElement.parentElement : btn.parentElement;
                            if (!bar) continue;
                            const bRect = bar.getBoundingClientRect();
                            if (bRect.height > 105 || bRect.top > 50) continue;
                            const txt = (bar.innerText || '').toLowerCase();
                            if (txt.indexOf('bonanza offer') === -1 &&
                                txt.indexOf('days for ₹') === -1 &&
                                txt.indexOf('days for rs') === -1) continue;
                            if (bar.querySelector('input, video, nav')) continue;
                            const label = ((btn.getAttribute('aria-label') || '') + ' ' + (btn.innerText || '')).toLowerCase().trim();
                            const isCloseBtn = label === 'x' || label === '×' ||
                                label.indexOf('close') !== -1 || label.indexOf('dismiss') !== -1 ||
                                (rect.left > window.innerWidth * 0.9 && rect.width <= 52 && rect.height <= 52 && (btn.innerText || '').trim().length <= 2);
                            if (isCloseBtn) {
                                hsPromoDismissed = true;
                                btn.click();
                                break;
                            }
                        }
                    } catch(e) {}
                };

                const findPlayerContainer = (video) => {
                    const vRect = video.getBoundingClientRect();
                    let el = video.parentElement;
                    let steps = 0;
                    let best = video.parentElement || document.body;
                    while (el && el !== document.body && steps < 6) {
                        const r = el.getBoundingClientRect();
                        if (r.width >= vRect.width * 0.85 && r.height >= vRect.height * 0.85) {
                            best = el;
                            break;
                        }
                        el = el.parentElement;
                        steps++;
                    }
                    return best || document.body;
                };

                const isNodeVisible = (el) => {
                    if (!el) return false;
                    const r = el.getBoundingClientRect();
                    if (r.width <= 0 || r.height <= 0) return false;
                    const cs = window.getComputedStyle(el);
                    return cs.display !== 'none' && cs.visibility !== 'hidden' && parseFloat(cs.opacity || '1') > 0.05;
                };

                const detectAndClickHotstarSkip = (player) => {
                    const attrBtns = player.querySelectorAll('[data-testid*="skip-ad" i], [aria-label*="skip ad" i], [class*="skip-ad" i], [class*="skipAd"]');
                    for (let i = 0; i < attrBtns.length; i++) {
                        if (isNodeVisible(attrBtns[i])) {
                            attrBtns[i].click();
                            return true;
                        }
                    }
                    const btns = player.querySelectorAll('button, [role="button"]');
                    for (let i = 0; i < btns.length; i++) {
                        const b = btns[i];
                        const t = (b.textContent || '').trim();
                        if (t.length > 0 && t.length <= 12 && /^skip(\s+ad)?$/i.test(t) && isNodeVisible(b)) {
                            b.click();
                            return true;
                        }
                    }
                    return false;
                };

                const detectHotstarAdBadge = (player, video) => {
                    const adEls = player.querySelectorAll(
                        '[data-testid*="ad-label" i], [data-testid*="ad-badge" i], [data-testid*="ad-timer" i], [data-testid*="ad-countdown" i], [class*="ad-badge" i], [class*="adBadge"], [class*="ad-countdown" i], [class*="adCountdown"], [class*="ad-label" i], [class*="adLabel"], [aria-label*="advertisement" i]'
                    );
                    for (let i = 0; i < adEls.length; i++) {
                        if (isNodeVisible(adEls[i])) return true;
                    }

                    // Filter purely by textContent BEFORE calling getBoundingClientRect/getComputedStyle
                    const nodes = player.querySelectorAll('span, div, p, label');
                    const cap = Math.min(nodes.length, 260);
                    let vRect = null;
                    for (let i = 0; i < cap; i++) {
                        const el = nodes[i];
                        if (el.id === 'unkis-hs-ad-badge' || el.children.length > 1) continue;
                        const raw = (el.textContent || '').trim();
                        if (!raw || raw.length > 45) continue;

                        const isLongAdText = /^Ad\s*[\·•\-:|–]\s*\d+/i.test(raw) ||
                            /^Ad\s+\d+\s+of\s+\d+/i.test(raw) ||
                            /^Advertisement$/i.test(raw) ||
                            /^Your\s+(video|show|movie|stream)\s+will\s+(resume|start)\s+in/i.test(raw) ||
                            /^Up next after ad/i.test(raw);
                        const isShortAdText = !isLongAdText && (/^Ad$/i.test(raw) || /^Sponsored$/i.test(raw));
                        if (!isLongAdText && !isShortAdText) continue;

                        if (el.closest('[class*="subtitle" i], [class*="caption" i]')) continue;
                        if (!isNodeVisible(el)) continue;
                        const r = el.getBoundingClientRect();
                        if (r.height > 60) continue;

                        if (isLongAdText) return true;
                        if (!vRect) vRect = video.getBoundingClientRect();
                        const inCorner = (r.top < vRect.top + vRect.height * 0.28) ||
                            (r.left < vRect.left + vRect.width * 0.28) ||
                            (r.right > vRect.right - vRect.width * 0.28);
                        if (inCorner) return true;
                    }
                    return false;
                };

                const runHotstarAdPass = () => {
                    if (!isHotstar) return;
                    if (window._unkisAppBg && !window._unkisHasActiveVideo) {
                        if (hsFastTimer) {
                            clearInterval(hsFastTimer);
                            hsFastTimer = null;
                        }
                        return;
                    }
                    dismissHotstarPromo();
                    try {
                        const videos = document.querySelectorAll('video');
                        let video = null;
                        for (let i = 0; i < videos.length; i++) {
                            if (!videos[i].paused && !videos[i].ended) { video = videos[i]; break; }
                        }
                        if (!video && videos.length > 0) video = videos[0];

                        // Faster polling only while actively inside an ad; 800ms otherwise keeps playback smooth
                        if (video && hsInAd && !hsFastTimer) {
                            hsFastTimer = setInterval(runHotstarAdPass, 450);
                        } else if ((!video || !hsInAd) && hsFastTimer) {
                            clearInterval(hsFastTimer);
                            hsFastTimer = null;
                        }

                        if (!video) {
                            if (hsInAd) {
                                hsInAd = false;
                                hsAdMissCount = 0;
                                updateHsBadge(false, '');
                            }
                            return;
                        }

                        const player = findPlayerContainer(video);
                        const skipped = detectAndClickHotstarSkip(player);
                        const isAd = skipped || detectHotstarAdBadge(player, video);

                        if (isAd) {
                            hsAdMissCount = 0;
                            if (!hsInAd) {
                                hsInAd = true;
                                hsSavedMuted = Boolean(video.muted);
                                hsSavedRate = (video.playbackRate > 0 && video.playbackRate <= 4) ? video.playbackRate : 1;
                            }
                            hsAdVideo = video;
                            if (!video.muted) video.muted = true;
                            const isLive = !isFinite(video.duration) || video.duration <= 0;
                            if (!isLive) {
                                if (video.readyState >= 2) {
                                    try {
                                        if (video.playbackRate !== 16) video.playbackRate = 16;
                                    } catch(e) {}
                                    const now = Date.now();
                                    if (video.duration <= 95 &&
                                        video.currentTime < video.duration - 0.5 &&
                                        now - lastHsSeekTs > 1200) {
                                        lastHsSeekTs = now;
                                        try {
                                            video.currentTime = Math.max(0, video.duration - 0.15);
                                        } catch(e) {}
                                    }
                                }
                                updateHsBadge(true, 'Ad Muted • Skipping');
                            } else {
                                updateHsBadge(true, 'Ad Muted (Live)');
                            }
                        } else if (hsInAd) {
                            hsAdMissCount++;
                            if (hsAdMissCount >= 2) {
                                hsInAd = false;
                                hsAdMissCount = 0;
                                lastHsSeekTs = 0;
                                try {
                                    if (hsAdVideo) {
                                        hsAdVideo.muted = hsSavedMuted;
                                        hsAdVideo.playbackRate = hsSavedRate;
                                    }
                                    if (video && video !== hsAdVideo) {
                                        video.muted = hsSavedMuted;
                                        video.playbackRate = hsSavedRate;
                                    }
                                } catch(e) {}
                                hsAdVideo = null;
                                updateHsBadge(false, '');
                            }
                        }
                    } catch(e) {}
                };

                const tick = () => {
                    if (window._unkisAppBg && !window._unkisHasActiveVideo) {
                        return;
                    }
                    injectCss();
                    if (wantDesktop && window._unkisEnforceViewport) window._unkisEnforceViewport();
                    try {
                        const videos = document.querySelectorAll('video');
                        for (let i = 0; i < videos.length; i++) hookVideo(videos[i]);
                        syncMediaState();
                    } catch(e) {}
                    if (isYouTube) {
                        attachPlayerObserver();
                        runYouTubeAdPass();
                    } else if (isHotstar) {
                        runHotstarAdPass();
                    }
                };
                window._unkisTickNow = tick;
                tick();
                setInterval(tick, (isYouTube || isHotstar) ? 800 : 1500);
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }
}

// Foreground Media Service: stays alive in background (while in Recents), dies completely on Recents swipe/Clear All
class MediaPlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "unkis_media_channel"
        const val NOTIFICATION_ID = 101
        const val ACTION_PLAY_PAUSE = "com.ishu.unkisbrowser.PLAY_PAUSE"
        const val ACTION_PREV = "com.ishu.unkisbrowser.PREV"
        const val ACTION_NEXT = "com.ishu.unkisbrowser.NEXT"
        const val ACTION_UPDATE = "com.ishu.unkisbrowser.UPDATE"
        const val ACTION_STOP = "com.ishu.unkisbrowser.STOP"
        const val ACTION_IDLE_CANCEL = "com.ishu.unkisbrowser.IDLE_CANCEL"
        const val ACTION_IDLE_SCHEDULE = "com.ishu.unkisbrowser.IDLE_SCHEDULE"
        const val ACTION_CUSTOM_STOP = "com.ishu.unkisbrowser.CUSTOM_STOP"
        private const val IDLE_STOP_DELAY_MS = 5 * 60 * 1000L

        @Volatile
        var isRunning = false

        @Volatile
        var isCurrentlyPlaying = false

        fun stopFromApp(context: Context) {
            if (!isRunning) {
                isCurrentlyPlaying = false
                return
            }
            isCurrentlyPlaying = false
            val intent = Intent(context, MediaPlaybackService::class.java).apply {
                action = ACTION_STOP
                putExtra("from_app_close", true)
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {}
        }

        fun cancelIdleStop(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, MediaPlaybackService::class.java).apply {
                action = ACTION_IDLE_CANCEL
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {}
        }

        fun scheduleIdleStop(context: Context) {
            if (!isRunning || isCurrentlyPlaying) return
            val intent = Intent(context, MediaPlaybackService::class.java).apply {
                action = ACTION_IDLE_SCHEDULE
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {}
        }
    }

    private lateinit var mediaSession: MediaSession
    private var wakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val artworkExecutor = Executors.newSingleThreadExecutor()

    private var currentTitle = "UNKIS Browser"
    private var currentArtist = "UNKIS Browser"
    private var isPlaying = false
    private var hasStartedForeground = false
    private var isStopping = false
    private var isSessionReleased = false

    private var requestedArtworkUrl = ""
    private var cachedArtworkUrl = ""
    private var currentArtwork: Bitmap? = null
    private var smallLogoBitmap: Bitmap? = null
    private var smallLogoIcon: Icon? = null

    private val idleStopRunnable = Runnable {
        if (!isPlaying && !UnkisEngine.isAppInForeground) {
            stopAndClear(notifyWebView = true, forceDestroyWebView = false)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        UnkisEngine.init(applicationContext)
        createChannel()

        smallLogoBitmap = buildSmallLogoBitmap()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && smallLogoBitmap != null) {
            smallLogoIcon = Icon.createWithBitmap(smallLogoBitmap!!)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UNKISBrowser::MediaWakeLock")

        mediaSession = MediaSession(this, "UNKISMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    if (isStopping || UnkisEngine.isShuttingDown) return
                    mainHandler.removeCallbacks(idleStopRunnable)
                    isPlaying = true
                    isCurrentlyPlaying = true
                    UnkisEngine.setPlayingFlag(true)
                    updateMediaSessionAndNotification()
                    UnkisEngine.togglePlayPause()
                }

                override fun onPause() {
                    if (isStopping || UnkisEngine.isShuttingDown) return
                    isPlaying = false
                    isCurrentlyPlaying = false
                    UnkisEngine.setPlayingFlag(false)
                    updateMediaSessionAndNotification()
                    UnkisEngine.togglePlayPause()
                    if (!UnkisEngine.isAppInForeground) {
                        scheduleIdleTimer()
                    }
                }

                override fun onSkipToPrevious() {
                    if (isStopping || UnkisEngine.isShuttingDown) return
                    mainHandler.removeCallbacks(idleStopRunnable)
                    UnkisEngine.skipPrevious()
                }

                override fun onSkipToNext() {
                    if (isStopping || UnkisEngine.isShuttingDown) return
                    mainHandler.removeCallbacks(idleStopRunnable)
                    UnkisEngine.skipNext()
                }

                override fun onStop() {
                    stopAndClear(notifyWebView = true, forceDestroyWebView = false)
                }

                override fun onCustomAction(action: String, extras: Bundle?) {
                    if (action == ACTION_CUSTOM_STOP) {
                        stopAndClear(notifyWebView = true, forceDestroyWebView = false)
                    }
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (isStopping || UnkisEngine.isShuttingDown || intent == null) {
            stopAndClear(notifyWebView = false, forceDestroyWebView = UnkisEngine.isShuttingDown || !UnkisEngine.hasHost)
            return START_NOT_STICKY
        }

        isRunning = true
        when (intent.action) {
            ACTION_IDLE_CANCEL -> {
                mainHandler.removeCallbacks(idleStopRunnable)
            }
            ACTION_IDLE_SCHEDULE -> {
                if (!isPlaying && !UnkisEngine.isAppInForeground) {
                    scheduleIdleTimer()
                }
            }
            ACTION_PLAY_PAUSE -> {
                isPlaying = !isPlaying
                isCurrentlyPlaying = isPlaying
                if (isPlaying) {
                    mainHandler.removeCallbacks(idleStopRunnable)
                    UnkisEngine.setPlayingFlag(true)
                } else {
                    UnkisEngine.setPlayingFlag(false)
                    if (!UnkisEngine.isAppInForeground) {
                        scheduleIdleTimer()
                    }
                }
                updateMediaSessionAndNotification()
                UnkisEngine.togglePlayPause()
            }
            ACTION_PREV -> {
                mainHandler.removeCallbacks(idleStopRunnable)
                UnkisEngine.skipPrevious()
            }
            ACTION_NEXT -> {
                mainHandler.removeCallbacks(idleStopRunnable)
                UnkisEngine.skipNext()
            }
            ACTION_STOP -> {
                val fromAppClose = intent.getBooleanExtra("from_app_close", false)
                stopAndClear(notifyWebView = !fromAppClose, forceDestroyWebView = false)
                return START_NOT_STICKY
            }
            else -> {
                val newTitle = intent.getStringExtra("title")?.takeIf { it.isNotBlank() } ?: currentTitle
                val newArtist = intent.getStringExtra("artist")?.takeIf { it.isNotBlank() } ?: "UNKIS Browser"
                val newPlaying = intent.getBooleanExtra("playing", true)
                val newArtworkUrl = intent.getStringExtra("artwork")?.trim().orEmpty()

                val metaUnchanged = hasStartedForeground &&
                    newTitle == currentTitle &&
                    newArtist == currentArtist &&
                    newPlaying == isPlaying &&
                    newArtworkUrl == requestedArtworkUrl
                if (metaUnchanged) return START_NOT_STICKY

                currentTitle = newTitle
                currentArtist = newArtist
                isPlaying = newPlaying
                isCurrentlyPlaying = newPlaying

                if (newPlaying) {
                    mainHandler.removeCallbacks(idleStopRunnable)
                } else if (!UnkisEngine.isAppInForeground) {
                    scheduleIdleTimer()
                }

                if (newArtworkUrl != requestedArtworkUrl) {
                    requestedArtworkUrl = newArtworkUrl
                    if (newArtworkUrl.isEmpty()) {
                        cachedArtworkUrl = ""
                        currentArtwork = null
                    } else if (newArtworkUrl != cachedArtworkUrl) {
                        currentArtwork = null
                        fetchArtworkAsync(newArtworkUrl)
                    }
                }

                updateMediaSessionAndNotification()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        UnkisEngine.beginTaskShutdown()
        stopAndClear(notifyWebView = false, forceDestroyWebView = true)
    }

    private fun scheduleIdleTimer() {
        mainHandler.removeCallbacks(idleStopRunnable)
        mainHandler.postDelayed(idleStopRunnable, IDLE_STOP_DELAY_MS)
    }

    private fun releaseMediaSessionSafely() {
        if (isSessionReleased) return
        isSessionReleased = true
        try {
            if (::mediaSession.isInitialized) {
                mediaSession.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_NONE, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                        .build()
                )
                mediaSession.setMetadata(null)
                mediaSession.isActive = false
                mediaSession.release()
            }
        } catch (_: Exception) {}
    }

    private fun stopAndClear(notifyWebView: Boolean, forceDestroyWebView: Boolean) {
        if (isStopping) return
        isStopping = true
        mainHandler.removeCallbacks(idleStopRunnable)
        if (notifyWebView) {
            if (forceDestroyWebView) {
                UnkisEngine.beginTaskShutdown()
            } else {
                UnkisEngine.onStoppedByService()
            }
        }
        isRunning = false
        hasStartedForeground = false
        isPlaying = false
        isCurrentlyPlaying = false
        requestedArtworkUrl = ""
        cachedArtworkUrl = ""
        currentArtwork = null
        releaseWakeLock()
        releaseMediaSessionSafely()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        } else {
            @Suppress("DEPRECATION")
            try { stopForeground(true) } catch (_: Exception) {}
        }
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.cancel(NOTIFICATION_ID)
            nm?.cancelAll()
        } catch (_: Exception) {}

        if (forceDestroyWebView || !UnkisEngine.hasHost) {
            UnkisEngine.destroyWebViewNow()
        }
        stopSelf()
    }

    private fun buildSmallLogoBitmap(): Bitmap? {
        return try {
            val size = 96
            val drawable = ContextCompat.getDrawable(this, R.mipmap.ic_launcher) ?: return null
            val src = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(src)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)

            val pixels = IntArray(size * size)
            src.getPixels(pixels, 0, size, 0, 0, size, size)

            val inset = size / 7
            val cornerOffsets = intArrayOf(
                inset * size + inset,
                inset * size + (size - 1 - inset),
                (size - 1 - inset) * size + inset,
                (size - 1 - inset) * size + (size - 1 - inset)
            )
            var cornerAlphaSum = 0
            var cornerLumSum = 0f
            for (idx in cornerOffsets) {
                val p = pixels[idx]
                val a = (p ushr 24) and 0xFF
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                cornerAlphaSum += a
                cornerLumSum += (0.299f * r + 0.587f * g + 0.114f * b)
            }
            val avgCornerAlpha = cornerAlphaSum / 4f
            val avgCornerLum = cornerLumSum / 4f

            val outAlpha = IntArray(size * size)
            var opaqueCount = 0
            for (i in pixels.indices) {
                val p = pixels[i]
                val a = ((p ushr 24) and 0xFF) / 255f
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                val lum = 0.299f * r + 0.587f * g + 0.114f * b

                val computed = when {
                    avgCornerAlpha > 180f && avgCornerLum > 175f -> {
                        (((222f - lum) / 115f).coerceIn(0f, 1f) * a)
                    }
                    avgCornerAlpha > 180f && avgCornerLum < 80f -> {
                        (((lum - 40f) / 120f).coerceIn(0f, 1f) * a)
                    }
                    else -> a
                }
                val ai = (computed * 255f).roundToInt().coerceIn(0, 255)
                outAlpha[i] = ai
                if (ai > 120) opaqueCount++
            }

            val coverage = opaqueCount.toFloat() / pixels.size.toFloat()
            if (coverage < 0.01f || coverage > 0.90f) {
                src.recycle()
                return null
            }

            val finalPixels = IntArray(size * size)
            val thicken = coverage < 0.22f
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val idx = y * size + x
                    var a = outAlpha[idx]
                    if (thicken && a < 255) {
                        if (x > 0) a = max(a, outAlpha[idx - 1])
                        if (x < size - 1) a = max(a, outAlpha[idx + 1])
                        if (y > 0) a = max(a, outAlpha[idx - size])
                        if (y < size - 1) a = max(a, outAlpha[idx + size])
                    }
                    finalPixels[idx] = (a shl 24) or 0x00FFFFFF
                }
            }

            src.recycle()
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
                setPixels(finalPixels, 0, size, 0, 0, size, size)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchArtworkAsync(url: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        artworkExecutor.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                if (conn.responseCode !in 200..299) return@execute

                val baos = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                val maxBytes = 1536 * 1024
                conn.inputStream.use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) return@execute
                        baos.write(buf, 0, read)
                    }
                }
                val bytes = baos.toByteArray()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@execute

                var sample = 1
                while (max(bounds.outWidth / sample, bounds.outHeight / sample) > 512) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@execute

                mainHandler.post {
                    if (isRunning && !isStopping && !UnkisEngine.isShuttingDown && url == requestedArtworkUrl) {
                        cachedArtworkUrl = url
                        currentArtwork = bmp
                        updateMediaSessionAndNotification()
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
    }

    private fun servicePending(requestCode: Int, actionStr: String): PendingIntent {
        val intent = Intent(this, MediaPlaybackService::class.java).apply {
            action = actionStr
        }
        return PendingIntent.getService(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun updateMediaSessionAndNotification() {
        if (isStopping || UnkisEngine.isShuttingDown || isSessionReleased) return
        try {
            if (isPlaying) {
                if (wakeLock?.isHeld == false) wakeLock?.acquire(4 * 60 * 60 * 1000L)
            } else {
                releaseWakeLock()
            }
        } catch (_: Exception) {}

        val state = if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val stopCustomAction = PlaybackState.CustomAction.Builder(
            ACTION_CUSTOM_STOP,
            "Stop",
            android.R.drawable.ic_menu_close_clear_cancel
        ).build()

        mediaSession.isActive = true
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_STOP
                )
                .addCustomAction(stopCustomAction)
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                .build()
        )

        val metaBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, currentArtist)
        currentArtwork?.let { bmp ->
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, bmp)
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, bmp)
        }
        mediaSession.setMetadata(metaBuilder.build())

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 10, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevPending = servicePending(20, ACTION_PREV)
        val togglePending = servicePending(21, ACTION_PLAY_PAUSE)
        val nextPending = servicePending(22, ACTION_NEXT)
        val stopPending = servicePending(23, ACTION_STOP)

        val toggleIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val toggleLabel = if (isPlaying) "Pause" else "Play"

        val buildNotification: (Boolean) -> Notification = { useCustomLogo ->
            val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

            if (useCustomLogo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && smallLogoIcon != null) {
                b.setSmallIcon(smallLogoIcon)
            } else {
                b.setSmallIcon(android.R.drawable.ic_media_play)
            }

            b.setContentTitle(currentTitle)
                .setContentText(currentArtist)
                .setContentIntent(openPending)
                .setDeleteIntent(stopPending)
                .setColor(Color.parseColor("#0D0D0F"))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setOnlyAlertOnce(true)
                .setOngoing(isPlaying)
                .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Previous", prevPending).build())
                .addAction(Notification.Action.Builder(toggleIcon, toggleLabel, togglePending).build())
                .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Next", nextPending).build())
                .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending).build())
                .setStyle(
                    Notification.MediaStyle()
                        .setMediaSession(mediaSession.sessionToken)
                        .setShowActionsInCompactView(0, 1, 2)
                )

            currentArtwork?.let { b.setLargeIcon(it) }
            b.build()
        }

        try {
            val n = buildNotification(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
            hasStartedForeground = true
        } catch (_: Exception) {
            try {
                val fallback = buildNotification(false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, fallback, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                } else {
                    startForeground(NOTIFICATION_ID, fallback)
                }
                hasStartedForeground = true
            } catch (_: Exception) {}
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Media Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background audio and media player controls"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(idleStopRunnable)
        isRunning = false
        isCurrentlyPlaying = false
        hasStartedForeground = false
        currentArtwork = null
        cachedArtworkUrl = ""
        requestedArtworkUrl = ""
        artworkExecutor.shutdownNow()
        releaseWakeLock()
        releaseMediaSessionSafely()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        } else {
            @Suppress("DEPRECATION")
            try { stopForeground(true) } catch (_: Exception) {}
        }
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

// Custom WebView: stays visible for background audio ONLY while media plays; saves power when idle
class BackgroundWebView(context: Context) : WebView(context) {
    @Volatile
    var allowBackgroundPlay = false

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (allowBackgroundPlay) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }
}

class MainActivity : AppCompatActivity(), UnkisEngine.HostCallback {

    private lateinit var rootLayout: FrameLayout
    private lateinit var webView: BackgroundWebView
    private lateinit var urlScreen: LinearLayout
    private lateinit var urlInput: EditText
    private lateinit var tabOverlay: LinearLayout
    private lateinit var overlayHintText: TextView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var scaleDetector: ScaleGestureDetector

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var isZoomedToFill = false
    private var isAppInForeground = false
    private var lastOrientation = Configuration.ORIENTATION_PORTRAIT
    private var needsResizeDispatch = false

    private val tabCards = ArrayList<LinearLayout>(3)
    private val tabLabels = ArrayList<TextView>(3)
    private val tabTitles = ArrayList<TextView>(3)

    private val handler = Handler(Looper.getMainLooper())
    private var isOverlayOpen = false
    private var highlightedTab = 0
    private var overlayActionMode = 0 // 0 = Switch/Open, 1 = Reset (locked), 2 = Cancel
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var overlayStartY = 0f
    private var tabAnchorX = 0f
    private var tabAnchorY = 0f
    private var holdSlopPx = 70f
    private var cancelDeltaYPx = 340f
    private var resetDeltaYPx = 320f
    private var upwardLockDeltaYPx = 130f
    private var tabHysteresisPx = 30f
    private var modeHysteresisPx = 100f
    private var longPressRunnable: Runnable? = null

    private var isTwoFingerHoldActive = false
    private var suppressTouchUntilUp = false
    private var twoFingerHoldRunnable: Runnable? = null
    private var twoFingerStartX0 = 0f
    private var twoFingerStartY0 = 0f
    private var twoFingerStartX1 = 0f
    private var twoFingerStartY1 = 0f

    private val layoutResetRunnable = Runnable {
        resetLayoutAndInsets()
        if (needsResizeDispatch && customView == null && ::webView.isInitialized && webView.visibility == View.VISIBLE) {
            needsResizeDispatch = false
            try {
                webView.evaluateJavascript("window.dispatchEvent(new Event('resize'));", null)
            } catch (_: Exception) {}
        }
    }
    private val layoutResetLateRunnable = Runnable { resetLayoutAndInsets() }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        holdSlopPx = max(touchSlop * 2.2f, dp(24f))
        cancelDeltaYPx = dp(130f)
        resetDeltaYPx = dp(125f)
        upwardLockDeltaYPx = dp(50f)
        tabHysteresisPx = dp(12f)
        modeHysteresisPx = dp(40f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        lastOrientation = resources.configuration.orientation

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
        }

        window.decorView.setBackgroundColor(Color.parseColor("#0D0D0F"))
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.parseColor("#0D0D0F")
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.parseColor("#0D0D0F")

        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (customView != null) {
                    if (detector.scaleFactor > 1.05f && !isZoomedToFill) {
                        setFullscreenZoom(true)
                    } else if (detector.scaleFactor < 0.95f && isZoomedToFill) {
                        setFullscreenZoom(false)
                    }
                    return true
                }
                return false
            }
        })

        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0D0D0F"))
        }

        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }

        val resumedLive = UnkisEngine.attachHost(this, this)
        webView = UnkisEngine.webView!!
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.translationX = 0f
        webView.translationY = 0f

        setupUrlScreen()
        setupTabOverlay()

        rootLayout.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        rootLayout.addView(
            urlScreen,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        rootLayout.addView(
            fullscreenContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        rootLayout.addView(
            tabOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootLayout)

        setupWindowInsets()
        updateSystemBars(customView != null)

        if (resumedLive) {
            urlScreen.visibility = View.GONE
            webView.visibility = View.VISIBLE
            updateKeepScreenOn()
        } else {
            openTab(UnkisEngine.activeTab, freshStart = true)
        }
    }

    override fun onMediaPlayingChanged(playing: Boolean) {
        updateKeepScreenOn()
    }

    override fun onShowFullscreen(view: View?, callback: WebChromeClient.CustomViewCallback?) {
        if (customView != null) {
            callback?.onCustomViewHidden()
            return
        }
        longPressRunnable?.let { handler.removeCallbacks(it) }
        cancelTwoFingerHold()
        if (isOverlayOpen) {
            isOverlayOpen = false
            setOverlayGestureExclusion(false, 0f)
            tabOverlay.visibility = View.GONE
        }
        customView = view
        customViewCallback = callback
        isZoomedToFill = false
        fullscreenContainer.removeAllViews()
        fullscreenContainer.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        fullscreenContainer.visibility = View.VISIBLE
        webView.visibility = View.GONE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        updateSystemBars(true)
        updateKeepScreenOn()
        ViewCompat.requestApplyInsets(rootLayout)
    }

    override fun onHideFullscreen() {
        hideFullscreen()
    }

    override fun getOrientation(): Int = resources.configuration.orientation

    override fun getDisplayMetrics(): android.util.DisplayMetrics = resources.displayMetrics

    private fun updateKeepScreenOn() {
        val keepOn = isAppInForeground && UnkisEngine.isVideoPlaying
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun setOverlayGestureExclusion(enabled: Boolean, centerY: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (!::rootLayout.isInitialized) return
        if (!enabled) {
            ViewCompat.setSystemGestureExclusionRects(rootLayout, emptyList())
            return
        }
        val w = rootLayout.width
        val h = rootLayout.height
        if (w <= 0 || h <= 0) return
        val halfBand = dp(90f).roundToInt()
        val edgeWidth = dp(48f).roundToInt()
        val cy = centerY.roundToInt().coerceIn(halfBand, max(halfBand, h - halfBand))
        val top = (cy - halfBand).coerceAtLeast(0)
        val bottom = (cy + halfBand).coerceAtMost(h)
        ViewCompat.setSystemGestureExclusionRects(
            rootLayout,
            listOf(
                Rect(0, top, edgeWidth.coerceAtMost(w), bottom),
                Rect((w - edgeWidth).coerceAtLeast(0), top, w, bottom)
            )
        )
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, windowInsets ->
            findViewById<View>(android.R.id.content)?.setPadding(0, 0, 0, 0)
            window.decorView.setPadding(0, 0, 0, 0)

            val sysBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())

            val isFullscreen = customView != null
            val isPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

            if (isFullscreen) {
                view.setPadding(0, 0, 0, 0)
            } else {
                val leftPad = if (isPortrait) 0 else max(sysBars.left, cutout.left)
                val rightPad = if (isPortrait) 0 else max(sysBars.right, cutout.right)
                val topPad = max(sysBars.top, cutout.top)
                val bottomPad = max(sysBars.bottom, ime.bottom)
                view.setPadding(leftPad, topPad, rightPad, bottomPad)
            }

            val consumedTypes = WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime()
            WindowInsetsCompat.Builder(windowInsets)
                .setInsets(consumedTypes, Insets.NONE)
                .build()
        }
        ViewCompat.requestApplyInsets(rootLayout)
    }

    private fun resetLayoutAndInsets() {
        try {
            window.decorView.setPadding(0, 0, 0, 0)
            findViewById<View>(android.R.id.content)?.setPadding(0, 0, 0, 0)
            if (customView == null && ::webView.isInitialized) {
                webView.translationX = 0f
                webView.translationY = 0f
                webView.scrollTo(0, webView.scrollY)
            }
            ViewCompat.requestApplyInsets(rootLayout)
            rootLayout.requestLayout()
            if (::webView.isInitialized) webView.requestLayout()
        } catch (_: Exception) {}
    }

    private fun scheduleLayoutReset() {
        handler.removeCallbacks(layoutResetRunnable)
        handler.removeCallbacks(layoutResetLateRunnable)
        resetLayoutAndInsets()
        handler.postDelayed(layoutResetRunnable, 200L)
        handler.postDelayed(layoutResetLateRunnable, 450L)
    }

    private fun setFullscreenZoom(fill: Boolean) {
        isZoomedToFill = fill
        val view = customView ?: return
        if (fill) {
            val dm = resources.displayMetrics
            val screenRatio = max(dm.widthPixels, dm.heightPixels).toFloat() /
                min(dm.widthPixels, dm.heightPixels).toFloat()
            val scale = (screenRatio / (16f / 9f)).coerceAtLeast(1.18f)
            view.animate().scaleX(scale).scaleY(scale).setDuration(150).start()
            Toast.makeText(this, "Fill to Screen", Toast.LENGTH_SHORT).show()
        } else {
            view.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
            Toast.makeText(this, "Original Size", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleDesktopMode() {
        val active = UnkisEngine.activeTab
        val newMode = !UnkisEngine.desktopMode[active]
        UnkisEngine.desktopMode[active] = newMode
        UnkisEngine.saveState()
        vibrateDouble()
        Toast.makeText(
            this,
            if (newMode) "Desktop Mode: ON" else "Desktop Mode: OFF",
            Toast.LENGTH_SHORT
        ).show()

        UnkisEngine.applyDesktopSettings(newMode)
        if (webView.visibility == View.VISIBLE) {
            var currentUrl = webView.url ?: UnkisEngine.tabUrls[active]
            if (currentUrl.isNotEmpty() && currentUrl != "about:blank") {
                currentUrl = UnkisEngine.switchMobileDesktopUrl(currentUrl, newMode)
                UnkisEngine.tabUrls[active] = currentUrl
                UnkisEngine.saveState()
                webView.setInitialScale(0)
                webView.scrollTo(0, 0)
                webView.loadUrl(currentUrl)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun updateSystemBars(isFullscreen: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (isFullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            window.statusBarColor = Color.parseColor("#0D0D0F")
            window.navigationBarColor = Color.parseColor("#0D0D0F")
        }
        ViewCompat.requestApplyInsets(rootLayout)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val orientationChanged = newConfig.orientation != lastOrientation
        lastOrientation = newConfig.orientation
        updateSystemBars(customView != null)
        if (orientationChanged && UnkisEngine.desktopMode[UnkisEngine.activeTab] && webView.visibility == View.VISIBLE) {
            val isLand = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            webView.evaluateJavascript(
                "window._unkisUpdateDesktopScale && window._unkisUpdateDesktopScale($isLand);",
                null
            )
        }
        if (orientationChanged) {
            needsResizeDispatch = true
        }
        scheduleLayoutReset()
    }

    override fun onResume() {
        super.onResume()
        isAppInForeground = true
        UnkisEngine.setAppInForeground(true)
        MediaPlaybackService.cancelIdleStop(applicationContext)
        updateKeepScreenOn()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (::webView.isInitialized && webView.visibility == View.VISIBLE) {
            UnkisEngine.pushMediaStateNow()
        }
    }

    override fun onPause() {
        isAppInForeground = false
        UnkisEngine.setAppInForeground(false)
        updateKeepScreenOn()
        if (!MediaPlaybackService.isCurrentlyPlaying && !UnkisEngine.isVideoPlaying) {
            MediaPlaybackService.scheduleIdleStop(applicationContext)
        }
        try {
            CookieManager.getInstance().flush()
        } catch (_: Exception) {}
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::webView.isInitialized && customView == null && !UnkisEngine.isVideoPlaying &&
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) {
            try {
                webView.clearCache(false)
            } catch (_: Exception) {}
        }
    }

    private fun hideFullscreen() {
        if (customView == null) return
        customView?.scaleX = 1f
        customView?.scaleY = 1f
        isZoomedToFill = false
        fullscreenContainer.removeAllViews()
        fullscreenContainer.visibility = View.GONE
        customViewCallback?.onCustomViewHidden()
        customView = null
        customViewCallback = null
        webView.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        updateSystemBars(false)
        updateKeepScreenOn()
        needsResizeDispatch = true
        scheduleLayoutReset()
    }

    private fun setupUrlScreen() {
        urlScreen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0D0D0F"))
            setPadding(48, 0, 48, 0)
            visibility = View.GONE
        }

        val barContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(40, 16, 16, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1C22"))
                cornerRadius = 100f
                setStroke(2, Color.parseColor("#33333D"))
            }
        }

        urlInput = EditText(this).apply {
            hint = "Enter your URL"
            setHintTextColor(Color.parseColor("#8E8E98"))
            setTextColor(Color.WHITE)
            textSize = 16f
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    submitUrl()
                    true
                } else false
            }
        }

        val addBtn = TextView(this).apply {
            text = "+"
            textSize = 24f
            setTextColor(Color.parseColor("#0D0D0F"))
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E8E8EE"))
                shape = GradientDrawable.OVAL
            }
            layoutParams = LinearLayout.LayoutParams(105, 105)
            setOnClickListener { submitUrl() }
        }

        barContainer.addView(urlInput)
        barContainer.addView(addBtn)
        urlScreen.addView(barContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun submitUrl() {
        var input = urlInput.text.toString().trim()
        if (input.isEmpty()) return
        if (!input.startsWith("http://") && !input.startsWith("https://")) {
            input = if (input.contains(".")) "https://$input"
            else "https://www.google.com/search?q=${Uri.encode(input)}"
        }
        hideKeyboard()
        val active = UnkisEngine.activeTab
        UnkisEngine.tabUrls[active] = input
        UnkisEngine.tabNames[active] = Uri.parse(input).host ?: "Loading..."
        urlInput.text.clear()
        UnkisEngine.saveState()
        openTab(active, freshStart = false)
    }

    private fun setupTabOverlay() {
        tabOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F20D0D0F"))
            setPadding(40, 120, 40, 80)
            visibility = View.GONE
        }

        val heading = TextView(this).apply {
            text = "Select your tab"
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(12, 0, 0, 140)
        }

        val cardsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 520
            )
        }

        for (i in 0..2) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(20, 20, 20, 20)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    setMargins(12, 0, 12, 0)
                }
            }

            val labelTv = TextView(this).apply {
                text = "TAB ${i + 1}"
                textSize = 11f
                setTextColor(Color.parseColor("#8E8E98"))
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, 0, 0, 16)
            }

            val titleTv = TextView(this).apply {
                text = UnkisEngine.tabNames[i]
                textSize = 17f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }

            card.addView(labelTv)
            card.addView(titleTv)
            tabCards.add(card)
            tabLabels.add(labelTv)
            tabTitles.add(titleTv)
            cardsRow.addView(card)
        }

        overlayHintText = TextView(this).apply {
            text = "Slide Left/Right • Pull Up: Reset • 2-Finger Hold (2s): Desktop"
            textSize = 12.5f
            setTextColor(Color.parseColor("#B0B0BC"))
            gravity = Gravity.CENTER
            setPadding(0, 60, 0, 0)
        }

        tabOverlay.addView(heading)
        tabOverlay.addView(cardsRow)
        tabOverlay.addView(overlayHintText)
    }

    private fun resolveTabAtRawX(rawX: Float, currentTab: Int, useHysteresis: Boolean): Int {
        val loc = IntArray(2)
        val mid01: Float
        val mid12: Float
        if (tabCards.size == 3 && tabCards[0].width > 0 && tabCards[2].width > 0) {
            tabCards[0].getLocationOnScreen(loc)
            val c0 = loc[0] + tabCards[0].width / 2f
            tabCards[1].getLocationOnScreen(loc)
            val c1 = loc[0] + tabCards[1].width / 2f
            tabCards[2].getLocationOnScreen(loc)
            val c2 = loc[0] + tabCards[2].width / 2f
            mid01 = (c0 + c1) / 2f
            mid12 = (c1 + c2) / 2f
        } else {
            val w = resources.displayMetrics.widthPixels.coerceAtLeast(1).toFloat()
            mid01 = w / 3f
            mid12 = (w * 2f) / 3f
        }

        if (!useHysteresis) {
            return when {
                rawX < mid01 -> 0
                rawX < mid12 -> 1
                else -> 2
            }
        }

        val h = tabHysteresisPx
        return when (currentTab) {
            0 -> when {
                rawX > mid12 + h -> 2
                rawX > mid01 + h -> 1
                else -> 0
            }
            1 -> when {
                rawX < mid01 - h -> 0
                rawX > mid12 + h -> 2
                else -> 1
            }
            else -> when {
                rawX < mid01 - h -> 0
                rawX < mid12 - h -> 1
                else -> 2
            }
        }
    }

    private fun updateOverlayUI() {
        for (i in 0..2) {
            val pcTag = if (UnkisEngine.desktopMode[i]) " [PC]" else ""
            tabTitles[i].text = if (UnkisEngine.tabUrls[i].isEmpty()) "Empty Tab$pcTag" else "${UnkisEngine.tabNames[i]}$pcTag"
            val isSelected = (i == highlightedTab)
            val bgColor = when {
                overlayActionMode == 2 -> "#121216"
                isSelected && overlayActionMode == 1 -> "#3D1D22"
                isSelected -> "#26262F"
                else -> "#16161C"
            }
            val strokeColor = when {
                overlayActionMode == 2 -> "#26262E"
                isSelected && overlayActionMode == 1 -> "#FF5A67"
                isSelected -> "#FFFFFF"
                else -> "#2A2A33"
            }
            val labelColor = when {
                isSelected && overlayActionMode == 1 -> "#FF9BA3"
                isSelected && overlayActionMode != 2 -> "#D8D8E4"
                else -> "#7E7E8A"
            }
            tabLabels[i].setTextColor(Color.parseColor(labelColor))
            tabCards[i].background = GradientDrawable().apply {
                setColor(Color.parseColor(bgColor))
                cornerRadius = 36f
                setStroke(if (isSelected && overlayActionMode != 2) 4 else 2, Color.parseColor(strokeColor))
            }
            val scale = when {
                overlayActionMode == 2 -> 0.94f
                isSelected -> 1.05f
                else -> 0.96f
            }
            tabCards[i].scaleX = scale
            tabCards[i].scaleY = scale
        }

        overlayHintText.text = when (overlayActionMode) {
            1 -> "Release to RESET Tab ${highlightedTab + 1} (Locked)"
            2 -> "Release to CANCEL"
            else -> "Release to open Tab ${highlightedTab + 1} • Pull Up: Reset • Pull Down: Cancel"
        }
    }

    private fun cancelTwoFingerHold() {
        twoFingerHoldRunnable?.let { handler.removeCallbacks(it) }
        isTwoFingerHoldActive = false
    }

    private fun getRawCoordsForPointer(ev: MotionEvent, pointerId: Int): Pair<Float, Float> {
        val idx = ev.findPointerIndex(pointerId)
        if (idx < 0 || idx == 0) return ev.rawX to ev.rawY
        val offX = ev.rawX - ev.x
        val offY = ev.rawY - ev.y
        return (ev.getX(idx) + offX) to (ev.getY(idx) + offY)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (customView != null && ev.pointerCount >= 2) {
            longPressRunnable?.let { handler.removeCallbacks(it) }
            cancelTwoFingerHold()
            scaleDetector.onTouchEvent(ev)
            return true
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                suppressTouchUntilUp = false
                cancelTwoFingerHold()
                activePointerId = ev.getPointerId(0)
                downX = ev.rawX
                downY = ev.rawY
                lastRawX = downX
                lastRawY = downY
                longPressRunnable?.let { handler.removeCallbacks(it) }
                longPressRunnable = Runnable {
                    isOverlayOpen = true
                    highlightedTab = UnkisEngine.activeTab
                    overlayActionMode = 0
                    overlayStartY = lastRawY
                    tabAnchorX = lastRawX
                    tabAnchorY = lastRawY

                    val now = SystemClock.uptimeMillis()
                    val cancelEv = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                    super.dispatchTouchEvent(cancelEv)
                    cancelEv.recycle()

                    setOverlayGestureExclusion(true, overlayStartY)
                    vibrateShort()
                    updateOverlayUI()
                    tabOverlay.visibility = View.VISIBLE
                }
                handler.postDelayed(longPressRunnable!!, 2000L)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (isOverlayOpen) return true
                longPressRunnable?.let { handler.removeCallbacks(it) }
                if (ev.pointerCount == 2 && customView == null && !suppressTouchUntilUp) {
                    cancelTwoFingerHold()
                    isTwoFingerHoldActive = true
                    twoFingerStartX0 = ev.getX(0)
                    twoFingerStartY0 = ev.getY(0)
                    twoFingerStartX1 = ev.getX(1)
                    twoFingerStartY1 = ev.getY(1)
                    twoFingerHoldRunnable = Runnable {
                        if (isTwoFingerHoldActive && !isOverlayOpen && customView == null) {
                            isTwoFingerHoldActive = false
                            suppressTouchUntilUp = true
                            val now = SystemClock.uptimeMillis()
                            val cancelEv = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                            super.dispatchTouchEvent(cancelEv)
                            cancelEv.recycle()
                            toggleDesktopMode()
                        }
                    }
                    handler.postDelayed(twoFingerHoldRunnable!!, 2000L)
                } else {
                    cancelTwoFingerHold()
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (suppressTouchUntilUp) return true

                if (isTwoFingerHoldActive) {
                    if (ev.pointerCount != 2 ||
                        abs(ev.getX(0) - twoFingerStartX0) > holdSlopPx ||
                        abs(ev.getY(0) - twoFingerStartY0) > holdSlopPx ||
                        abs(ev.getX(1) - twoFingerStartX1) > holdSlopPx ||
                        abs(ev.getY(1) - twoFingerStartY1) > holdSlopPx
                    ) {
                        cancelTwoFingerHold()
                    }
                }

                val (curX, curY) = getRawCoordsForPointer(ev, activePointerId)
                lastRawX = curX
                lastRawY = curY

                if (!isOverlayOpen) {
                    if (abs(curX - downX) > holdSlopPx || abs(curY - downY) > holdSlopPx) {
                        longPressRunnable?.let { handler.removeCallbacks(it) }
                    }
                } else {
                    val deltaY = curY - overlayStartY
                    val prevMode = overlayActionMode
                    val oldTab = highlightedTab

                    val newMode = when {
                        deltaY > cancelDeltaYPx -> 2
                        deltaY < -resetDeltaYPx -> 1
                        prevMode == 1 && deltaY <= -resetDeltaYPx + modeHysteresisPx -> 1
                        prevMode == 2 && deltaY >= cancelDeltaYPx - modeHysteresisPx -> 2
                        else -> 0
                    }

                    if (prevMode == 1 && newMode == 0) {
                        tabAnchorX = curX
                        tabAnchorY = curY
                    }

                    val newTab = if (newMode == 1) {
                        oldTab
                    } else {
                        val upwardPull = (curY - tabAnchorY) < -upwardLockDeltaYPx &&
                            abs(curY - tabAnchorY) > abs(curX - tabAnchorX) * 1.15f
                        if (upwardPull) {
                            oldTab
                        } else {
                            resolveTabAtRawX(curX, oldTab, useHysteresis = true)
                        }
                    }

                    if (newTab != oldTab) {
                        highlightedTab = newTab
                        tabAnchorX = curX
                        tabAnchorY = curY
                    }
                    if (newMode != prevMode) {
                        overlayActionMode = newMode
                        if (newMode == 1) vibrateTick()
                    }
                    if (newTab != oldTab || newMode != prevMode) {
                        updateOverlayUI()
                    }
                    return true
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                cancelTwoFingerHold()
                if (suppressTouchUntilUp || isOverlayOpen) return true
            }

            MotionEvent.ACTION_UP -> {
                longPressRunnable?.let { handler.removeCallbacks(it) }
                cancelTwoFingerHold()
                if (suppressTouchUntilUp) {
                    suppressTouchUntilUp = false
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    return true
                }
                if (isOverlayOpen) {
                    val finalTab = highlightedTab
                    val finalMode = overlayActionMode

                    isOverlayOpen = false
                    overlayActionMode = 0
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    setOverlayGestureExclusion(false, 0f)
                    tabOverlay.visibility = View.GONE

                    when (finalMode) {
                        2 -> return true
                        1 -> {
                            if (customView != null) hideFullscreen()
                            UnkisEngine.activeTab = finalTab
                            UnkisEngine.tabUrls[finalTab] = ""
                            UnkisEngine.tabNames[finalTab] = "Empty Tab"
                            UnkisEngine.desktopMode[finalTab] = false
                            UnkisEngine.saveState()
                            openTab(finalTab, freshStart = false)
                            Toast.makeText(this, "Tab ${finalTab + 1} cleared", Toast.LENGTH_SHORT).show()
                        }
                        else -> {
                            if (UnkisEngine.activeTab != finalTab) {
                                if (customView != null) hideFullscreen()
                                UnkisEngine.activeTab = finalTab
                                UnkisEngine.saveState()
                                openTab(finalTab, freshStart = false)
                            }
                        }
                    }
                    return true
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }

            MotionEvent.ACTION_CANCEL -> {
                longPressRunnable?.let { handler.removeCallbacks(it) }
                cancelTwoFingerHold()
                suppressTouchUntilUp = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                if (isOverlayOpen) {
                    isOverlayOpen = false
                    overlayActionMode = 0
                    setOverlayGestureExclusion(false, 0f)
                    tabOverlay.visibility = View.GONE
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun openTab(index: Int, freshStart: Boolean) {
        UnkisEngine.applyDesktopSettings(UnkisEngine.desktopMode[index])
        UnkisEngine.setPlayingFlag(false)
        updateKeepScreenOn()
        val url = UnkisEngine.tabUrls[index]
        webView.stopLoading()
        if (url.isEmpty()) {
            MediaPlaybackService.stopFromApp(applicationContext)
            webView.loadUrl("about:blank")
            webView.visibility = View.GONE
            urlScreen.visibility = View.VISIBLE
        } else {
            MediaPlaybackService.stopFromApp(applicationContext)
            urlScreen.visibility = View.GONE
            webView.visibility = View.VISIBLE
            webView.setInitialScale(0)
            webView.scrollTo(0, 0)
            val targetUrl = if (freshStart) UnkisEngine.getRootUrl(url) else url
            webView.loadUrl(targetUrl)
        }
    }

    private fun vibrateTick() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(25)
        }
    }

    private fun vibrateShort() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(50)
        }
    }

    private fun vibrateDouble() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        val pattern = longArrayOf(0, 35, 50, 45)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(pattern, -1)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customView != null -> hideFullscreen()
            webView.visibility == View.VISIBLE && webView.canGoBack() -> webView.goBack()
            else -> super.onBackPressed()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            updateSystemBars(customView != null)
            resetLayoutAndInsets()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(layoutResetRunnable)
        handler.removeCallbacks(layoutResetLateRunnable)
        longPressRunnable?.let { handler.removeCallbacks(it) }
        cancelTwoFingerHold()
        setOverlayGestureExclusion(false, 0f)

        if (customView != null) {
            hideFullscreen()
        }

        val mediaPlayingNow = UnkisEngine.isVideoPlaying || MediaPlaybackService.isCurrentlyPlaying
        val keepAlive = !UnkisEngine.isShuttingDown &&
            (isChangingConfigurations || (!isFinishing && mediaPlayingNow && MediaPlaybackService.isRunning))

        if (!keepAlive) {
            MediaPlaybackService.stopFromApp(applicationContext)
        }
        UnkisEngine.detachHost(keepWebViewAlive = keepAlive)
        super.onDestroy()
    }
}
