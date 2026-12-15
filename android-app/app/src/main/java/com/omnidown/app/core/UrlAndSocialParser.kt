package com.omnidown.app.core

import com.omnidown.app.model.Capabilities
import com.omnidown.app.model.ImageItem
import com.omnidown.app.model.QualityOption
import com.omnidown.app.model.ResolvedMedia
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

object UrlAndSocialParser {

    private val URL_CANDIDATE_RE = Regex("""https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""")
    private val TRAILING_PUNCT = setOf(
        '.', ',', ';', ':', '!', '?', '\'', '"', '`', '>',
        '，', '。', '！', '？', '；', '：', '、', '）', '】', '》', '”', '’'
    )
    private val ILLEGAL_FILE_RE = Regex("""[<>:"/\\|?*\x00-\x1f]+""")
    private val UNDEFINED_TOKEN_RE = Regex("""(?<=[:\[,])\s*undefined\b""")
    private val RENDER_DATA_RE = Regex(
        """<script[^>]+id=["']RENDER_DATA["'][^>]*>([\s\S]*?)</script>""",
        RegexOption.IGNORE_CASE
    )
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "heic")
    private val ALBUM_OK_CODECS = listOf("avc1", "h264", "hvc1", "hev1", "hevc")

    val PLATFORM_DOMAINS: Map<String, List<String>> = linkedMapOf(
        "bilibili" to listOf("bilibili.com", "b23.tv", "bilivideo.com", "bilivideo.cn", "hdslb.com"),
        "douyin" to listOf(
            "douyin.com", "iesdouyin.com", "douyinpic.com",
            "douyinvod.com", "douyinstatic.com", "snssdk.com", "amemv.com"
        ),
        "xiaohongshu" to listOf("xiaohongshu.com", "xhslink.com", "xhscdn.com"),
        "youtube" to listOf("youtube.com", "youtu.be", "googlevideo.com", "ytimg.com"),
        "tiktok" to listOf("tiktok.com", "tiktokcdn.com", "tiktokcdn-us.com", "tiktokcdn-eu.com", "tiktokv.com"),
        "twitter" to listOf("twitter.com", "x.com", "twimg.com", "t.co"),
        "instagram" to listOf("instagram.com", "cdninstagram.com", "instagr.am"),
        "reddit" to listOf("reddit.com", "redd.it", "v.redd.it", "i.redd.it")
    )

    fun hostMatchesDomains(host: String?, domains: List<String>): Boolean {
        val norm = (host ?: "").trim().lowercase(Locale.ROOT).trimEnd('.')
        if (norm.isEmpty()) return false
        return domains.any { d -> norm == d || norm.endsWith(".$d") }
    }

    fun detectPlatform(url: String): String {
        val trimmed = url.trim()
        val host = trimmed.toHttpUrlOrNull()?.host
            ?: runCatching { URI(trimmed).host }.getOrNull()
            ?: return "web"

        for ((plat, domains) in PLATFORM_DOMAINS) {
            if (hostMatchesDomains(host, domains)) return plat
        }
        return "web"
    }

    private fun trimUnbalancedTrailing(raw: String): String {
        var u = raw
        while (u.isNotEmpty()) {
            val last = u.last()
            if (last == ')') {
                if (u.count { it == ')' } > u.count { it == '(' }) {
                    u = u.dropLast(1)
                    continue
                }
                break
            }
            if (last == ']') {
                if (u.count { it == ']' } > u.count { it == '[' }) {
                    u = u.dropLast(1)
                    continue
                }
                break
            }
            if (last in TRAILING_PUNCT) {
                u = u.dropLast(1)
                continue
            }
            break
        }
        return u
    }

    fun extractUrls(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (match in URL_CANDIDATE_RE.findAll(text)) {
            val cleaned = trimUnbalancedTrailing(match.value)
            try {
                val uri = URI(cleaned)
                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) {
                    seen.add(cleaned)
                }
            } catch (_: Exception) {
                // skip malformed
            }
        }
        return seen.toList()
    }

    fun sanitizeFilename(title: String?, ext: String?, maxLen: Int = 80): String {
        val cleanExt = ILLEGAL_FILE_RE.replace((ext ?: "bin").trim().trimStart('.').lowercase(Locale.ROOT), "")
            .ifEmpty { "bin" }

        var stem = ILLEGAL_FILE_RE.replace((title ?: "").trim(), "_")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '_', '\t', '\r', '\n')

        val dotExt = ".$cleanExt"
        if (stem.length > dotExt.length && stem.lowercase(Locale.ROOT).endsWith(dotExt)) {
            stem = stem.dropLast(dotExt.length).trim(' ', '.', '_')
        }
        if (stem.isEmpty()) stem = "download"
        if (stem.length > maxLen) {
            var cut = stem.take(maxLen)
            if (cut.isNotEmpty() && Character.isHighSurrogate(cut.last())) {
                cut = cut.dropLast(1)
            }
            stem = cut.trimEnd(' ', '.', '_').ifEmpty { "download" }
        }
        return "$stem.$cleanExt"
    }

    fun ensureHttps(u: String): String = when {
        u.startsWith("http://") -> "https://" + u.substring(7)
        u.startsWith("//") -> "https:$u"
        else -> u
    }

    fun extractBalancedJsonObject(html: String, marker: String): JSONObject? {
        val idx = html.indexOf(marker)
        if (idx < 0) return null
        val start = html.indexOf('{', idx + marker.length)
        if (start < 0) return null

        var depth = 0
        var inStr = false
        var escape = false
        var end = -1

        for (pos in start until html.length) {
            val ch = html[pos]
            if (inStr) {
                if (escape) {
                    escape = false
                } else if (ch == '\\') {
                    escape = true
                } else if (ch == '"') {
                    inStr = false
                }
                continue
            }
            when (ch) {
                '"' -> inStr = true
                '{' -> depth += 1
                '}' -> {
                    depth -= 1
                    if (depth == 0) {
                        end = pos + 1
                        break
                    }
                }
            }
        }
        if (end < 0) return null
        val cleaned = UNDEFINED_TOKEN_RE.replace(html.substring(start, end), "null")
        return try {
            JSONObject(cleaned)
        } catch (_: Exception) {
            null
        }
    }

    fun parseXiaohongshuHtml(url: String, html: String): ResolvedMedia? {
        if (html.isBlank()) return null
        val state = extractBalancedJsonObject(html, "window.__INITIAL_STATE__") ?: return null
        val noteRoot = state.optJSONObject("note")
        val detailMap = noteRoot?.optJSONObject("noteDetailMap")
        val firstId = noteRoot?.optString("firstNoteId", "") ?: ""

        var note: JSONObject? = null
        if (firstId.isNotEmpty() && detailMap != null) {
            note = detailMap.optJSONObject(firstId)?.optJSONObject("note")
        }
        if (note == null && detailMap != null) {
            val keys = detailMap.keys()
            while (keys.hasNext()) {
                val candidate = detailMap.optJSONObject(keys.next())?.optJSONObject("note")
                if (candidate != null && candidate.length() > 0) {
                    note = candidate
                    break
                }
            }
        }
        if (note == null) {
            note = state.optJSONObject("noteData")?.optJSONObject("data")?.optJSONObject("noteData")
        }
        if (note == null) return null

        val rawTitle = note.optString("title").ifBlank { note.optString("desc", "小红书笔记") }.trim()
        val title = rawTitle.lineSequence().firstOrNull()?.take(80)?.ifBlank { "小红书笔记" } ?: "小红书笔记"
        val author = note.optJSONObject("user")?.optString("nickname")?.takeIf { it.isNotBlank() }
        val noteType = note.optString("type", "normal").lowercase(Locale.ROOT)

        val images = mutableListOf<ImageItem>()
        val liveQualities = mutableListOf<QualityOption>()
        val rawImages = note.optJSONArray("imageList") ?: JSONArray()

        for (i in 0 until rawImages.length()) {
            val item = rawImages.optJSONObject(i) ?: continue
            var imgUrl = item.optString("urlDefault")
                .ifBlank { item.optString("urlPre") }
                .ifBlank { item.optString("url") }
            if (imgUrl.isBlank()) {
                val infoList = item.optJSONArray("infoList")
                if (infoList != null && infoList.length() > 0) {
                    imgUrl = infoList.optJSONObject(infoList.length() - 1)?.optString("url") ?: ""
                }
            }
            if (imgUrl.isBlank()) continue
            imgUrl = ensureHttps(imgUrl)

            var liveUrl: String? = null
            if (item.optBoolean("livePhoto", false)) {
                val streamObj = item.optJSONObject("stream")
                if (streamObj != null) {
                    for (codec in listOf("h264", "h265", "av1")) {
                        val arr = streamObj.optJSONArray(codec)
                        val master = arr?.optJSONObject(0)?.optString("masterUrl")
                        if (!master.isNullOrBlank()) {
                            liveUrl = ensureHttps(master)
                            break
                        }
                    }
                }
            }
            if (liveUrl != null) {
                liveQualities.add(
                    QualityOption(
                        id = "live_$i",
                        label = "实况动态图 #${i + 1} (MP4)",
                        album_compatible = true,
                        recommended = liveQualities.isEmpty(),
                        direct_url = liveUrl
                    )
                )
            }

            images.add(
                ImageItem(
                    index = images.size,
                    url = imgUrl,
                    referer = "https://www.xiaohongshu.com/",
                    width = item.optInt("width", 0).takeIf { it > 0 },
                    height = item.optInt("height", 0).takeIf { it > 0 },
                    ext = "webp",
                    live_video_url = liveUrl
                )
            )
        }

        val videoQualities = mutableListOf<QualityOption>()
        val streamDict = note.optJSONObject("video")?.optJSONObject("media")?.optJSONObject("stream")
        if (streamDict != null) {
            for ((codec, albumOk) in listOf("h264" to true, "h265" to true, "av1" to false)) {
                val arr = streamDict.optJSONArray(codec) ?: continue
                for (j in 0 until arr.length()) {
                    val s = arr.optJSONObject(j) ?: continue
                    val master = s.optString("masterUrl")
                    if (master.isNotBlank()) {
                        val h = s.optInt("height", 1080).takeIf { it > 0 } ?: 1080
                        videoQualities.add(
                            QualityOption(
                                id = "${codec}_${h}_${videoQualities.size}",
                                label = "${h}P 无水印 (${codec.uppercase(Locale.ROOT)})",
                                height = h,
                                vcodec = codec,
                                filesize_approx = s.optLong("size", 0L).takeIf { it > 0L },
                                album_compatible = albumOk,
                                recommended = videoQualities.isEmpty(),
                                direct_url = ensureHttps(master)
                            )
                        )
                    }
                }
            }
        }

        if (noteType == "video" && videoQualities.isNotEmpty()) {
            val cover = images.firstOrNull()?.url
            return ResolvedMedia(
                source_url = url,
                resolved_url = url,
                platform = "xiaohongshu",
                primary_kind = "video",
                title = title,
                author = author,
                thumbnail = cover,
                referer = "https://www.xiaohongshu.com/",
                capabilities = Capabilities(
                    can_mp4 = true,
                    can_mp3 = true,
                    can_cover_png = cover != null
                ),
                qualities = videoQualities,
                images = images.take(1)
            )
        }

        if (images.isEmpty()) return null
        val hasLive = liveQualities.isNotEmpty()
        return ResolvedMedia(
            source_url = url,
            resolved_url = url,
            platform = "xiaohongshu",
            primary_kind = if (hasLive) "mixed" else if (images.size > 1) "image_set" else "image",
            title = title,
            author = author,
            thumbnail = images.first().url,
            referer = "https://www.xiaohongshu.com/",
            capabilities = Capabilities(
                can_mp4 = hasLive,
                can_mp3 = hasLive,
                can_png = true
            ),
            qualities = liveQualities,
            images = images
        )
    }

    private fun findAwemeItem(node: Any?): JSONObject? {
        when (node) {
            is JSONObject -> {
                val itemList = node.optJSONArray("item_list")
                if (itemList != null && itemList.length() > 0) {
                    val first = itemList.optJSONObject(0)
                    if (first != null) return first
                }
                val detail = node.optJSONObject("aweme_detail")
                if (detail != null && detail.length() > 0) return detail
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findAwemeItem(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findAwemeItem(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    fun parseDouyinHtml(url: String, html: String): ResolvedMedia? {
        if (html.isBlank()) return null
        var data = extractBalancedJsonObject(html, "window._ROUTER_DATA")
        if (data == null) {
            val m = RENDER_DATA_RE.find(html)
            if (m != null) {
                data = try {
                    JSONObject(URLDecoder.decode(m.groupValues[1].trim(), "UTF-8"))
                } catch (_: Exception) {
                    null
                }
            }
        }
        val item = findAwemeItem(data) ?: return null

        val rawDesc = item.optString("desc").ifBlank { item.optString("preview_title", "抖音作品") }.trim()
        val title = rawDesc.lineSequence().firstOrNull()?.take(80)?.ifBlank { "抖音作品" } ?: "抖音作品"
        val author = item.optJSONObject("author")?.optString("nickname")?.takeIf { it.isNotBlank() }

        val musicUrls = item.optJSONObject("music")?.optJSONObject("play_url")?.optJSONArray("url_list")
        val bgmUrl = musicUrls?.optString(0)?.takeIf { it.startsWith("http") }?.let { ensureHttps(it) }

        val rawImages = item.optJSONArray("images")
        if (rawImages != null && rawImages.length() > 0) {
            val images = mutableListOf<ImageItem>()
            for (i in 0 until rawImages.length()) {
                val im = rawImages.optJSONObject(i) ?: continue
                val uList = im.optJSONArray("url_list") ?: continue
                val candidates = mutableListOf<String>()
                for (j in 0 until uList.length()) {
                    val u = uList.optString(j)
                    if (u.startsWith("http")) candidates.add(u)
                }
                if (candidates.isEmpty()) continue
                val chosen = candidates.lastOrNull { !it.lowercase(Locale.ROOT).contains(".heic") }
                    ?: candidates.last()
                images.add(
                    ImageItem(
                        index = images.size,
                        url = ensureHttps(chosen),
                        referer = "https://www.douyin.com/",
                        width = im.optInt("width", 0).takeIf { it > 0 },
                        height = im.optInt("height", 0).takeIf { it > 0 },
                        ext = "webp"
                    )
                )
            }
            if (images.isNotEmpty()) {
                return ResolvedMedia(
                    source_url = url,
                    resolved_url = url,
                    platform = "douyin",
                    primary_kind = if (images.size > 1) "image_set" else "image",
                    title = title,
                    author = author,
                    thumbnail = images.first().url,
                    referer = "https://www.douyin.com/",
                    capabilities = Capabilities(
                        can_mp3 = bgmUrl != null,
                        can_png = true
                    ),
                    images = images,
                    audio_url = bgmUrl
                )
            }
        }

        val videoObj = item.optJSONObject("video")
        val playUrl = videoObj?.optJSONObject("play_addr")?.optJSONArray("url_list")?.optString(0)
        if (!playUrl.isNullOrBlank()) {
            val wmFree = ensureHttps(playUrl.replace("/playwm/", "/play/"))
            val cover = videoObj.optJSONObject("cover")?.optJSONArray("url_list")?.optString(0)
                ?.takeIf { it.startsWith("http") }?.let { ensureHttps(it) }
            return ResolvedMedia(
                source_url = url,
                resolved_url = url,
                platform = "douyin",
                primary_kind = "video",
                title = title,
                author = author,
                thumbnail = cover,
                referer = "https://www.douyin.com/",
                capabilities = Capabilities(
                    can_mp4 = true,
                    can_mp3 = true,
                    can_cover_png = cover != null
                ),
                qualities = listOf(
                    QualityOption(
                        id = "douyin_origin",
                        label = "1080P 无水印原画 · 相册兼容",
                        height = 1080,
                        album_compatible = true,
                        recommended = true,
                        direct_url = wmFree
                    )
                ),
                audio_url = bgmUrl
            )
        }

        return null
    }

    private fun isAlbumCompatibleCodec(vcodec: String?, height: Int): Boolean {
        val vc = (vcodec ?: "").lowercase(Locale.ROOT)
        if (vc.isEmpty() || vc == "none") return height <= 1080
        if (ALBUM_OK_CODECS.any { vc.startsWith(it) || vc.contains(it) }) return true
        if (listOf("vp9", "vp09", "av01", "av1").any { vc.contains(it) }) return false
        return height <= 1080
    }

    private fun qualityLabel(height: Int, albumOk: Boolean): String {
        val base = when {
            height >= 2160 -> "4K 超清 (2160P)"
            height >= 1440 -> "2K 超清 (1440P)"
            height >= 1080 -> "1080P 高清"
            height >= 720 -> "720P 清晰"
            height >= 480 -> "480P 流畅"
            else -> "${height}P"
        }
        return if (albumOk && height >= 720) "$base · 相册兼容" else base
    }

    private fun buildQualitiesFromFormats(formats: JSONArray?, playlistItem: Int? = null): List<QualityOption> {
        if (formats == null || formats.length() == 0) {
            return listOf(
                QualityOption(
                    id = "best",
                    label = "最高可用画质 · 相册兼容",
                    album_compatible = true,
                    recommended = true,
                    playlist_item = playlistItem
                )
            )
        }

        var bestAudioSize = 0L
        val byHeight = linkedMapOf<Int, MutableList<JSONObject>>()

        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            val vcodec = f.optString("vcodec", "")
            val acodec = f.optString("acodec", "")
            if (vcodec == "none" && acodec.isNotEmpty() && acodec != "none") {
                val sz = f.optLong("filesize", f.optLong("filesize_approx", 0L))
                if (sz > bestAudioSize) bestAudioSize = sz
                continue
            }
            val h = f.optInt("height", 0)
            if (vcodec != "none" && h >= 144) {
                byHeight.getOrPut(h) { mutableListOf() }.add(f)
            }
        }

        if (byHeight.isEmpty()) {
            return listOf(
                QualityOption(
                    id = "best",
                    label = "最高可用画质 · 相册兼容",
                    album_compatible = true,
                    recommended = true,
                    playlist_item = playlistItem
                )
            )
        }

        val sortedHeights = byHeight.keys.sortedDescending()
        val rawOptions = sortedHeights.map { h ->
            val group = byHeight[h]!!
            val compat = group.filter { isAlbumCompatibleCodec(it.optString("vcodec"), h) }
            val chosen = compat.firstOrNull() ?: group.first()
            val albumOk = compat.isNotEmpty()
            val vSize = chosen.optLong("filesize", chosen.optLong("filesize_approx", 0L))
            val approx = if (vSize > 0L) vSize + bestAudioSize else null
            val note = if (albumOk) null else "VP9/AV1 极速直封，部分手机原生相册需用第三方播放器打开"

            QualityOption(
                id = "${h}p",
                label = qualityLabel(h, albumOk),
                height = h,
                ext = "mp4",
                vcodec = chosen.optString("vcodec").takeIf { it.isNotEmpty() },
                filesize_approx = approx,
                album_compatible = albumOk,
                recommended = false,
                note = note,
                playlist_item = playlistItem
            )
        }

        val recIdx = rawOptions.indexOfFirst { it.album_compatible && (it.height ?: 0) <= 1080 }
            .takeIf { it >= 0 }
            ?: rawOptions.indexOfFirst { it.album_compatible }.takeIf { it >= 0 }
            ?: 0

        return rawOptions.mapIndexed { index, opt ->
            if (index == recIdx) opt.copy(recommended = true) else opt
        }
    }

    fun mapYtdlpJsonToMedia(sourceUrl: String, jsonText: String): ResolvedMedia {
        val info = JSONObject(jsonText)
        return mapYtdlpObjectToMedia(sourceUrl, info)
    }

    private fun mapYtdlpObjectToMedia(sourceUrl: String, info: JSONObject): ResolvedMedia {
        val webpageUrl = info.optString("webpage_url").ifBlank { sourceUrl }
        val detected = detectPlatform(webpageUrl)
        val ek = info.optString("extractor_key", "").lowercase(Locale.ROOT)
        val platform = if (detected != "web") detected else when {
            ek.contains("youtube") -> "youtube"
            ek.contains("bili") -> "bilibili"
            ek.contains("douyin") -> "douyin"
            ek.contains("xiaohongshu") -> "xiaohongshu"
            ek.contains("tiktok") -> "tiktok"
            ek.contains("twitter") || ek == "x" -> "twitter"
            ek.contains("instagram") -> "instagram"
            ek.contains("reddit") -> "reddit"
            else -> "web"
        }

        val title = info.optString("title", "未命名媒体").trim().ifEmpty { "未命名媒体" }
        val author = info.optString("uploader").ifBlank { info.optString("channel") }.takeIf { it.isNotBlank() }
        val thumbnail = info.optString("thumbnail").takeIf { it.startsWith("http") }
        val duration = info.optDouble("duration", -1.0).takeIf { it > 0 }

        val entries = info.optJSONArray("entries")
        if (entries != null && entries.length() > 0) {
            if (entries.length() == 1) {
                val single = entries.optJSONObject(0)
                if (single != null && single.optString("ext").lowercase(Locale.ROOT) !in IMAGE_EXTS) {
                    return mapYtdlpObjectToMedia(sourceUrl, single)
                }
            }
            val images = mutableListOf<ImageItem>()
            val videos = mutableListOf<Pair<Int, JSONObject>>()

            for (i in 0 until minOf(entries.length(), 36)) {
                val entry = entries.optJSONObject(i) ?: continue
                val ext = entry.optString("ext").lowercase(Locale.ROOT)
                val vcodec = entry.optString("vcodec")
                val eUrl = entry.optString("url")
                if ((ext in IMAGE_EXTS || vcodec == "none") && eUrl.startsWith("http") && entry.optJSONArray("formats") == null) {
                    images.add(
                        ImageItem(
                            index = images.size,
                            url = eUrl,
                            referer = webpageUrl,
                            width = entry.optInt("width", 0).takeIf { it > 0 },
                            height = entry.optInt("height", 0).takeIf { it > 0 },
                            ext = ext.ifEmpty { "jpg" }
                        )
                    )
                } else {
                    videos.add((i + 1) to entry)
                }
            }

            if (images.isNotEmpty() && videos.isEmpty()) {
                return ResolvedMedia(
                    source_url = sourceUrl,
                    resolved_url = webpageUrl,
                    platform = platform,
                    primary_kind = if (images.size > 1) "image_set" else "image",
                    title = title,
                    author = author,
                    thumbnail = thumbnail ?: images.first().url,
                    referer = webpageUrl,
                    capabilities = Capabilities(can_png = true),
                    images = images
                )
            }

            if (images.isNotEmpty() && videos.isNotEmpty()) {
                val (plIdx, firstV) = videos.first()
                val qualities = buildQualitiesFromFormats(firstV.optJSONArray("formats"), playlistItem = plIdx)
                return ResolvedMedia(
                    source_url = sourceUrl,
                    resolved_url = webpageUrl,
                    platform = platform,
                    primary_kind = "mixed",
                    title = title,
                    author = author,
                    thumbnail = thumbnail ?: images.first().url,
                    referer = webpageUrl,
                    capabilities = Capabilities(can_mp4 = true, can_mp3 = true, can_png = true),
                    qualities = qualities,
                    images = images
                )
            }
        }

        val formats = info.optJSONArray("formats")
        val extLower = info.optString("ext").lowercase(Locale.ROOT)
        if (extLower in IMAGE_EXTS && info.optString("url").startsWith("http") && (formats == null || formats.length() == 0)) {
            val imgUrl = info.optString("url")
            return ResolvedMedia(
                source_url = sourceUrl,
                resolved_url = webpageUrl,
                platform = platform,
                primary_kind = "image",
                title = title,
                author = author,
                thumbnail = thumbnail ?: imgUrl,
                referer = webpageUrl,
                capabilities = Capabilities(can_png = true),
                images = listOf(ImageItem(index = 0, url = imgUrl, referer = webpageUrl, ext = extLower))
            )
        }

        var hasAnyVideo = false
        var hasAnyAudio = false
        if (formats != null && formats.length() > 0) {
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val vc = f.optString("vcodec", "")
                val ac = f.optString("acodec", "")
                if (vc.isNotEmpty() && vc != "none") hasAnyVideo = true
                if (ac.isNotEmpty() && ac != "none") hasAnyAudio = true
            }
        } else {
            hasAnyVideo = info.optString("vcodec") != "none"
            hasAnyAudio = info.optString("acodec") != "none"
        }

        if (!hasAnyVideo) {
            return ResolvedMedia(
                source_url = sourceUrl,
                resolved_url = webpageUrl,
                platform = platform,
                primary_kind = "audio",
                title = title,
                author = author,
                thumbnail = thumbnail,
                referer = webpageUrl,
                duration = duration,
                capabilities = Capabilities(can_mp3 = true, can_cover_png = thumbnail != null)
            )
        }

        return ResolvedMedia(
            source_url = sourceUrl,
            resolved_url = webpageUrl,
            platform = platform,
            primary_kind = "video",
            title = title,
            author = author,
            thumbnail = thumbnail,
            referer = webpageUrl,
            duration = duration,
            capabilities = Capabilities(
                can_mp4 = true,
                can_mp3 = hasAnyAudio,
                can_cover_png = thumbnail != null
            ),
            qualities = buildQualitiesFromFormats(formats)
        )
    }
}
