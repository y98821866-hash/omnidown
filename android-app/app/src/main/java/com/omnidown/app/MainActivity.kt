package com.omnidown.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import com.google.gson.Gson
import com.omnidown.app.core.CookieLoginSpec
import com.omnidown.app.core.CookiePlatformRegistry
import com.omnidown.app.model.CookieLoginResult
import com.omnidown.app.model.TaskCreatePayload
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_ASSET_HOST = "appassets.androidplatform.net"
        private const val REQ_LEGACY_STORAGE = 1001
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val gson = Gson()
    private lateinit var webView: WebView
    private lateinit var omniApp: OmniApplication

    private var pageLoaded = false
    private var pendingIntentShareText: String? = null

    @Volatile
    private var pendingCookieLoginCallId: String? = null

    @Volatile
    private var pendingCookieLoginSpec: CookieLoginSpec? = null

    private lateinit var cookieLoginLauncher: ActivityResultLauncher<Intent>

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cookieLoginLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { actResult ->
            val callId = pendingCookieLoginCallId ?: return@registerForActivityResult
            val fallbackSpec = pendingCookieLoginSpec
            pendingCookieLoginCallId = null
            pendingCookieLoginSpec = null

            val latestCookies = omniApp.cookieStore.listStatus()
            val data = actResult.data
            if (actResult.resultCode == Activity.RESULT_OK && data != null) {
                val payload = CookieLoginResult(
                    saved = data.getBooleanExtra(CookieLoginActivity.EXTRA_SAVED, true),
                    scope = data.getStringExtra(CookieLoginActivity.EXTRA_SCOPE) ?: (fallbackSpec?.scope ?: ""),
                    label = data.getStringExtra(CookieLoginActivity.EXTRA_LABEL) ?: (fallbackSpec?.label ?: ""),
                    cookie_count = data.getIntExtra(CookieLoginActivity.EXTRA_COOKIE_COUNT, 0),
                    cookies = latestCookies,
                    message = data.getStringExtra(CookieLoginActivity.EXTRA_MESSAGE) ?: "登录态已保存"
                )
                replyCallback(callId, true, gson.toJson(payload))
            } else {
                val payload = CookieLoginResult(
                    saved = false,
                    scope = fallbackSpec?.scope ?: "",
                    label = fallbackSpec?.label ?: "",
                    cookie_count = 0,
                    cookies = latestCookies,
                    message = "已取消网页登录"
                )
                replyCallback(callId, true, gson.toJson(payload))
            }
        }

        window.statusBarColor = Color.parseColor("#F5F4F0")
        window.navigationBarColor = Color.parseColor("#F5F4F0")
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        ensureLegacyStoragePermissionIfNeeded()

        omniApp = application as OmniApplication
        omniApp.activeTaskListener = { taskUpdate ->
            val json = gson.toJson(taskUpdate)
            runOnUiThread {
                evalJs("window.__omniNativeTaskProgress && window.__omniNativeTaskProgress(${JSONObject.quote(json)});")
            }
        }

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#F5F4F0"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                setSupportMultipleWindows(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            addJavascriptInterface(OmniNativeBridge(), "OmniNative")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    return assetLoader.shouldInterceptRequest(request.url)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    val uri = request.url
                    // Strictly keep privileged @JavascriptInterface isolated to bundled local origin
                    if (uri.scheme == "https" && uri.host == APP_ASSET_HOST) {
                        return false
                    }
                    if (uri.scheme == "http" || uri.scheme == "https") {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, uri))
                        }
                    }
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pageLoaded = true
                    flushPendingShareIfReady()
                }
            }
        }

        setContentView(webView)
        captureIncomingIntent(intent)
        webView.loadUrl("https://$APP_ASSET_HOST/assets/www/index.html")
    }

    private fun ensureLegacyStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                    REQ_LEGACY_STORAGE
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureIncomingIntent(intent)
        flushPendingShareIfReady()
    }

    private fun captureIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        when (incoming.action) {
            Intent.ACTION_SEND -> {
                val shared = incoming.getStringExtra(Intent.EXTRA_TEXT)
                    ?: incoming.getStringExtra(Intent.EXTRA_SUBJECT)
                if (!shared.isNullOrBlank()) {
                    pendingIntentShareText = shared.trim()
                }
            }
            Intent.ACTION_VIEW -> {
                val dataUrl = incoming.dataString
                if (!dataUrl.isNullOrBlank()) {
                    pendingIntentShareText = dataUrl.trim()
                }
            }
        }
    }

    private fun flushPendingShareIfReady() {
        val text = pendingIntentShareText ?: return
        if (!pageLoaded) return
        pendingIntentShareText = null
        evalJs("window.__omniNativeIncomingShare && window.__omniNativeIncomingShare(${JSONObject.quote(text)});")
    }

    private fun evalJs(script: String) {
        if (!isDestroyed) {
            webView.evaluateJavascript(script, null)
        }
    }

    private fun replyCallback(callId: String, ok: Boolean, payload: String) {
        runOnUiThread {
            evalJs(
                "window.__omniNativeCallback && window.__omniNativeCallback(" +
                    "${JSONObject.quote(callId)}, $ok, ${JSONObject.quote(payload)});"
            )
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (this::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        if (this::omniApp.isInitialized) {
            omniApp.activeTaskListener = null
        }
        uiScope.cancel()
        if (this::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }

    inner class OmniNativeBridge {

        @JavascriptInterface
        fun getEngineInfoJson(): String {
            val ver = runCatching { YoutubeDL.getInstance().version(applicationContext) }.getOrNull() ?: "0.18.1"
            return JSONObject().put("ytdlp_version", ver).toString()
        }

        @JavascriptInterface
        fun resolveAsync(callId: String, rawText: String) {
            uiScope.launch(Dispatchers.IO) {
                try {
                    val media = omniApp.mediaRouter.resolve(rawText)
                    replyCallback(callId, true, gson.toJson(media))
                } catch (e: Exception) {
                    replyCallback(callId, false, e.message ?: "解析链接失败")
                }
            }
        }

        @JavascriptInterface
        fun startTaskAsync(callId: String, requestJson: String) {
            runOnUiThread { ensureLegacyStoragePermissionIfNeeded() }
            uiScope.launch(Dispatchers.IO) {
                try {
                    val payload = gson.fromJson(requestJson, TaskCreatePayload::class.java)
                    val status = omniApp.downloadEngine.submitTask(payload)
                    replyCallback(callId, true, gson.toJson(status))
                } catch (e: Exception) {
                    replyCallback(callId, false, e.message ?: "创建下载任务失败")
                }
            }
        }

        @JavascriptInterface
        fun listTasksJson(): String {
            return gson.toJson(omniApp.downloadEngine.listTasks())
        }

        @JavascriptInterface
        fun deleteTask(taskId: String) {
            omniApp.downloadEngine.deleteTask(taskId)
        }

        @JavascriptInterface
        fun openTaskFile(taskId: String) {
            omniApp.downloadEngine.openTaskFile(taskId)
        }

        @JavascriptInterface
        fun shareTaskFile(taskId: String) {
            omniApp.downloadEngine.shareTaskFile(taskId)
        }

        @JavascriptInterface
        fun listCookiesJson(): String {
            return gson.toJson(omniApp.cookieStore.listStatus())
        }

        @JavascriptInterface
        fun saveCookie(scope: String, cookieText: String): String {
            omniApp.cookieStore.setCookie(scope, cookieText)
            return gson.toJson(omniApp.cookieStore.listStatus())
        }

        @JavascriptInterface
        fun saveCookieAsync(callId: String, scope: String, cookieText: String) {
            uiScope.launch(Dispatchers.IO) {
                try {
                    omniApp.cookieStore.setCookie(scope, cookieText)
                    replyCallback(callId, true, gson.toJson(omniApp.cookieStore.listStatus()))
                } catch (e: Exception) {
                    replyCallback(callId, false, e.message ?: "Cookie 格式无效，保存失败")
                }
            }
        }

        @JavascriptInterface
        fun clearCookie(scope: String): String {
            val recordedDomains = omniApp.cookieStore.readRecordedDomains(scope)
            omniApp.cookieStore.deleteCookie(scope)
            runOnUiThread {
                CookieLoginActivity.clearWebViewCookiesForScope(scope, recordedDomains)
            }
            return gson.toJson(omniApp.cookieStore.listStatus())
        }

        @JavascriptInterface
        fun loginCookieWebAsync(callId: String, targetScopeOrUrl: String) {
            val spec = try {
                CookiePlatformRegistry.resolveSpec(targetScopeOrUrl)
            } catch (e: Exception) {
                replyCallback(callId, false, e.message ?: "无效的登录网站地址")
                return
            }

            runOnUiThread {
                // Safely resolve any stale concurrent login callback if present
                pendingCookieLoginCallId?.let { staleId ->
                    val cancelled = CookieLoginResult(
                        saved = false,
                        scope = pendingCookieLoginSpec?.scope ?: "",
                        label = pendingCookieLoginSpec?.label ?: "",
                        cookie_count = 0,
                        cookies = omniApp.cookieStore.listStatus(),
                        message = "已切换至新的网页登录窗口"
                    )
                    replyCallback(staleId, true, gson.toJson(cancelled))
                }
                pendingCookieLoginCallId = callId
                pendingCookieLoginSpec = spec

                val intent = Intent(this@MainActivity, CookieLoginActivity::class.java).apply {
                    putExtra(CookieLoginActivity.EXTRA_TARGET_SCOPE_OR_URL, targetScopeOrUrl)
                }
                cookieLoginLauncher.launch(intent)
            }
        }

        @JavascriptInterface
        fun updateYtdlpAsync(callId: String) {
            uiScope.launch(Dispatchers.IO) {
                try {
                    omniApp.awaitEngineReady()
                    val status = YoutubeDL.getInstance().updateYoutubeDL(
                        applicationContext,
                        YoutubeDL.UpdateChannel._STABLE
                    )
                    val ver = YoutubeDL.getInstance().version(applicationContext) ?: ""
                    val msg = if (status == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) {
                        "当前已是最新 yt-dlp 解析内核 ($ver)"
                    } else {
                        "已成功热更新至最新 yt-dlp 内核 ($ver)"
                    }
                    val resp = JSONObject().put("message", msg).put("version", ver).toString()
                    replyCallback(callId, true, resp)
                } catch (e: Exception) {
                    replyCallback(callId, false, e.message ?: "热更新失败，请检查网络连接")
                }
            }
        }

        @JavascriptInterface
        fun readClipboardText(): String {
            return try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0).coerceToText(this@MainActivity)?.toString() ?: ""
                } else {
                    ""
                }
            } catch (_: Exception) {
                ""
            }
        }
    }
}
