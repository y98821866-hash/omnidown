package com.omnidown.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsControllerCompat
import com.omnidown.app.core.CaptureSaveOutcome
import com.omnidown.app.core.CookieLoginSpec
import com.omnidown.app.core.CookiePlatformRegistry
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream

class CookieLoginActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TARGET_SCOPE_OR_URL = "extra_target_scope_or_url"
        const val EXTRA_SAVED = "extra_saved"
        const val EXTRA_SCOPE = "extra_scope"
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_COOKIE_COUNT = "extra_cookie_count"
        const val EXTRA_MESSAGE = "extra_message"
        private const val STATE_DESKTOP_MODE = "state_desktop_mode"

        fun clearWebViewCookiesForScope(
            scope: String,
            recordedDomains: Collection<String> = emptyList()
        ) {
            val norm = scope.trim()
            if (norm.isEmpty() || norm.equals("global", ignoreCase = true)) return
            val spec = runCatching { CookiePlatformRegistry.resolveSpec(norm) }.getOrNull() ?: return
            val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return

            val candidateUrls = LinkedHashSet<String>().apply {
                addAll(spec.probeUrls)
                for (dom in spec.netscapeDomains + spec.allowedCaptureDomains + recordedDomains) {
                    val bare = dom.trim().trimStart('.')
                    if (bare.isNotEmpty() && !CookiePlatformRegistry.isBlockedOrPrivateHost(bare)) {
                        add("https://$bare")
                        add("https://www.$bare")
                    }
                }
            }

            val snapshot = LinkedHashMap<String, String?>()
            for (u in candidateUrls) {
                snapshot[u] = runCatching { cm.getCookie(u) }.getOrNull()
            }

            val clearCommands = CookiePlatformRegistry.buildClearSetCookieCommands(
                spec = spec,
                urlCookieSnapshot = snapshot,
                recordedDomains = recordedDomains
            )
            for ((url, header) in clearCommands) {
                runCatching { cm.setCookie(url, header) }
            }
            runCatching { cm.flush() }
        }
    }

    private lateinit var omniApp: OmniApplication
    private lateinit var spec: CookieLoginSpec
    private lateinit var targetArg: String
    private lateinit var loginWebView: WebView
    private lateinit var subtitleView: TextView
    private lateinit var uaToggleBtn: TextView
    private lateinit var progressBar: ProgressBar

    private var mobileCleanUa: String = ""
    private var desktopMode: Boolean = false

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun roundedBg(fillHex: String, strokeHex: String? = null, radiusDp: Int = 10): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            if (strokeHex != null) {
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#F5F4F0")
        window.navigationBarColor = Color.parseColor("#FFFFFF")
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        omniApp = application as OmniApplication
        targetArg = intent.getStringExtra(EXTRA_TARGET_SCOPE_OR_URL)?.trim().orEmpty()
        val resolved = runCatching { CookiePlatformRegistry.resolveSpec(targetArg) }.getOrElse { err ->
            Toast.makeText(this, err.message ?: "无效的登录网址", Toast.LENGTH_SHORT).show()
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        spec = resolved
        desktopMode = savedInstanceState?.getBoolean(STATE_DESKTOP_MODE, false) ?: false

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F5F4F0"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(Color.parseColor("#F5F4F0"))
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            contentDescription = "关闭登录窗口"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#141518"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            background = roundedBg("#FFFFFF", "#DFDDD4", 10)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val titleView = TextView(this).apply {
            text = "登录 ${spec.label}"
            setTextColor(Color.parseColor("#141518"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        subtitleView = TextView(this).apply {
            text = "安全隔离沙箱 · 凭证仅保存在本机"
            setTextColor(Color.parseColor("#4E515A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        titleCol.addView(titleView)
        titleCol.addView(subtitleView)

        uaToggleBtn = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(38)
            ).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                desktopMode = !desktopMode
                applyUserAgentMode(reloadPage = true)
            }
        }

        val saveBtn = TextView(this).apply {
            text = "完成并保存"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), 0, dp(14), 0)
            background = roundedBg("#1D4ED8", null, 10)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(38)
            )
            setOnClickListener { attemptCaptureAndSave(forceSaveGuest = false) }
        }

        toolbar.addView(closeBtn)
        toolbar.addView(titleCol)
        toolbar.addView(uaToggleBtn)
        toolbar.addView(saveBtn)

        val tipBar = TextView(this).apply {
            text = "在下方网页完成账号登录后，点击右上角「完成并保存」即可自动提取高画质 Cookie。"
            setTextColor(Color.parseColor("#1E40AF"))
            setBackgroundColor(Color.parseColor("#EFF4FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(3)
            )
        }

        // Isolated Login WebView (ZERO @JavascriptInterface attached)
        loginWebView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                setSupportMultipleWindows(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                cacheMode = WebSettings.LOAD_DEFAULT
                mobileCleanUa = CookiePlatformRegistry.sanitizeWebViewUserAgent(userAgentString)
            }

            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(this, true)

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progressBar.progress = newProgress
                    progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.INVISIBLE
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    val reqUrl = request.url?.toString()
                    if (!CookiePlatformRegistry.shouldAllowSubresourceInLoginWebView(
                            url = reqUrl,
                            isForMainFrame = request.isForMainFrame
                        )
                    ) {
                        return WebResourceResponse(
                            "text/plain",
                            "UTF-8",
                            403,
                            "Blocked",
                            emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    return null
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    val target = request.url?.toString()
                    // Block custom app-hijack schemes & loopback/private redirects
                    return !CookiePlatformRegistry.shouldAllowInLoginWebView(target)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val host = url?.trim()?.toHttpUrlOrNull()?.host
                    if (!host.isNullOrBlank()) {
                        subtitleView.text = "$host · 凭证仅存本机沙箱"
                    }
                    runCatching { CookieManager.getInstance().flush() }
                }
            }
        }

        root.addView(toolbar)
        root.addView(tipBar)
        root.addView(progressBar)
        root.addView(loginWebView)
        setContentView(root)

        applyUserAgentMode(reloadPage = false)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (this@CookieLoginActivity::loginWebView.isInitialized && loginWebView.canGoBack()) {
                    loginWebView.goBack()
                } else {
                    setResult(Activity.RESULT_CANCELED)
                    finish()
                }
            }
        })

        val restored = if (savedInstanceState != null) {
            loginWebView.restoreState(savedInstanceState) != null
        } else {
            false
        }
        if (!restored) {
            loginWebView.loadUrl(spec.loginUrl)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_DESKTOP_MODE, desktopMode)
        if (this::loginWebView.isInitialized) {
            loginWebView.saveState(outState)
        }
    }

    private fun applyUserAgentMode(reloadPage: Boolean) {
        if (!this::loginWebView.isInitialized) return
        loginWebView.settings.apply {
            userAgentString = if (desktopMode) {
                CookiePlatformRegistry.DESKTOP_CHROME_UA
            } else {
                mobileCleanUa
            }
            useWideViewPort = desktopMode
            loadWithOverviewMode = desktopMode
        }
        uaToggleBtn.text = if (desktopMode) "手机版" else "电脑版"
        uaToggleBtn.background = if (desktopMode) {
            roundedBg("#EFF4FF", "#1D4ED8", 10)
        } else {
            roundedBg("#FFFFFF", "#C5C2B6", 10)
        }
        uaToggleBtn.setTextColor(
            Color.parseColor(if (desktopMode) "#1E40AF" else "#141518")
        )
        if (reloadPage) {
            loginWebView.reload()
        }
    }

    private fun collectCookiesAcrossDomains(): Map<String, String> {
        val cm = CookieManager.getInstance()
        runCatching { cm.flush() }

        val probeSet = LinkedHashSet<String>().apply {
            for (u in spec.probeUrls) {
                val h = u.trim().toHttpUrlOrNull()?.host
                if (spec.isAllowedCaptureHost(h)) add(u)
            }
            for (dom in spec.allowedCaptureDomains) {
                val bare = dom.trimStart('.')
                if (bare.isNotEmpty() && spec.isAllowedCaptureHost(bare)) {
                    add("https://$bare")
                    add("https://www.$bare")
                }
            }
            val currentUrl = if (this@CookieLoginActivity::loginWebView.isInitialized) {
                loginWebView.url
            } else {
                null
            }
            val parsedCurrent = currentUrl?.trim()?.toHttpUrlOrNull()
            // Strict domain scope gate: NEVER collect cookies if WebView navigated out of scope!
            if (parsedCurrent != null &&
                CookiePlatformRegistry.shouldAllowInLoginWebView(currentUrl) &&
                spec.isAllowedCaptureHost(parsedCurrent.host)
            ) {
                add(currentUrl.trim())
                add("${parsedCurrent.scheme}://${parsedCurrent.host}")
            }
        }

        val collected = LinkedHashMap<String, String>()
        for (probe in probeSet) {
            val ck = runCatching { cm.getCookie(probe) }.getOrNull()
            if (!ck.isNullOrBlank()) {
                collected[probe] = ck
            }
        }
        return collected
    }

    private fun attemptCaptureAndSave(forceSaveGuest: Boolean) {
        val capturedMap = collectCookiesAcrossDomains()
        val outcome: CaptureSaveOutcome = try {
            omniApp.cookieStore.saveCapturedCookies(
                targetScopeOrUrl = targetArg,
                urlCookieMap = capturedMap,
                forceSaveGuest = forceSaveGuest
            )
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "提取 Cookie 失败", Toast.LENGTH_LONG).show()
            return
        }

        if (outcome.saved) {
            Toast.makeText(this, outcome.message, Toast.LENGTH_SHORT).show()
            val data = Intent().apply {
                putExtra(EXTRA_SAVED, true)
                putExtra(EXTRA_SCOPE, outcome.scope)
                putExtra(EXTRA_LABEL, outcome.label)
                putExtra(EXTRA_COOKIE_COUNT, outcome.cookieCount)
                putExtra(EXTRA_MESSAGE, outcome.message)
            }
            setResult(Activity.RESULT_OK, data)
            finish()
            return
        }

        if (outcome.needsForceConfirm) {
            AlertDialog.Builder(this)
                .setTitle("尚未检测到账号登录态")
                .setMessage(
                    "${outcome.message}。\n\n建议先在当前网页完成登录再点击保存；若你确认已经登录成功，也可选择「强制保存」。"
                )
                .setPositiveButton("继续登录", null)
                .setNeutralButton("强制保存") { _, _ ->
                    attemptCaptureAndSave(forceSaveGuest = true)
                }
                .show()
            return
        }

        Toast.makeText(this, outcome.message, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        if (this::loginWebView.isInitialized) {
            runCatching {
                loginWebView.stopLoading()
                (loginWebView.parent as? ViewGroup)?.removeView(loginWebView)
                loginWebView.webChromeClient = null
                loginWebView.destroy()
            }
        }
        super.onDestroy()
    }
}
