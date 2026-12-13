package com.omnidown.app.core

import com.omnidown.app.model.CookieStatusItem
import java.io.File
import java.util.Locale

class SandboxCookieStore(private val storageDir: File) {

    init {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
    }

    companion object {
        val SUPPORTED_SCOPES = listOf(
            "global",
            "bilibili",
            "douyin",
            "xiaohongshu",
            "youtube",
            "twitter",
            "instagram"
        )

        private val TRUSTED_PLATFORMS = setOf(
            "bilibili", "douyin", "xiaohongshu", "youtube", "twitter", "instagram", "tiktok"
        )

        private val SCOPE_LABELS = mapOf(
            "global" to "全局受信任平台备用",
            "bilibili" to "哔哩哔哩 (B站)",
            "douyin" to "抖音",
            "xiaohongshu" to "小红书",
            "youtube" to "YouTube",
            "twitter" to "X (Twitter)",
            "instagram" to "Instagram"
        )

        private val SCOPE_DOMAINS = mapOf(
            "bilibili" to listOf(".bilibili.com", ".bilivideo.com", ".hdslb.com"),
            "douyin" to listOf(".douyin.com", ".iesdouyin.com"),
            "xiaohongshu" to listOf(".xiaohongshu.com", ".xhscdn.com"),
            "youtube" to listOf(".youtube.com", ".googlevideo.com"),
            "twitter" to listOf(".x.com", ".twitter.com", ".twimg.com"),
            "instagram" to listOf(".instagram.com", ".cdninstagram.com"),
            "global" to listOf(
                ".bilibili.com", ".douyin.com", ".iesdouyin.com",
                ".xiaohongshu.com", ".youtube.com", ".x.com",
                ".twitter.com", ".instagram.com", ".tiktok.com"
            )
        )
    }

    private fun txtFile(scope: String) = File(storageDir, "$scope.cookies.txt")
    private fun hdrFile(scope: String) = File(storageDir, "$scope.header.txt")

    private fun looksLikeNetscape(raw: String): Boolean {
        return raw.lineSequence().any { line ->
            val s = line.trim()
            s.contains("netscape", ignoreCase = true) ||
                s.contains("http cookie file", ignoreCase = true) ||
                (!s.startsWith("#") && s.split('\t').size >= 7)
        }
    }

    fun setCookie(scope: String, rawText: String) {
        val norm = scope.trim().lowercase(Locale.ROOT)
        require(norm in SUPPORTED_SCOPES) { "不支持的平台作用域: $scope" }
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
                    val k = cols[5].trim()
                    val v = cols[6].trim()
                    if (k.isNotEmpty() && seen.add(k)) {
                        pairs.add(k to v)
                    }
                    outLines.add(line)
                }
            }
            require(pairs.isNotEmpty()) { "未能在 Netscape 文本中找到有效的 Cookie 行" }
            netscapeBody = outLines.joinToString("\n") + "\n"
        } else {
            var flat = text.lines().joinToString(" ") { it.trim() }.trim()
            if (flat.lowercase(Locale.ROOT).startsWith("cookie:")) {
                flat = flat.substring(7).trim()
            }
            for (part in flat.split(';')) {
                val p = part.trim()
                val eq = p.indexOf('=')
                if (eq > 0) {
                    val k = p.substring(0, eq).trim()
                    val v = p.substring(eq + 1).trim()
                    if (k.isNotEmpty()) pairs.add(k to v)
                }
            }
            require(pairs.isNotEmpty()) { "Cookie 格式无效，请粘贴 k=v; ... 或 Netscape cookies.txt" }
            val exp = (System.currentTimeMillis() / 1000L) + 365L * 86400L
            val domains = SCOPE_DOMAINS[norm] ?: listOf(".example.com")
            val outLines = mutableListOf("# Netscape HTTP Cookie File")
            for (d in domains) {
                for ((k, v) in pairs) {
                    outLines.add("$d\tTRUE\t/\tFALSE\t$exp\t$k\t$v")
                }
            }
            netscapeBody = outLines.joinToString("\n") + "\n"
        }

        val headerBody = pairs.joinToString("; ") { "${it.first}=${it.second}" }
        txtFile(norm).writeText(netscapeBody, Charsets.UTF_8)
        hdrFile(norm).writeText(headerBody, Charsets.UTF_8)
    }

    fun deleteCookie(scope: String) {
        val norm = scope.trim().lowercase(Locale.ROOT)
        if (norm !in SUPPORTED_SCOPES) return
        txtFile(norm).delete()
        hdrFile(norm).delete()
    }

    fun listStatus(): List<CookieStatusItem> {
        return SUPPORTED_SCOPES.map { scope ->
            val f = hdrFile(scope)
            val ok = f.exists() && f.length() > 0L
            CookieStatusItem(
                scope = scope,
                label = SCOPE_LABELS[scope] ?: scope,
                configured = ok,
                updated_at = if (ok) f.lastModified() / 1000.0 else null
            )
        }
    }

    private fun scopesForUrl(url: String): List<String> {
        val plat = UrlAndSocialParser.detectPlatform(url)
        if (plat !in TRUSTED_PLATFORMS) return emptyList()
        val list = mutableListOf<String>()
        if (plat in SUPPORTED_SCOPES) list.add(plat)
        list.add("global")
        return list
    }

    fun getHeaderForUrl(url: String): String? {
        for (scope in scopesForUrl(url)) {
            val f = hdrFile(scope)
            if (f.exists() && f.length() > 0L) {
                return f.readText(Charsets.UTF_8).trim()
            }
        }
        return null
    }

    fun getNetscapeFileForUrl(url: String): File? {
        for (scope in scopesForUrl(url)) {
            val f = txtFile(scope)
            if (f.exists() && f.length() > 0L) {
                return f
            }
        }
        return null
    }
}
