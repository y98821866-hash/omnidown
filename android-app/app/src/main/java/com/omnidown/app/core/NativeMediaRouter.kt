package com.omnidown.app.core

import com.omnidown.app.OmniApplication
import com.omnidown.app.model.Capabilities
import com.omnidown.app.model.FileInfo
import com.omnidown.app.model.ImageItem
import com.omnidown.app.model.QualityOption
import com.omnidown.app.model.ResolvedMedia
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit

class NativeMediaRouter(
    private val app: OmniApplication,
    private val cookieStore: SandboxCookieStore
) {
    companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Mobile/15E148 Safari/604.1"

        private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "avif", "heic")
        private val VIDEO_EXTS = setOf("mp4", "m4v", "mov", "webm", "mkv")
        private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
        private val AWEME_ID_RE = Regex("""/(?:video|note|slides)/(\d{15,22})""")
        private val FNAME_STAR_RE = Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)''([^;\s]+)""")
        private val FNAME_PLAIN_RE = Regex("""filename\s*=\s*"?([^";]+)"?""")
    }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private data class HopResult(
        val directMedia: ResolvedMedia?,
        val finalUrl: String,
        val htmlText: String?
    )

    private fun extractFilenameAndExt(url: String, cdHeader: String?, mime: String): Pair<String, String> {
        var fname = ""
        if (!cdHeader.isNullOrBlank()) {
            val star = FNAME_STAR_RE.find(cdHeader)
            if (star != null) {
                fname = URLDecoder.decode(star.groupValues[1], "UTF-8").trim()
            } else {
                val plain = FNAME_PLAIN_RE.find(cdHeader)
                if (plain != null) {
                    fname = URLDecoder.decode(plain.groupValues[1].trim(), "UTF-8")
                }
            }
        }
        if (fname.isBlank()) {
            val path = try {
                URLDecoder.decode(URI(url).path ?: "", "UTF-8")
            } catch (_: Exception) {
                ""
            }
            fname = path.trimEnd('/').substringAfterLast('/').ifBlank { "download" }
        }
        val ext = if (fname.contains('.') && !fname.endsWith('.')) {
            fname.substringAfterLast('.').lowercase(Locale.ROOT)
        } else {
            when {
                mime.startsWith("image/") -> mime.removePrefix("image/").replace("jpeg", "jpg")
                mime.startsWith("video/") -> mime.removePrefix("video/")
                mime.startsWith("audio/") -> mime.removePrefix("audio/").replace("mpeg", "mp3")
                mime == "application/pdf" -> "pdf"
                mime == "application/zip" -> "zip"
                else -> "bin"
            }.also { fname = "$fname.$it" }
        }
        return fname to ext
    }

    private fun inspectUrlHopByHop(sourceUrl: String, userAgent: String = DESKTOP_UA): HopResult {
        var currentUrl = sourceUrl
        for (hop in 0..6) {
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", userAgent)
                .header("Accept-Language", "zh-CN,zh;q=0.9")

            // Strictly attach cookie only when current hop hostname matches trusted platform domains
            cookieStore.getHeaderForUrl(currentUrl)?.let { ck ->
                reqBuilder.header("Cookie", ck)
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code in listOf(301, 302, 303, 307, 308)) {
                    val loc = resp.header("Location") ?: return HopResult(null, currentUrl, null)
                    currentUrl = URI(currentUrl).resolve(loc.trim()).toString()
                    return@use
                }

                if (!resp.isSuccessful) {
                    return HopResult(null, currentUrl, null)
                }

                val rawCt = (resp.header("Content-Type") ?: "")
                    .substringBefore(';')
                    .trim()
                    .lowercase(Locale.ROOT)
                val sizeBytes = resp.header("Content-Length")?.toLongOrNull()
                val cdHeader = resp.header("Content-Disposition")

                if (rawCt == "text/html" || rawCt == "application/xhtml+xml" || (rawCt.isEmpty() && cdHeader == null)) {
                    val bodyBytes = resp.body?.source()?.let { src ->
                        src.request(1_572_864L)
                        src.buffer.snapshot().toByteArray()
                    } ?: ByteArray(0)
                    val html = String(bodyBytes, Charsets.UTF_8)
                    return HopResult(null, currentUrl, html)
                }

                if (rawCt.startsWith("text/") || rawCt == "application/json") {
                    return HopResult(null, currentUrl, null)
                }

                val (filename, ext) = extractFilenameAndExt(currentUrl, cdHeader, rawCt)
                val stem = filename.substringBeforeLast('.').ifBlank { filename }
                val plat = UrlAndSocialParser.detectPlatform(currentUrl).let { if (it == "web") "direct" else it }

                if (rawCt.startsWith("image/") || (rawCt == "application/octet-stream" && ext in IMAGE_EXTS)) {
                    return HopResult(
                        ResolvedMedia(
                            source_url = sourceUrl,
                            resolved_url = currentUrl,
                            platform = plat,
                            primary_kind = "image",
                            title = stem,
                            thumbnail = currentUrl,
                            referer = currentUrl,
                            capabilities = Capabilities(can_png = true, can_raw_file = true),
                            images = listOf(ImageItem(index = 0, url = currentUrl, referer = currentUrl, ext = ext)),
                            file_info = FileInfo(filename = filename, ext = ext, mime_type = rawCt.ifEmpty { "image/$ext" }, size_bytes = sizeBytes)
                        ),
                        currentUrl,
                        null
                    )
                }

                if (rawCt.startsWith("video/") || (rawCt == "application/octet-stream" && ext in VIDEO_EXTS)) {
                    return HopResult(
                        ResolvedMedia(
                            source_url = sourceUrl,
                            resolved_url = currentUrl,
                            platform = plat,
                            primary_kind = "video",
                            title = stem,
                            referer = currentUrl,
                            capabilities = Capabilities(can_mp4 = true, can_mp3 = true, can_raw_file = true),
                            qualities = listOf(
                                QualityOption(
                                    id = "direct",
                                    label = "原画直链 · 相册兼容",
                                    ext = "mp4",
                                    filesize_approx = sizeBytes,
                                    album_compatible = true,
                                    recommended = true,
                                    direct_url = currentUrl
                                )
                            ),
                            file_info = FileInfo(filename = filename, ext = ext, mime_type = rawCt.ifEmpty { "video/mp4" }, size_bytes = sizeBytes)
                        ),
                        currentUrl,
                        null
                    )
                }

                if (rawCt.startsWith("audio/") || (rawCt == "application/octet-stream" && ext in AUDIO_EXTS)) {
                    return HopResult(
                        ResolvedMedia(
                            source_url = sourceUrl,
                            resolved_url = currentUrl,
                            platform = plat,
                            primary_kind = "audio",
                            title = stem,
                            referer = currentUrl,
                            capabilities = Capabilities(can_mp3 = true, can_raw_file = true),
                            audio_url = currentUrl,
                            file_info = FileInfo(filename = filename, ext = ext, mime_type = rawCt.ifEmpty { "audio/mpeg" }, size_bytes = sizeBytes)
                        ),
                        currentUrl,
                        null
                    )
                }

                return HopResult(
                    ResolvedMedia(
                        source_url = sourceUrl,
                        resolved_url = currentUrl,
                        platform = "direct",
                        primary_kind = "file",
                        title = stem,
                        referer = currentUrl,
                        capabilities = Capabilities(can_raw_file = true),
                        file_info = FileInfo(filename = filename, ext = ext, mime_type = rawCt.ifEmpty { "application/octet-stream" }, size_bytes = sizeBytes)
                    ),
                    currentUrl,
                    null
                )
            }
        }
        return HopResult(null, currentUrl, null)
    }

    private fun resolveDouyinNative(sourceUrl: String): ResolvedMedia? {
        val hop = inspectUrlHopByHop(sourceUrl, userAgent = MOBILE_UA)
        if (hop.htmlText != null) {
            UrlAndSocialParser.parseDouyinHtml(hop.finalUrl, hop.htmlText)?.let {
                return it.copy(source_url = sourceUrl)
            }
        }
        val awemeId = AWEME_ID_RE.find(hop.finalUrl)?.groupValues?.get(1)
            ?: Regex("""modal_id=(\d+)""").find(hop.finalUrl)?.groupValues?.get(1)
        if (!awemeId.isNullOrBlank()) {
            val shareUrl = "https://www.iesdouyin.com/share/video/$awemeId/"
            if (shareUrl != hop.finalUrl) {
                val shareHop = inspectUrlHopByHop(shareUrl, userAgent = MOBILE_UA)
                if (shareHop.htmlText != null) {
                    UrlAndSocialParser.parseDouyinHtml(shareUrl, shareHop.htmlText)?.let {
                        return it.copy(source_url = sourceUrl)
                    }
                }
            }
        }
        return null
    }

    private suspend fun resolveViaEmbeddedYtdlp(sourceUrl: String, targetUrl: String): ResolvedMedia {
        app.awaitEngineReady()
        val req = YoutubeDLRequest(targetUrl).apply {
            addOption("--dump-single-json")
            addOption("--no-playlist")
            addOption("--skip-download")
            addOption("--socket-timeout", 15)
            cookieStore.getNetscapeFileForUrl(targetUrl)?.let { cf ->
                addOption("--cookies", cf.absolutePath)
            }
        }
        val resp = YoutubeDL.getInstance().execute(req)
        val jsonLine = resp.out.lineSequence().lastOrNull { it.trim().startsWith("{") }
            ?: throw IllegalStateException("未获取到有效媒体描述")
        return UrlAndSocialParser.mapYtdlpJsonToMedia(sourceUrl, jsonLine)
    }

    suspend fun resolve(rawText: String): ResolvedMedia {
        val urls = UrlAndSocialParser.extractUrls(rawText)
        if (urls.isEmpty()) {
            throw IllegalArgumentException("未检测到有效链接，请粘贴包含 http:// 或 https:// 的网址或分享口令")
        }
        val targetUrl = urls.first()
        val initialPlat = UrlAndSocialParser.detectPlatform(targetUrl)

        if (initialPlat == "douyin") {
            runCatching { resolveDouyinNative(targetUrl) }.getOrNull()?.let { return it }
        }

        val hop = runCatching { inspectUrlHopByHop(targetUrl) }.getOrNull()
        if (hop?.directMedia != null) {
            return hop.directMedia
        }

        val expandedUrl = hop?.finalUrl ?: targetUrl
        val effectivePlat = UrlAndSocialParser.detectPlatform(expandedUrl).let {
            if (it == "web") initialPlat else it
        }

        if (effectivePlat == "xiaohongshu" && hop?.htmlText != null) {
            UrlAndSocialParser.parseXiaohongshuHtml(expandedUrl, hop.htmlText)?.let {
                return it.copy(source_url = targetUrl)
            }
        }
        if (effectivePlat == "douyin" && initialPlat != "douyin") {
            runCatching { resolveDouyinNative(expandedUrl) }.getOrNull()?.let {
                return it.copy(source_url = targetUrl)
            }
        }

        return try {
            resolveViaEmbeddedYtdlp(targetUrl, expandedUrl)
        } catch (e: Exception) {
            val msg = (e.message ?: "").lowercase(Locale.ROOT)
            val authTriggered = listOf(
                "cookie", "login", "sign in", "401", "403", "captcha", "members", "age", "private", "bot"
            ).any { msg.contains(it) }
            if (effectivePlat in setOf("douyin", "xiaohongshu", "bilibili", "instagram", "twitter", "youtube", "tiktok") &&
                (authTriggered || effectivePlat in setOf("douyin", "xiaohongshu"))
            ) {
                val label = SandboxCookieStore.SCOPE_LABELS[effectivePlat] ?: effectivePlat
                throw IllegalStateException("该平台（$label [$effectivePlat]）触发了登录或访问限制，请直接点击下方一键登录该平台并自动重试。")
            }
            if (authTriggered) {
                val hostLabel = runCatching { URI(expandedUrl).host?.removePrefix("www.") }.getOrNull().orEmpty()
                val siteTag = if (hostLabel.isNotBlank()) "（$hostLabel）" else ""
                throw IllegalStateException("该网站${siteTag}触发了登录或访问限制 [target:$expandedUrl]，请点击下方打开网页登录保存 Cookie 后自动重试。")
            }
            throw IllegalStateException("未能从该链接识别出可下载的视频、音频、图片或文件：${e.message ?: "请检查链接是否有效"}")
        }
    }
}
