package com.albarokah.cbt

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.ceil

class MainActivity : AppCompatActivity() {

    private val examUrl = "http://192.168.1.2/cbt"
    private lateinit var webView: WebView

    private var isVolumeLocked = false
    private var isExamSessionActive = false
    private var hasLoadError = false
    private var isPinnedByApp = false
    private var wasPinnedBeforeDisconnect = false
    private var isNetworkConnected = true

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.examWebView)
        setupWebView()
        registerNetworkMonitor()
        applyImmersiveFullscreen()

        isNetworkConnected = checkCurrentNetworkConnected()
        if (isNetworkConnected) {
            startExamScreenPinning()
            webView.loadUrl(examUrl)
        } else {
            releaseExamScreenPinning()
            showCustomErrorPage()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = "$userAgentString AlBarokahCBTAndroid/1.0"
        }

        webView.addJavascriptInterface(AndroidExamBridge(this), "AndroidExam")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.grant(request.resources)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val targetUrl = request?.url?.toString() ?: return false

                // Lepas semat otomatis jika siswa keluar ke halaman hasil ujian atau login
                if (targetUrl.contains("hasil_ujian.php", ignoreCase = true) ||
                    targetUrl.contains("login.php", ignoreCase = true)
                ) {
                    isExamSessionActive = false
                    isVolumeLocked = false
                    wasPinnedBeforeDisconnect = false
                    releaseExamScreenPinning()
                }

                hasLoadError = false
                view?.loadUrl(targetUrl)
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (url != null && !url.startsWith("data:")) {
                    hasLoadError = false
                }
                if (url != null && (
                        url.contains("hasil_ujian.php", ignoreCase = true) ||
                        url.contains("login.php", ignoreCase = true)
                    )
                ) {
                    isExamSessionActive = false
                    isVolumeLocked = false
                    wasPinnedBeforeDisconnect = false
                    releaseExamScreenPinning()
                }
                applyImmersiveFullscreen()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                applyImmersiveFullscreen()

                val isErrorPage = url?.startsWith("data:text/html") == true
                val isExitPage = url != null && (
                    url.contains("hasil_ujian.php", ignoreCase = true) ||
                    url.contains("login.php", ignoreCase = true)
                )

                if (isExitPage) {
                    isExamSessionActive = false
                    isVolumeLocked = false
                    releaseExamScreenPinning()
                    return
                }

                if (!isErrorPage && isNetworkConnected) {
                    if (wasPinnedBeforeDisconnect || isExamSessionActive || !isScreenPinned()) {
                        startExamScreenPinning()
                        wasPinnedBeforeDisconnect = false
                    }
                }

                if (isVolumeLocked) {
                    enforceVolumeCap60()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    if (isScreenPinned()) {
                        wasPinnedBeforeDisconnect = true
                    }
                    releaseExamScreenPinning()
                    showCustomErrorPage()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onReceivedError(
                view: WebView?,
                errorCode: Int,
                description: String?,
                failingUrl: String?
            ) {
                if (isScreenPinned()) {
                    wasPinnedBeforeDisconnect = true
                }
                releaseExamScreenPinning()
                showCustomErrorPage()
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 500) {
                    if (isScreenPinned()) {
                        wasPinnedBeforeDisconnect = true
                    }
                    releaseExamScreenPinning()
                    showCustomErrorPage()
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
                if (isScreenPinned()) {
                    wasPinnedBeforeDisconnect = true
                }
                releaseExamScreenPinning()
                showCustomErrorPage()
            }
        }
    }

    private fun checkCurrentNetworkConnected(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } else {
            @Suppress("DEPRECATION")
            val info = cm.activeNetworkInfo
            info != null && info.isConnected
        }
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        connectivityManager = cm

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runOnUiThread {
                        isNetworkConnected = true
                        if (hasLoadError) {
                            hasLoadError = false
                            webView.loadUrl(examUrl)
                        } else if (isExamSessionActive || wasPinnedBeforeDisconnect) {
                            startExamScreenPinning()
                            wasPinnedBeforeDisconnect = false
                        }
                    }
                }

                override fun onLost(network: Network) {
                    runOnUiThread {
                        val stillConnected = checkCurrentNetworkConnected()
                        if (!stillConnected) {
                            isNetworkConnected = false
                            if (isScreenPinned()) {
                                wasPinnedBeforeDisconnect = true
                            }
                            releaseExamScreenPinning()
                            showCustomErrorPage()
                        }
                    }
                }
            }
            networkCallback = callback
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            try {
                cm.registerNetworkCallback(request, callback)
            } catch (_: Exception) {
            }
        }
    }

    private fun showCustomErrorPage() {
        if (hasLoadError) return
        hasLoadError = true
        releaseExamScreenPinning()

        val errorHtml = """
            <!DOCTYPE html>
            <html lang="id">
            <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0, user-scalable=no">
                <style>
                    * { box-sizing: border-box; margin: 0; padding: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }
                    body {
                        min-height: 100vh;
                        display: flex;
                        align-items: center;
                        justify-content: center;
                        background: #0b0d14;
                        color: #f1f5f9;
                        padding: 24px;
                    }
                    .card {
                        width: 100%;
                        max-width: 400px;
                        background: rgba(24, 28, 42, 0.94);
                        border: 1px solid rgba(255, 255, 255, 0.1);
                        border-radius: 22px;
                        padding: 32px 24px;
                        text-align: center;
                        box-shadow: 0 18px 40px rgba(0, 0, 0, 0.55);
                    }
                    .icon-wrap {
                        width: 68px;
                        height: 68px;
                        margin: 0 auto 18px;
                        border-radius: 50%;
                        background: rgba(245, 158, 11, 0.14);
                        border: 1px solid rgba(245, 158, 11, 0.35);
                        display: flex;
                        align-items: center;
                        justify-content: center;
                        font-size: 32px;
                    }
                    h2 {
                        font-size: 1.25rem;
                        font-weight: 700;
                        margin-bottom: 10px;
                        color: #ffffff;
                    }
                    p {
                        font-size: 0.92rem;
                        line-height: 1.6;
                        color: #cbd5e1;
                        margin-bottom: 22px;
                    }
                    .tips {
                        text-align: left;
                        background: rgba(255, 255, 255, 0.04);
                        border-radius: 14px;
                        padding: 14px 16px;
                        margin-bottom: 24px;
                        font-size: 0.84rem;
                        color: #94a3b8;
                        line-height: 1.65;
                    }
                    .btn-retry {
                        width: 100%;
                        padding: 14px 20px;
                        border: none;
                        border-radius: 14px;
                        font-size: 0.98rem;
                        font-weight: 700;
                        color: #0b0d14;
                        background: linear-gradient(135deg, #22c55e, #eab308);
                        cursor: pointer;
                    }
                    .btn-retry:active {
                        transform: scale(0.98);
                    }
                </style>
            </head>
            <body>
                <div class="card">
                    <div class="icon-wrap">📶</div>
                    <h2>Koneksi ke Jaringan Terputus</h2>
                    <p>Perangkat terputus dari jaringan akses poin atau server ujian. Semat layar dilepas sementara agar Anda dapat memeriksa koneksi.</p>
                    <div class="tips">
                        • Pastikan Wi-Fi perangkat terhubung kembali ke akses poin ruang ujian.<br>
                        • Setelah tersambung, halaman ujian akan dimuat dan disematkan otomatis.<br>
                        • Hubungi pengawas atau proktor ujian jika gangguan berlanjut.
                    </div>
                    <button class="btn-retry" onclick="AndroidExam.reloadExam()">Sambungkan &amp; Muat Ulang</button>
                </div>
            </body>
            </html>
        """.trimIndent()

        webView.stopLoading()
        webView.loadDataWithBaseURL(null, errorHtml, "text/html", "UTF-8", null)
    }

    private fun applyImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
    }

    private fun isScreenPinned(): Boolean {
        return try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
            } else {
                @Suppress("DEPRECATION")
                am.isInLockTaskMode
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun startExamScreenPinning() {
        if (!isNetworkConnected || hasLoadError) return
        try {
            if (!isScreenPinned()) {
                startLockTask()
            }
            isPinnedByApp = true
        } catch (_: Exception) {
        }
    }

    private fun releaseExamScreenPinning() {
        isPinnedByApp = false
        try {
            if (isScreenPinned()) {
                stopLockTask()
            }
        } catch (_: Exception) {
        }
    }

    fun getMaxAllowedVolume60(): Int {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxMusic = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return ceil(maxMusic * 0.60).toInt().coerceIn(1, maxMusic)
    }

    fun enforceVolumeCap60() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val cap60 = getMaxAllowedVolume60()
            val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (currentVol != cap60) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, cap60, 0)
            }
        } catch (_: Exception) {
        }
    }

    private fun triggerUnpinViolationIfNeeded() {
        if (!isExamSessionActive || !isNetworkConnected || hasLoadError) return
        if (!isScreenPinned()) {
            webView.evaluateJavascript(
                """
                if (typeof isExamModeActive !== 'undefined' && isExamModeActive && typeof playAlarm === 'function') {
                    playAlarm('unpin_attempt');
                }
                """.trimIndent(),
                null
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveFullscreen()
            isNetworkConnected = checkCurrentNetworkConnected()
            if (isExamSessionActive && isNetworkConnected && !hasLoadError) {
                if (!isScreenPinned()) {
                    startExamScreenPinning()
                }
            }
            if (isVolumeLocked) {
                enforceVolumeCap60()
            }
        } else {
            if (isExamSessionActive && isNetworkConnected && !hasLoadError) {
                triggerUnpinViolationIfNeeded()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveFullscreen()
        webView.onResume()
        webView.resumeTimers()

        isNetworkConnected = checkCurrentNetworkConnected()
        if (isNetworkConnected) {
            if (hasLoadError) {
                hasLoadError = false
                webView.loadUrl(examUrl)
            } else if (isExamSessionActive || wasPinnedBeforeDisconnect) {
                startExamScreenPinning()
                wasPinnedBeforeDisconnect = false
            }
        } else {
            if (isScreenPinned()) {
                wasPinnedBeforeDisconnect = true
            }
            releaseExamScreenPinning()
            showCustomErrorPage()
        }

        if (isVolumeLocked) {
            enforceVolumeCap60()
        }
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        if (isExamSessionActive && isNetworkConnected && !hasLoadError) {
            triggerUnpinViolationIfNeeded()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            webView.evaluateJavascript(
                "if (typeof playAlarm === 'function' && typeof isExamModeActive !== 'undefined' && isExamModeActive) { playAlarm('android_back_key'); }",
                null
            )
            return true
        }
        if (isVolumeLocked && (
                keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
            )
        ) {
            enforceVolumeCap60()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (isVolumeLocked && (
                keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
            )
        ) {
            enforceVolumeCap60()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        try {
            networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {
        }
        webView.destroy()
        super.onDestroy()
    }

    private inner class AndroidExamBridge(private val activity: MainActivity) {
        @JavascriptInterface
        fun setExamActive(active: Boolean) {
            activity.runOnUiThread {
                activity.isExamSessionActive = active
                if (active && activity.isNetworkConnected && !activity.hasLoadError) {
                    activity.startExamScreenPinning()
                } else if (!active) {
                    activity.releaseExamScreenPinning()
                }
            }
        }

        @JavascriptInterface
        fun lockVolume(locked: Boolean) {
            activity.runOnUiThread {
                activity.isVolumeLocked = locked
                if (locked) {
                    activity.enforceVolumeCap60()
                }
            }
        }

        @JavascriptInterface
        fun requestPinning() {
            activity.runOnUiThread {
                activity.isExamSessionActive = true
                if (activity.isNetworkConnected && !activity.hasLoadError) {
                    activity.startExamScreenPinning()
                    activity.applyImmersiveFullscreen()
                }
            }
        }

        @JavascriptInterface
        fun releasePinning() {
            activity.runOnUiThread {
                activity.isExamSessionActive = false
                activity.isVolumeLocked = false
                activity.releaseExamScreenPinning()
            }
        }

        @JavascriptInterface
        fun reloadExam() {
            activity.runOnUiThread {
                activity.isNetworkConnected = activity.checkCurrentNetworkConnected()
                if (!activity.isNetworkConnected) {
                    activity.hasLoadError = false
                    activity.showCustomErrorPage()
                    return@runOnUiThread
                }
                activity.hasLoadError = false
                activity.webView.clearCache(true)
                activity.webView.loadUrl(activity.examUrl)
            }
        }

        @JavascriptInterface
        fun hardRefresh() {
            activity.runOnUiThread {
                activity.hasLoadError = false
                activity.webView.clearCache(true)
                activity.webView.reload()
            }
        }
    }
}
