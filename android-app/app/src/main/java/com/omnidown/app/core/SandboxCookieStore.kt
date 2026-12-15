package com.omnidown.app.core

import com.omnidown.app.model.CookieStatusItem
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.util.Locale

data class CaptureSaveOutcome(
    val saved: Boolean,
    val needsForceConfirm: Boolean,
    val scope: String,
    val label: String,
    val cookieCount: Int,
    val message: String
)

class SandboxCookieStore(private val storageDir: File) {

    init {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
    }

    companion object {
        private const val CUSTOM_FILE_PREFIX = "site__"
        private val CONTROL_CHARS_RE = Regex("""[\x00-\x1f\x7f]+""")

        val SUPPORTED_SCOPES = listOf(
            "bilibili",
            "douyin",
            "xiaohongshu",
            "youtube",
            "twitter",
            "instagram",
            "tiktok",
            "global"
        )

        private val TRUSTED_PLATFORMS = setOf(
            "bilibili", "douyin", "xiaohongshu", "youtube", "twitter", "instagram", "tiktok"
        )

        val SCOPE_LABELS = mapOf(
            "global" to "全局受信任平台备用",
            "bilibili" to "哔哩哔哩 (B站)",
            "douyin" to "抖音",
            "xiaohongshu" to "小红书",
            "youtube" to "YouTube",
            "twitter" to "X (Twitter)",
            "instagram" to "Instagram",
            "tiktok" to "TikTok"
        )

        private val SCOPE_DOMAINS = mapOf(
            "bilibili" to listOf(".bilibili.com", ".bilivideo.com", ".bilivideo.cn", ".hdslb.com"),
            "douyin" to listOf(
                ".douyin.com", ".iesdouyin.com", ".douyinpic.com",
                ".douyinvod.com", ".douyinstatic.com", ".snssdk.com", ".amemv.com"
            ),
            "xiaohongshu" to listOf(".xiaohongshu.com", ".xhscdn.com"),
            "youtube" to listOf(".youtube.com", ".googlevideo.com"),
            "twitter" to listOf(".x.com", ".twitter.com", ".twimg.com"),
            "instagram" to listOf(".instagram.com", ".cdninstagram.com"),
            "tiktok" to listOf(
                ".tiktok.com", ".tiktokcdn.com", ".tiktokcdn-us.com", ".tiktokcdn-eu.com", ".tiktokv.com"
            ),
            "global" to listOf(
                ".bilibili.com", ".bilivideo.com", ".bilivideo.cn", ".hdslb.com",
                ".douyin.com", ".iesdouyin.com", ".douyinpic.com", ".douyinvod.com", ".douyinstatic.com",
                ".xiaohongshu.com", ".xhscdn.com",
                ".youtube.com", ".googlevideo.com",
                ".x.com", ".twitter.com", ".twimg.com",
                ".instagram.com", ".cdninstagram.com",
                ".tiktok.com", ".tiktokcdn.com", ".tiktokcdn-us.com", ".tiktokcdn-eu.com", ".tiktokv.com"
            )
        )
    }

    private fun sanitizeToken(raw: String): String =
        CONTROL_CHARS_RE.replace(raw, "").trim()

    private fun resolveFileKey(scope: String): String {
        val norm = scope.trim().lowercase(Locale.ROOT)
        if (norm in SUPPORTED_SCOPES) return norm
        if (norm.startsWith("site:")) {
            val dom = norm.removePrefix("site:").trim()
            val base = CookiePlatformRegistry.extractRegistrableDomain(dom)
            return "$CUSTOM_FILE_PREFIX$base"
        }
        throw IllegalArgumentException("不支持的平台作用域: $scope")
    }

    private fun txtFileByKey(fileKey: String) = File(storageDir, "$fileKey.cookies.txt")
    private fun hdrFileByKey(fileKey: String) = File(storageDir, "$fileKey.header.txt")

    private fun looksLikeNetscape(raw: String): Boolean {
        return raw.lineSequence().any { line ->
            val s = line.trim()
            s.contains("netscape", ignoreCase = true) ||
                s.contains("http cookie file", ignoreCase = true) ||
                (!s.startsWith("#") && s.split('\t').size >= 7)
        }
    }

    private fun parseCookieHeaderPairs(rawCookieHeader: String): List<Pair<String, String>> {
        val pairs = mutableListOf<Pair<String, String>>()
        var flat = rawCookieHeader.lines().joinToString(" ") { it.trim() }.trim()
        if (flat.lowercase(Locale.ROOT).startsWith("cookie:")) {
            flat = flat.substring(7).trim()
        }
        for (part in flat.split(';')) {
            val p = part.trim()
            val eq = p.indexOf('=')
            if (eq > 0) {
                val k = sanitizeToken(p.substring(0, eq))
                val v = sanitizeToken(p.substring(eq + 1))
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    pairs.add(k to v)
                }
            }
        }
        return pairs
    }

    fun setCookie(scope: String, rawText: String) {
        val fileKey = resolveFileKey(scope)
        val norm = scope.trim().lowercase(Locale.ROOT)
        val text = rawText.trim()
        if (text.isEmpty()) {
            deleteCookie(norm)
            return
        }

        val pairs = mutableListOf<Pair<String, String>>()
        val netscapeBody: String

        if (looksLikeNetscape(text)) {
            val seen = HashSet<String>()
            val outLines = mutableListOf("# Netscape HTTP Cookie File")
            for (line in text.lines()) {
                var s = line.trim()
                if (s.isEmpty()) continue
                if (s.startsWith("#HttpOnly_")) s = s.removePrefix("#HttpOnly_")
                if (s.startsWith("#")) continue
                val cols = s.split('\t')
                if (cols.size >= 7) {
                    val rawDom = sanitizeToken(cols[0])
                    val rawPath = sanitizeToken(cols[2]).ifEmpty { "/" }
                    val rawSec = sanitizeToken(cols[3]).uppercase(Locale.ROOT)
                    val rawExp = sanitizeToken(cols[4]).toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    val k = sanitizeToken(cols[5])
                    val v = sanitizeToken(cols[6])
                    if (rawDom.isEmpty() || k.isEmpty() || v.isEmpty()) continue

                    // Enforce MozillaCookieJar invariant (initial_dot == include_subdomains) & __Host- rules
                    val normalizedDom = if (k.startsWith("__Host-")) {
                        rawDom.trimStart('.')
                    } else if (!rawDom.startsWith(".")) {
                        ".$rawDom"
                    } else {
                        rawDom
                    }
                    val includeSub = if (normalizedDom.startsWith(".")) "TRUE" else "FALSE"
                    val secureCol = if (rawSec == "TRUE" || k.startsWith("__Secure-") || k.startsWith("__Host-")) {
                        "TRUE"
                    } else {
                        "FALSE"
                    }
                    val pathCol = if (k.startsWith("__Host-")) "/" else rawPath

                    if (!k.startsWith("__Host-") && seen.add(k)) {
                        pairs.add(k to v)
                    } else if (k.startsWith("__Host-") && pairs.isEmpty() && seen.add(k)) {
                        pairs.add(k to v)
                    }
                    outLines.add("$normalizedDom\t$includeSub\t$pathCol\t$secureCol\t$rawExp\t$k\t$v")
                }
            }
            require(outLines.size > 1 && pairs.isNotEmpty()) { "未能在 Netscape 文本中找到有效的 Cookie 行" }
            netscapeBody = outLines.joinToString("\n") + "\n"
        } else {
            pairs.addAll(parseCookieHeaderPairs(text))
            require(pairs.isNotEmpty()) { "Cookie 格式无效，请粘贴 k=v; ... 或 Netscape cookies.txt" }
            val exp = (System.currentTimeMillis() / 1000L) + 365L * 86400L
            val domains = if (norm.startsWith("site:")) {
                val base = CookiePlatformRegistry.extractRegistrableDomain(norm.removePrefix("site:"))
                listOf(".$base")
            } else {
                SCOPE_DOMAINS[norm] ?: listOf(".example.com")
            }
            val primaryBareHost = domains.first().trimStart('.')
            val outLines = mutableListOf("# Netscape HTTP Cookie File")
            for ((k, v) in pairs) {
                if (k.startsWith("__Host-")) {
                    outLines.add("$primaryBareHost\tFALSE\t/\tTRUE\t$exp\t$k\t$v")
                } else {
                    val sec = if (k.startsWith("__Secure-")) "TRUE" else "FALSE"
                    for (d in domains) {
                        val dotDom = if (d.startsWith(".")) d else ".$d"
                        outLines.add("$dotDom\tTRUE\t/\t$sec\t$exp\t$k\t$v")
                    }
                }
            }
            netscapeBody = outLines.joinToString("\n") + "\n"
        }

        val headerPairs = pairs.filterNot { it.first.startsWith("__Host-") }.ifEmpty { pairs }
        val headerBody = headerPairs.joinToString("; ") { "${it.first}=${it.second}" }
        txtFileByKey(fileKey).writeText(netscapeBody, Charsets.UTF_8)
        hdrFileByKey(fileKey).writeText(headerBody, Charsets.UTF_8)
    }

    private data class NetscapeCookieEntry(
        val value: String,
        val secure: Boolean
    )

    fun saveCapturedCookies(
        targetScopeOrUrl: String,
        urlCookieMap: Map<String, String>,
        forceSaveGuest: Boolean = false
    ): CaptureSaveOutcome {
        val spec = CookiePlatformRegistry.resolveSpec(targetScopeOrUrl)
        val fileKey = resolveFileKey(spec.scope)

        // domain (leading dot for domain cookies, no dot for __Host- host-only cookies) -> (name -> entry)
        val perDomainCookies = LinkedHashMap<String, LinkedHashMap<String, NetscapeCookieEntry>>()
        // Flat header map ONLY accepts non-__Host- cookies from primaryHeaderDomains (never cross-domain IdP like accounts.google.com)
        val primaryFlatHeader = LinkedHashMap<String, String>()
        val primaryPropagatableEntries = LinkedHashMap<String, NetscapeCookieEntry>()
        val observedAuthKeys = HashMap<String, String>()
        var totalAcceptedCount = 0

        for ((probeUrl, rawCookieStr) in urlCookieMap) {
            if (rawCookieStr.isBlank()) continue
            val parsedUrl = probeUrl.trim().toHttpUrlOrNull() ?: continue
            val host = parsedUrl.host.lowercase(Locale.ROOT)

            // CRITICAL SECURITY GATE: strictly discard cookies from any out-of-scope domain!
            if (!spec.isAllowedCaptureHost(host)) {
                continue
            }

            val pairs = parseCookieHeaderPairs(rawCookieStr)
            if (pairs.isEmpty()) continue

            val isHttps = parsedUrl.isHttps
            val regDom = ".${CookiePlatformRegistry.extractRegistrableDomain(host)}"
            val isPrimaryHost = spec.isPrimaryHeaderHost(host)

            for ((k, v) in pairs) {
                val isHostPrefix = k.startsWith("__Host-")
                val secureFlag = isHttps || isHostPrefix || k.startsWith("__Secure-")
                val targetDomKey = if (isHostPrefix) host else regDom

                val bucket = perDomainCookies.getOrPut(targetDomKey) { LinkedHashMap() }
                if (!bucket.containsKey(k)) {
                    totalAcceptedCount++
                }
                val entry = NetscapeCookieEntry(value = v, secure = secureFlag)
                bucket[k] = entry
                observedAuthKeys[k.lowercase(Locale.ROOT)] = v

                if (isPrimaryHost && !isHostPrefix) {
                    primaryFlatHeader[k] = v
                    primaryPropagatableEntries[k] = entry
                }
            }
        }

        if (totalAcceptedCount == 0) {
            return CaptureSaveOutcome(
                saved = false,
                needsForceConfirm = false,
                scope = spec.scope,
                label = spec.label,
                cookieCount = 0,
                message = "尚未检测到 ${spec.label} 域名下的有效 Cookie，请先在页面中完成登录"
            )
        }

        if (!spec.isCustom && spec.authIndicatorKeys.isNotEmpty() && !forceSaveGuest) {
            val hasAuthKey = spec.authIndicatorKeys.any { indicator ->
                val v = observedAuthKeys[indicator.lowercase(Locale.ROOT)]
                !v.isNullOrBlank() && !(indicator.equals("LOGIN_STATUS", ignoreCase = true) && v == "0")
            }
            if (!hasAuthKey) {
                return CaptureSaveOutcome(
                    saved = false,
                    needsForceConfirm = true,
                    scope = spec.scope,
                    label = spec.label,
                    cookieCount = totalAcceptedCount,
                    message = "暂未检测到 ${spec.label} 的账号登录凭证（当前仅包含访客临时 Cookie）"
                )
            }
        }

        // Propagate ONLY primary domain (non-__Host-) cookies to CDN companion domains
        if (primaryPropagatableEntries.isNotEmpty()) {
            for (companionDom in spec.netscapeDomains) {
                val existingBucket = perDomainCookies.getOrPut(companionDom) { LinkedHashMap() }
                for ((k, entry) in primaryPropagatableEntries) {
                    existingBucket.putIfAbsent(k, entry)
                }
            }
        }

        val exp = (System.currentTimeMillis() / 1000L) + 365L * 86400L
        val outLines = mutableListOf("# Netscape HTTP Cookie File")
        for ((domKey, entries) in perDomainCookies) {
            val includeSub = if (domKey.startsWith(".")) "TRUE" else "FALSE"
            for ((k, entry) in entries) {
                val secCol = if (entry.secure) "TRUE" else "FALSE"
                outLines.add("$domKey\t$includeSub\t/\t$secCol\t$exp\t$k\t${entry.value}")
            }
        }

        txtFileByKey(fileKey).writeText(outLines.joinToString("\n") + "\n", Charsets.UTF_8)
        // Flat header file ONLY accepts cookies from primaryHeaderDomains (never cross-domain IdP like accounts.google.com)
        val headerContent = if (primaryFlatHeader.isNotEmpty()) {
            primaryFlatHeader.entries.joinToString("; ") { "${it.key}=${it.value}" }
        } else {
            perDomainCookies
                .filterKeys { spec.isPrimaryHeaderHost(it.trimStart('.')) }
                .values
                .flatMap { it.entries }
                .take(1)
                .joinToString("; ") { "${it.key}=${it.value.value}" }
        }
        if (headerContent.isNotEmpty()) {
            hdrFileByKey(fileKey).writeText(headerContent, Charsets.UTF_8)
        } else {
            hdrFileByKey(fileKey).delete()
        }

        return CaptureSaveOutcome(
            saved = true,
            needsForceConfirm = false,
            scope = spec.scope,
            label = spec.label,
            cookieCount = totalAcceptedCount,
            message = "已自动提取并保存 ${spec.label} 登录态（共 $totalAcceptedCount 项凭证）"
        )
    }

    fun readRecordedDomains(scope: String): Set<String> {
        val fileKey = runCatching { resolveFileKey(scope) }.getOrNull() ?: return emptySet()
        val f = txtFileByKey(fileKey)
        if (!f.exists()) return emptySet()
        val domains = LinkedHashSet<String>()
        runCatching {
            f.useLines { lines ->
                for (line in lines) {
                    val s = line.trim()
                    if (s.isEmpty() || s.startsWith("#")) continue
                    val col0 = s.substringBefore('\t').trim()
                    if (col0.isNotEmpty()) domains.add(col0)
                }
            }
        }
        return domains
    }

    fun deleteCookie(scope: String) {
        val fileKey = runCatching { resolveFileKey(scope) }.getOrNull() ?: return
        txtFileByKey(fileKey).delete()
        hdrFileByKey(fileKey).delete()
    }

    private fun listConfiguredCustomDomains(): List<String> {
        val files = storageDir.listFiles() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && it.name.startsWith(CUSTOM_FILE_PREFIX) && it.name.endsWith(".cookies.txt") && it.length() > 0L }
            .map { it.name.removePrefix(CUSTOM_FILE_PREFIX).removeSuffix(".cookies.txt") }
            .filter { !CookiePlatformRegistry.isBlockedOrPrivateHost(it) }
            .sorted()
            .toList()
    }

    fun listStatus(): List<CookieStatusItem> {
        val result = mutableListOf<CookieStatusItem>()

        for (scope in CookiePlatformRegistry.PRESET_ORDER) {
            val preset = CookiePlatformRegistry.getPreset(scope)
            val tf = txtFileByKey(scope)
            val hf = hdrFileByKey(scope)
            val ok = (tf.exists() && tf.length() > 0L) || (hf.exists() && hf.length() > 0L)
            val lastMod = maxOf(if (tf.exists()) tf.lastModified() else 0L, if (hf.exists()) hf.lastModified() else 0L)
            result.add(
                CookieStatusItem(
                    scope = scope,
                    label = SCOPE_LABELS[scope] ?: preset?.label ?: scope,
                    configured = ok,
                    updated_at = if (ok && lastMod > 0L) lastMod / 1000.0 else null,
                    can_web_login = true,
                    login_url = preset?.loginUrl,
                    is_custom = false
                )
            )
        }

        for (dom in listConfiguredCustomDomains()) {
            val tf = txtFileByKey("$CUSTOM_FILE_PREFIX$dom")
            result.add(
                CookieStatusItem(
                    scope = "site:$dom",
                    label = dom,
                    configured = true,
                    updated_at = tf.lastModified() / 1000.0,
                    can_web_login = true,
                    login_url = "https://$dom/",
                    is_custom = true
                )
            )
        }

        val gtf = txtFileByKey("global")
        val ghf = hdrFileByKey("global")
        val gOk = (gtf.exists() && gtf.length() > 0L) || (ghf.exists() && ghf.length() > 0L)
        val gMod = maxOf(if (gtf.exists()) gtf.lastModified() else 0L, if (ghf.exists()) ghf.lastModified() else 0L)
        result.add(
            CookieStatusItem(
                scope = "global",
                label = SCOPE_LABELS["global"] ?: "全局受信任平台备用",
                configured = gOk,
                updated_at = if (gOk && gMod > 0L) gMod / 1000.0 else null,
                can_web_login = false,
                login_url = null,
                is_custom = false
            )
        )

        return result
    }

    private fun fileKeysForUrl(url: String): List<String> {
        val keys = mutableListOf<String>()
        val plat = UrlAndSocialParser.detectPlatform(url)
        if (plat in TRUSTED_PLATFORMS) {
            keys.add(plat)
            keys.add("global")
            return keys
        }

        val host = url.trim().toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return emptyList()
        if (host.isBlank()) return emptyList()

        val matchedCustom = listConfiguredCustomDomains()
            .filter { dom -> host == dom || host.endsWith(".$dom") }
            .sortedByDescending { it.length }

        for (dom in matchedCustom) {
            keys.add("$CUSTOM_FILE_PREFIX$dom")
        }
        return keys
    }

    fun getHeaderForUrl(url: String): String? {
        for (key in fileKeysForUrl(url)) {
            val f = hdrFileByKey(key)
            if (f.exists() && f.length() > 0L) {
                return f.readText(Charsets.UTF_8).trim()
            }
        }
        return null
    }

    fun getNetscapeFileForUrl(url: String): File? {
        for (key in fileKeysForUrl(url)) {
            val f = txtFileByKey(key)
            if (f.exists() && f.length() > 0L) {
                return f
            }
        }
        return null
    }
}
