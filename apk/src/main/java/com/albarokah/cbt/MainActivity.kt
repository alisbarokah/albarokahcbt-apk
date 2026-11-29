package com.albarokah.cbt

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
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

class MainActivity : AppCompatActivity() {

    private val examUrl = "http://192.168.1.2/cbt"
    private lateinit var webView: WebView
    private var isVolumeLocked = false
    private var hasLoadError = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.examWebView)
        setupWebView()
        applyImmersiveFullscreen()
        startExamScreenPinning()

        webView.loadUrl(examUrl)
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
                hasLoadError = false
                view?.loadUrl(targetUrl)
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (url != null && !url.startsWith("data:")) {
                    hasLoadError = false
                }
                applyImmersiveFullscreen()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                applyImmersiveFullscreen()
                if (isVolumeLocked) {
                    setAlarmMaxVolume()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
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
                showCustomErrorPage()
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 500) {
                    showCustomErrorPage()
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
                showCustomErrorPage()
            }
        }
    }

    private fun showCustomErrorPage() {
        if (hasLoadError) return
        hasLoadError = true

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
                        background: rgba(24, 28, 42, 0.92);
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
                    <div class="icon-wrap">⚠️</div>
                    <h2>Koneksi ke Server Ujian Terputus</h2>
                    <p>Aplikasi belum dapat terhubung ke sistem ujian. Silakan periksa koneksi jaringan perangkat Anda.</p>
                    <div class="tips">
                        • Pastikan Wi-Fi perangkat sudah aktif dan terhubung ke jaringan ruang ujian.<br>
                        • Pastikan layanan server ujian dalam keadaan aktif.<br>
                        • Jika kendala berlanjut, segera hubungi pengawas atau proktor ujian.
                    </div>
                    <button class="btn-retry" onclick="AndroidExam.reloadExam()">Muat Ulang Halaman Ujian</button>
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

    private fun startExamScreenPinning() {
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
                    startLockTask()
                }
            } else {
                @Suppress("DEPRECATION")
                if (!am.isInLockTaskMode) {
                    startLockTask()
                }
            }
        } catch (_: Exception) {
        }
    }

    fun setAlarmMaxVolume() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxMusic = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxMusic, 0)
        } catch (_: Exception) {
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveFullscreen()
            if (isVolumeLocked) {
                setAlarmMaxVolume()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveFullscreen()
        webView.onResume()
        webView.resumeTimers()
        if (isVolumeLocked) {
            setAlarmMaxVolume()
        }
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            webView.evaluateJavascript(
                "if (typeof playAlarm === 'function' && typeof isExamModeActive !== 'undefined' && isExamModeActive) { playAlarm('android_back_key'); }",
                null
            )
            return true
        }
        if (isVolumeLocked && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE)) {
            setAlarmMaxVolume()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (isVolumeLocked && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE)) {
            setAlarmMaxVolume()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private inner class AndroidExamBridge(private val activity: MainActivity) {
        @JavascriptInterface
        fun lockVolume(locked: Boolean) {
            activity.runOnUiThread {
                activity.isVolumeLocked = locked
                if (locked) {
                    activity.setAlarmMaxVolume()
                }
            }
        }

        @JavascriptInterface
        fun requestPinning() {
            activity.runOnUiThread {
                activity.startExamScreenPinning()
                activity.applyImmersiveFullscreen()
            }
        }

        @JavascriptInterface
        fun reloadExam() {
            activity.runOnUiThread {
                activity.hasLoadError = false
                activity.webView.loadUrl(activity.examUrl)
            }
        }
    }
}
