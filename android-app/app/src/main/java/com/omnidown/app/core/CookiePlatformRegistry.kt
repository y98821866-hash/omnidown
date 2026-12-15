package com.omnidown.app.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

data class CookieLoginSpec(
    val scope: String,
    val label: String,
    val loginUrl: String,
    val probeUrls: List<String>,
    val netscapeDomains: List<String>,
    val primaryHeaderDomains: List<String>,
    val allowedCaptureDomains: List<String>,
    val authIndicatorKeys: Set<String>,
    val isCustom: Boolean
) {
    fun isAllowedCaptureHost(rawHost: String?): Boolean {
        val host = (rawHost ?: "").trim().lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty() || CookiePlatformRegistry.isBlockedOrPrivateHost(host)) return false
        return allowedCaptureDomains.any { dom ->
            val bare = dom.trimStart('.').lowercase(Locale.ROOT)
            bare.isNotEmpty() && (host == bare || host.endsWith(".$bare"))
        }
    }

    fun isPrimaryHeaderHost(rawHost: String?): Boolean {
        val host = (rawHost ?: "").trim().lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty() || CookiePlatformRegistry.isBlockedOrPrivateHost(host)) return false
        return primaryHeaderDomains.any { dom ->
            val bare = dom.trimStart('.').lowercase(Locale.ROOT)
            bare.isNotEmpty() && (host == bare || host.endsWith(".$bare"))
        }
    }
}

object CookiePlatformRegistry {

    private const val APP_ASSET_HOST = "appassets.androidplatform.net"

    private const val FALLBACK_CHROME_MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val SCHEME_PREFIX_RE = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:.*""")
    private val VALID_DOMAIN_RE = Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)+$""")
    private val IPV4_RE = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val WV_VERSION_RE = Regex("""\bVersion/\d+(?:\.\d+)*\s*""")

    val PRESET_ORDER = listOf(
        "bilibili",
        "douyin",
        "xiaohongshu",
        "youtube",
        "twitter",
        "instagram",
        "tiktok"
    )

    private val PRESETS: Map<String, CookieLoginSpec> = mapOf(
        "bilibili" to CookieLoginSpec(
            scope = "bilibili",
            label = "哔哩哔哩 (B站)",
            loginUrl = "https://passport.bilibili.com/login",
            probeUrls = listOf(
                "https://www.bilibili.com",
                "https://m.bilibili.com",
                "https://passport.bilibili.com",
                "https://bilibili.com"
            ),
            netscapeDomains = listOf(".bilibili.com", ".bilivideo.com", ".bilivideo.cn", ".hdslb.com"),
            primaryHeaderDomains = listOf(".bilibili.com"),
            allowedCaptureDomains = listOf(".bilibili.com", ".bilivideo.com", ".bilivideo.cn", ".hdslb.com"),
            authIndicatorKeys = setOf("SESSDATA", "DedeUserID", "bili_jct"),
            isCustom = false
        ),
        "douyin" to CookieLoginSpec(
            scope = "douyin",
            label = "抖音",
            loginUrl = "https://www.douyin.com/",
            probeUrls = listOf(
                "https://www.douyin.com",
                "https://m.douyin.com",
                "https://www.iesdouyin.com",
                "https://sso.douyin.com"
            ),
            netscapeDomains = listOf(
                ".douyin.com", ".iesdouyin.com", ".douyinpic.com",
                ".douyinvod.com", ".douyinstatic.com", ".snssdk.com", ".amemv.com"
            ),
            primaryHeaderDomains = listOf(".douyin.com", ".iesdouyin.com"),
            allowedCaptureDomains = listOf(
                ".douyin.com", ".iesdouyin.com", ".douyinpic.com",
                ".douyinvod.com", ".douyinstatic.com", ".snssdk.com", ".amemv.com"
            ),
            authIndicatorKeys = setOf("sessionid", "sessionid_ss", "sid_guard", "uid_tt", "uid_tt_ss", "LOGIN_STATUS"),
            isCustom = false
        ),
        "xiaohongshu" to CookieLoginSpec(
            scope = "xiaohongshu",
            label = "小红书",
            loginUrl = "https://www.xiaohongshu.com/explore",
            probeUrls = listOf(
                "https://www.xiaohongshu.com",
                "https://edith.xiaohongshu.com"
            ),
            netscapeDomains = listOf(".xiaohongshu.com", ".xhscdn.com"),
            primaryHeaderDomains = listOf(".xiaohongshu.com"),
            allowedCaptureDomains = listOf(".xiaohongshu.com", ".xhscdn.com"),
            authIndicatorKeys = setOf("web_session", "galaxy_creator_session_id", "customer-sso-sid"),
            isCustom = false
        ),
        "youtube" to CookieLoginSpec(
            scope = "youtube",
            label = "YouTube",
            loginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F",
            probeUrls = listOf(
                "https://www.youtube.com",
                "https://m.youtube.com",
                "https://youtube.com",
                "https://music.youtube.com",
                "https://accounts.google.com",
                "https://www.google.com"
            ),
            // Companion domains receive primary .youtube.com cookies; .google.com stays strictly isolated in its own Netscape rows
            netscapeDomains = listOf(".youtube.com", ".googlevideo.com"),
            primaryHeaderDomains = listOf(".youtube.com"),
            allowedCaptureDomains = listOf(".youtube.com", ".googlevideo.com", ".google.com"),
            authIndicatorKeys = setOf("SID", "__Secure-1PSID", "__Secure-3PSID", "SAPISID", "LOGIN_INFO"),
            isCustom = false
        ),
        "twitter" to CookieLoginSpec(
            scope = "twitter",
            label = "X (Twitter)",
            loginUrl = "https://x.com/i/flow/login",
            probeUrls = listOf(
                "https://x.com",
                "https://mobile.x.com",
                "https://twitter.com",
                "https://api.x.com"
            ),
            netscapeDomains = listOf(".x.com", ".twitter.com", ".twimg.com"),
            primaryHeaderDomains = listOf(".x.com", ".twitter.com"),
            allowedCaptureDomains = listOf(".x.com", ".twitter.com", ".twimg.com"),
            authIndicatorKeys = setOf("auth_token", "twid"),
            isCustom = false
        ),
        "instagram" to CookieLoginSpec(
            scope = "instagram",
            label = "Instagram",
            loginUrl = "https://www.instagram.com/accounts/login/",
            probeUrls = listOf(
                "https://www.instagram.com",
                "https://i.instagram.com"
            ),
            netscapeDomains = listOf(".instagram.com", ".cdninstagram.com"),
            primaryHeaderDomains = listOf(".instagram.com"),
            allowedCaptureDomains = listOf(".instagram.com", ".cdninstagram.com"),
            authIndicatorKeys = setOf("sessionid", "ds_user_id"),
            isCustom = false
        ),
        "tiktok" to CookieLoginSpec(
            scope = "tiktok",
            label = "TikTok",
            loginUrl = "https://www.tiktok.com/login",
            probeUrls = listOf(
                "https://www.tiktok.com",
                "https://m.tiktok.com"
            ),
            netscapeDomains = listOf(
                ".tiktok.com", ".tiktokcdn.com", ".tiktokcdn-us.com", ".tiktokcdn-eu.com", ".tiktokv.com"
            ),
            primaryHeaderDomains = listOf(".tiktok.com"),
            allowedCaptureDomains = listOf(
                ".tiktok.com", ".tiktokcdn.com", ".tiktokcdn-us.com", ".tiktokcdn-eu.com", ".tiktokv.com"
            ),
            authIndicatorKeys = setOf("sessionid", "sessionid_ss", "sid_tt", "uid_tt"),
            isCustom = false
        )
    )

    fun getPreset(scope: String): CookieLoginSpec? = PRESETS[scope.trim().lowercase(Locale.ROOT)]

    fun isBlockedOrPrivateHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase(Locale.ROOT).trim('[', ']').trimEnd('.')
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            return true
        }
        if (host == APP_ASSET_HOST || host.endsWith(".$APP_ASSET_HOST")) return true
        if (host.contains(':')) return true // Reject IPv6 literals

        val ipv4 = IPV4_RE.matchEntire(host)
        if (ipv4 != null) {
            return true // Require valid public DNS domain names for cookie scoping
        }

        return !VALID_DOMAIN_RE.matches(host)
    }

    /**
     * Uses Mozilla's official Public Suffix List shipped in OkHttp (`topPrivateDomain()`)
     * to compute the exact registrable eTLD+1 (e.g. `alice.github.io`, `media.co.za`)
     * and rejects bare public suffixes (`github.io`, `com.cn`, `co.za`).
     */
    fun extractRegistrableDomain(rawHost: String): String {
        val host = rawHost.trim().lowercase(Locale.ROOT).trimEnd('.')
        require(!isBlockedOrPrivateHost(host)) { "不支持本地、内网或非法域名: $rawHost" }
        val httpUrl = "https://$host/".toHttpUrlOrNull()
            ?: throw IllegalArgumentException("无效的主机名: $rawHost")
        val topPrivate = httpUrl.topPrivateDomain()?.lowercase(Locale.ROOT)
            ?: throw IllegalArgumentException("不支持裸公共后缀或无法注册的域名: $rawHost")
        return topPrivate
    }

    fun resolveSpec(targetScopeOrUrl: String): CookieLoginSpec {
        val trimmed = targetScopeOrUrl.trim()
        require(trimmed.isNotEmpty()) { "登录目标不能为空" }

        val lower = trimmed.lowercase(Locale.ROOT)
        PRESETS[lower]?.let { return it }

        if (lower.startsWith("site:")) {
            val dom = lower.removePrefix("site:").trim()
            val base = extractRegistrableDomain(dom)
            return CookieLoginSpec(
                scope = "site:$base",
                label = base,
                loginUrl = "https://$base/",
                probeUrls = listOf("https://$base", "https://www.$base"),
                netscapeDomains = listOf(".$base"),
                primaryHeaderDomains = listOf(".$base"),
                allowedCaptureDomains = listOf(".$base"),
                authIndicatorKeys = emptySet(),
                isCustom = true
            )
        }

        val normalizedUrl = if (SCHEME_PREFIX_RE.matches(trimmed)) {
            val scheme = trimmed.substringBefore(':').lowercase(Locale.ROOT)
            require(scheme == "http" || scheme == "https") { "仅支持 http 或 https 公网网站登录" }
            trimmed
        } else {
            "https://$trimmed"
        }

        val parsedUrl = normalizedUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("无效的网址格式: $trimmed")

        val scheme = parsedUrl.scheme.lowercase(Locale.ROOT)
        require(scheme == "http" || scheme == "https") { "仅支持 http 或 https 公网网站登录" }

        val host = parsedUrl.host.lowercase(Locale.ROOT)
        val baseDomain = extractRegistrableDomain(host)

        // Route URLs belonging to one of the 7 preset platforms directly to that preset
        val detectedPlat = UrlAndSocialParser.detectPlatform(normalizedUrl)
        PRESETS[detectedPlat]?.let { preset ->
            return preset.copy(loginUrl = normalizedUrl)
        }

        val probes = linkedSetOf(
            normalizedUrl,
            "$scheme://$host",
            "https://$baseDomain",
            "https://www.$baseDomain"
        ).toList()

        return CookieLoginSpec(
            scope = "site:$baseDomain",
            label = baseDomain,
            loginUrl = normalizedUrl,
            probeUrls = probes,
            netscapeDomains = listOf(".$baseDomain"),
            primaryHeaderDomains = listOf(".$baseDomain"),
            allowedCaptureDomains = listOf(".$baseDomain"),
            authIndicatorKeys = emptySet(),
            isCustom = true
        )
    }

    fun sanitizeWebViewUserAgent(rawUa: String?): String {
        if (rawUa.isNullOrBlank()) return FALLBACK_CHROME_MOBILE_UA
        val cleaned = rawUa
            .replace("; wv)", ")")
            .replace("; wv;", ";")
            .replace(" wv)", ")")
            .let { WV_VERSION_RE.replace(it, "") }
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        return cleaned.ifBlank { FALLBACK_CHROME_MOBILE_UA }
    }

    private val SAFE_SUBRESOURCE_DATA_PREFIXES = listOf(
        "data:image/",
        "data:font/",
        "data:application/font",
        "data:application/x-font",
        "data:application/vnd.ms-fontobject",
        "data:application/octet-stream",
        "data:audio/",
        "data:video/",
        "data:text/css"
    )

    fun shouldAllowInLoginWebView(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val parsed = url.trim().toHttpUrlOrNull() ?: return false
        val scheme = parsed.scheme.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return false
        val host = parsed.host.lowercase(Locale.ROOT)
        if (isBlockedOrPrivateHost(host)) return false
        return true
    }

    fun shouldAllowSubresourceInLoginWebView(url: String?, isForMainFrame: Boolean): Boolean {
        if (url.isNullOrBlank()) return false
        if (isForMainFrame) return shouldAllowInLoginWebView(url)
        val lower = url.trim().lowercase(Locale.ROOT)
        if (lower == "about:blank") return true
        if (SAFE_SUBRESOURCE_DATA_PREFIXES.any { lower.startsWith(it) }) {
            return true
        }
        return shouldAllowInLoginWebView(url)
    }

    fun buildClearSetCookieCommands(
        spec: CookieLoginSpec,
        urlCookieSnapshot: Map<String, String?>,
        recordedDomains: Collection<String> = emptyList()
    ): List<Pair<String, String>> {
        val commands = LinkedHashSet<Pair<String, String>>()
        val discoveredNames = LinkedHashSet<String>()

        for ((probeUrl, rawCookie) in urlCookieSnapshot) {
            if (rawCookie.isNullOrBlank()) continue
            val host = probeUrl.trim().toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT).orEmpty()
            for (segment in rawCookie.split(';')) {
                val eq = segment.indexOf('=')
                val name = (if (eq > 0) segment.substring(0, eq) else segment).trim()
                if (name.isEmpty()) continue
                discoveredNames.add(name)

                commands.add(probeUrl to "$name=; Max-Age=0; Path=/")
                commands.add(probeUrl to "$name=; Max-Age=0; Path=/; Secure")
                if (host.isNotEmpty()) {
                    commands.add(probeUrl to "$name=; Max-Age=0; Domain=$host; Path=/")
                    commands.add(probeUrl to "$name=; Max-Age=0; Domain=$host; Path=/; Secure")
                    commands.add(probeUrl to "$name=; Max-Age=0; Domain=.$host; Path=/")
                    commands.add(probeUrl to "$name=; Max-Age=0; Domain=.$host; Path=/; Secure")
                }
            }
        }

        val allDomains = LinkedHashSet<String>().apply {
            addAll(spec.netscapeDomains)
            addAll(spec.allowedCaptureDomains)
            addAll(recordedDomains)
        }

        for (dom in allDomains) {
            val bare = dom.trim().trimStart('.')
            if (bare.isEmpty() || isBlockedOrPrivateHost(bare)) continue
            val targetUrl = "https://$bare"
            for (name in discoveredNames) {
                commands.add(targetUrl to "$name=; Max-Age=0; Path=/")
                commands.add(targetUrl to "$name=; Max-Age=0; Path=/; Secure")
                commands.add(targetUrl to "$name=; Max-Age=0; Domain=.$bare; Path=/")
                commands.add(targetUrl to "$name=; Max-Age=0; Domain=.$bare; Path=/; Secure")
                commands.add(targetUrl to "$name=; Max-Age=0; Domain=$bare; Path=/")
                commands.add(targetUrl to "$name=; Max-Age=0; Domain=$bare; Path=/; Secure")
            }
        }

        return commands.toList()
    }
}
