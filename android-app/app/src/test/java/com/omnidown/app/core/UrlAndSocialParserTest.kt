package com.omnidown.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlAndSocialParserTest {

    @Test
    fun extractsUrlsFromChineseShareCopyAndStripsPunctuation() {
        val copy = "7.46 复制打开抖音 https://v.douyin.com/iYAbc12/，再看小红书 http://xhslink.com/a/XyZ98！（超赞）"
        val urls = UrlAndSocialParser.extractUrls(copy)
        assertEquals(
            listOf("https://v.douyin.com/iYAbc12/", "http://xhslink.com/a/XyZ98"),
            urls
        )
    }

    @Test
    fun detectsPlatformStrictlyWithoutSubstringFalsePositives() {
        assertEquals("reddit", UrlAndSocialParser.detectPlatform("https://www.reddit.com/r/videos/1"))
        assertEquals("web", UrlAndSocialParser.detectPlatform("https://www.dropbox.com/s/1/a.mp4"))
        assertEquals("web", UrlAndSocialParser.detectPlatform("https://bilibili.com.evil.example/v"))
        assertEquals("twitter", UrlAndSocialParser.detectPlatform("https://x.com/u/status/1"))
        assertEquals("douyin", UrlAndSocialParser.detectPlatform("https://v.douyin.com/abc/"))
        assertEquals("xiaohongshu", UrlAndSocialParser.detectPlatform("http://xhslink.com/a/123"))
        assertEquals("bilibili", UrlAndSocialParser.detectPlatform("https://b23.tv/xyz"))
    }

    @Test
    fun sanitizesFilenameWithoutDoubleExtensions() {
        assertEquals("manual.pdf", UrlAndSocialParser.sanitizeFilename("manual.pdf", "pdf"))
        assertEquals("报告2026.pdf", UrlAndSocialParser.sanitizeFilename("报告2026.PDF", "pdf"))
        val dirty = UrlAndSocialParser.sanitizeFilename("4K/超清:测试*?\"<>|", "mp4")
        assertTrue(dirty.endsWith(".mp4"))
        assertFalse(dirty.contains("/"))
        assertFalse(dirty.contains(":"))
    }

    @Test
    fun parsesXiaohongshuGalleryWithLivePhotoAndDouyinGalleryWithBgm() {
        val xhsHtml = """
            <html><script>
            window.__INITIAL_STATE__={"note":{"firstNoteId":"66a1","noteDetailMap":{"66a1":{"note":{
              "title":"海边穿搭","type":"normal","unused":undefined,
              "imageList":[
                {"urlDefault":"http://sns-webpic-qc.xhscdn.com/1.webp","width":1080,"height":1440,"livePhoto":false},
                {"urlDefault":"http://sns-webpic-qc.xhscdn.com/2.webp","width":1080,"height":1440,"livePhoto":true,
                 "stream":{"h264":[{"masterUrl":"http://sns-video-bd.xhscdn.com/live.mp4"}]}}
              ]
            }}}}}
            </script></html>
        """.trimIndent()
        val xhs = UrlAndSocialParser.parseXiaohongshuHtml("https://www.xiaohongshu.com/explore/66a1", xhsHtml)
        assertNotNull(xhs)
        assertEquals(2, xhs!!.images.size)
        assertTrue(xhs.images[0].url.startsWith("https://"))
        assertTrue(xhs.capabilities.can_png)
        assertTrue(xhs.capabilities.can_mp4)

        val dyHtml = """
            <html><script>
            window._ROUTER_DATA = {"loaderData":{"page":{"videoInfoRes":{"item_list":[{
              "desc":"街拍随手拍",
              "images":[{"url_list":["https://p3.douyinpic.com/img1.webp"]}],
              "music":{"play_url":{"url_list":["https://sf3.douyinstatic.com/bgm.mp3"]}}
            }]}}}}
            </script></html>
        """.trimIndent()
        val dy = UrlAndSocialParser.parseDouyinHtml("https://www.iesdouyin.com/share/note/1", dyHtml)
        assertNotNull(dy)
        assertTrue(dy!!.capabilities.can_png)
        assertTrue(dy.capabilities.can_mp3)
        assertEquals("https://sf3.douyinstatic.com/bgm.mp3", dy.audio_url)
    }

    @Test
    fun mapsYtdlpJsonToAlbumCompatibleAndMixedMedia() {
        val ytdlpJson = """
            {
              "id": "v1",
              "title": "延时摄影",
              "webpage_url": "https://www.youtube.com/watch?v=v1",
              "extractor_key": "Youtube",
              "duration": 90,
              "thumbnail": "https://i.ytimg.com/vi/v1/hq.jpg",
              "formats": [
                {"format_id": "137", "height": 1080, "vcodec": "avc1.640028", "acodec": "none", "filesize": 20000000},
                {"format_id": "313", "height": 2160, "vcodec": "vp9", "acodec": "none", "filesize": 90000000},
                {"format_id": "140", "vcodec": "none", "acodec": "mp4a.40.2", "filesize": 2000000}
              ]
            }
        """.trimIndent()
        val media = UrlAndSocialParser.mapYtdlpJsonToMedia("https://www.youtube.com/watch?v=v1", ytdlpJson)
        assertEquals("video", media.primary_kind)
        assertTrue(media.capabilities.can_mp4)
        assertTrue(media.capabilities.can_mp3)
        val q1080 = media.qualities.first { it.height == 1080 }
        val q2160 = media.qualities.first { it.height == 2160 }
        assertTrue(q1080.album_compatible)
        assertTrue(q1080.recommended)
        assertFalse(q2160.album_compatible)
    }

    @Test
    fun sandboxCookieStoreIsolatesTrustedDomainsAndGeneratesNetscapeFile() {
        val tmpDir = kotlin.io.path.createTempDirectory("omni_cookies_test").toFile()
        try {
            val store = SandboxCookieStore(tmpDir)
            store.setCookie("bilibili", "SESSDATA=bili_tok_123")
            store.setCookie("global", "cf=global_tok")

            assertEquals("SESSDATA=bili_tok_123", store.getHeaderForUrl("https://www.bilibili.com/video/BV1"))
            assertEquals("cf=global_tok", store.getHeaderForUrl("https://www.youtube.com/watch?v=1"))
            // Untrusted domain must never receive cookies
            assertEquals(null, store.getHeaderForUrl("https://attacker.example.com/1.jpg"))
            assertEquals(null, store.getHeaderForUrl("https://bilibili.com.attacker.example/v"))

            val netscapeFile = store.getNetscapeFileForUrl("https://www.bilibili.com/video/BV1")
            assertNotNull(netscapeFile)
            assertTrue(netscapeFile!!.readText().contains("# Netscape HTTP Cookie File"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun cookiePlatformRegistryResolvesPresetsSanitizesUaAndBlocksUnsafeUrlsOrSchemes() {
        val tiktok = CookiePlatformRegistry.resolveSpec("tiktok")
        assertEquals("tiktok", tiktok.scope)
        assertEquals("TikTok", tiktok.label)
        assertFalse(tiktok.isCustom)
        assertTrue(tiktok.loginUrl.startsWith("https://"))

        val custom = CookiePlatformRegistry.resolveSpec("www.nicovideo.jp/watch/sm9")
        assertEquals("site:nicovideo.jp", custom.scope)
        assertEquals("nicovideo.jp", custom.label)
        assertTrue(custom.isCustom)
        assertEquals("https://www.nicovideo.jp/watch/sm9", custom.loginUrl)

        val coJp = CookiePlatformRegistry.resolveSpec("https://sub.portal.co.jp/member")
        assertEquals("site:portal.co.jp", coJp.scope)

        for (bad in listOf(
            "file:///etc/passwd",
            "javascript:alert(1)",
            "http://localhost:8080/login",
            "http://127.0.0.1/admin",
            "http://192.168.1.10/router",
            "https://appassets.androidplatform.net/assets/www/index.html"
        )) {
            val failed = runCatching { CookiePlatformRegistry.resolveSpec(bad) }.isFailure
            assertTrue("Expected unsafe target to be rejected: $bad", failed)
        }

        val wvUa =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UQ1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        val cleanUa = CookiePlatformRegistry.sanitizeWebViewUserAgent(wvUa)
        assertFalse(cleanUa.contains("; wv"))
        assertFalse(cleanUa.contains("Version/4.0"))
        assertTrue(cleanUa.contains("Chrome/131.0.0.0"))

        assertTrue(CookiePlatformRegistry.shouldAllowInLoginWebView("https://accounts.google.com/ServiceLogin"))
        assertFalse(CookiePlatformRegistry.shouldAllowInLoginWebView("snssdk1128://aweme/detail/1"))
        assertFalse(CookiePlatformRegistry.shouldAllowInLoginWebView("bilibili://video/1"))
        assertFalse(CookiePlatformRegistry.shouldAllowInLoginWebView("xhsdiscover://item/1"))
        assertFalse(CookiePlatformRegistry.shouldAllowInLoginWebView("intent://open#Intent;end"))
    }

    @Test
    fun sandboxCookieStoreRejectsGuestOnlyCookiesUnlessForcedAndAcceptsAuthenticatedSession() {
        val tmpDir = kotlin.io.path.createTempDirectory("omni_cookies_auth_test").toFile()
        try {
            val store = SandboxCookieStore(tmpDir)

            // 1. Visitor-only cookies on Douyin (no sessionid / uid_tt / sid_guard)
            val guestRes = store.saveCapturedCookies(
                targetScopeOrUrl = "douyin",
                urlCookieMap = mapOf("https://www.douyin.com" to "ttwid=guest_only_1; msToken=abc"),
                forceSaveGuest = false
            )
            assertFalse(guestRes.saved)
            assertTrue(guestRes.needsForceConfirm)
            assertEquals(null, store.getHeaderForUrl("https://www.douyin.com/video/1"))

            // 2. Real logged-in session cookies on Douyin
            val authRes = store.saveCapturedCookies(
                targetScopeOrUrl = "douyin",
                urlCookieMap = mapOf(
                    "https://www.douyin.com" to "ttwid=guest_only_1; sessionid=real_dy_sess_99; uid_tt=u88"
                ),
                forceSaveGuest = false
            )
            assertTrue(authRes.saved)
            assertFalse(authRes.needsForceConfirm)
            val dyHdr = store.getHeaderForUrl("https://www.iesdouyin.com/share/video/1")
            assertNotNull(dyHdr)
            assertTrue(dyHdr!!.contains("sessionid=real_dy_sess_99"))

            // 3. Explicit forceSaveGuest=true allows saving non-standard auth cookies
            val forcedBili = store.saveCapturedCookies(
                targetScopeOrUrl = "bilibili",
                urlCookieMap = mapOf("https://www.bilibili.com" to "buvid3=custom_token_only"),
                forceSaveGuest = true
            )
            assertTrue(forcedBili.saved)
            assertEquals("buvid3=custom_token_only", store.getHeaderForUrl("https://www.bilibili.com/video/BV1"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun sandboxCookieStorePreservesPerDomainOAuthRowsAndIsolatesCustomSiteDomains() {
        val tmpDir = kotlin.io.path.createTempDirectory("omni_cookies_multi_test").toFile()
        try {
            val store = SandboxCookieStore(tmpDir)

            // Multi-domain YouTube + Google OAuth cookies
            val ytRes = store.saveCapturedCookies(
                targetScopeOrUrl = "youtube",
                urlCookieMap = mapOf(
                    "https://www.youtube.com" to "VISITOR_INFO1_LIVE=v1; __Secure-1PSID=yt_psid_1; SID=yt_sid",
                    "https://accounts.google.com" to "LSID=google_lsid_9; SID=google_sid"
                ),
                forceSaveGuest = false
            )
            assertTrue(ytRes.saved)
            val ytNetscape = store.getNetscapeFileForUrl("https://www.youtube.com/watch?v=abc")!!.readText()
            assertTrue(ytNetscape.contains(".youtube.com\tTRUE\t/\tTRUE\t"))
            assertTrue(ytNetscape.contains("__Secure-1PSID\tyt_psid_1"))
            assertTrue(ytNetscape.contains(".google.com\tTRUE\t/\t"))
            assertTrue(ytNetscape.contains("LSID\tgoogle_lsid_9"))

            // Custom site capture & strict domain boundary isolation
            val customRes = store.saveCapturedCookies(
                targetScopeOrUrl = "https://www.nicovideo.jp/watch/sm9",
                urlCookieMap = mapOf("https://www.nicovideo.jp/watch/sm9" to "user_session=nico_vip_777"),
                forceSaveGuest = false
            )
            assertTrue(customRes.saved)
            assertEquals("site:nicovideo.jp", customRes.scope)

            val items = store.listStatus()
            val tiktokItem = items.firstOrNull { it.scope == "tiktok" }
            assertNotNull(tiktokItem)
            assertEquals(true, tiktokItem!!.can_web_login)

            val nicoItem = items.firstOrNull { it.scope == "site:nicovideo.jp" }
            assertNotNull(nicoItem)
            assertTrue(nicoItem!!.configured)
            assertEquals(true, nicoItem.is_custom)

            assertEquals("user_session=nico_vip_777", store.getHeaderForUrl("https://www.nicovideo.jp/watch/sm9"))
            assertEquals("user_session=nico_vip_777", store.getHeaderForUrl("https://embed.nicovideo.jp/play/sm9"))
            assertNotNull(store.getNetscapeFileForUrl("https://www.nicovideo.jp/watch/sm9"))

            // Must NEVER leak to lookalike domains
            assertEquals(null, store.getHeaderForUrl("https://evil-nicovideo.jp/watch/sm9"))
            assertEquals(null, store.getHeaderForUrl("https://nicovideo.jp.attacker.example/sm9"))

            // Deleting custom site removes it completely
            store.deleteCookie("site:nicovideo.jp")
            assertEquals(null, store.getHeaderForUrl("https://www.nicovideo.jp/watch/sm9"))
            assertFalse(store.listStatus().any { it.scope == "site:nicovideo.jp" })
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun cookiePlatformRegistryBuildsTargetedPerDomainCookieClearCommands() {
        val spec = CookiePlatformRegistry.resolveSpec("bilibili")
        val cmds = CookiePlatformRegistry.buildClearSetCookieCommands(
            spec = spec,
            urlCookieSnapshot = mapOf(
                "https://www.bilibili.com" to "SESSDATA=sec_1; bili_jct=csrf_2",
                "https://passport.bilibili.com" to "DedeUserID=10086"
            )
        )
        assertTrue(cmds.any { it.first == "https://www.bilibili.com" && it.second.startsWith("SESSDATA=; Max-Age=0;") })
        assertTrue(cmds.any { it.second.contains("Domain=.bilibili.com") && it.second.startsWith("SESSDATA=; Max-Age=0;") })
        assertTrue(cmds.any { it.first == "https://passport.bilibili.com" && it.second.startsWith("DedeUserID=; Max-Age=0;") })
        // Must never generate clear commands for unrelated platforms
        assertFalse(cmds.any { it.first.contains("youtube") || it.second.contains("youtube") })
    }

    @Test
    fun blocksCrossSiteCookieTheftIsolatesMultiTenantPslAndNormalizesNetscapeAndCdnDomains() {
        val tmpDir = kotlin.io.path.createTempDirectory("omni_sec_audit_test").toFile()
        try {
            val store = SandboxCookieStore(tmpDir)

            // 1. [Critical 1] Cross-site HttpOnly theft attempt: attacker.example redirects to bilibili/google
            val theftAttempt = store.saveCapturedCookies(
                targetScopeOrUrl = "https://attacker.example/v",
                urlCookieMap = mapOf(
                    "https://www.bilibili.com" to "SESSDATA=victim_bili_secret",
                    "https://accounts.google.com" to "LSID=victim_google_root"
                ),
                forceSaveGuest = true
            )
            assertFalse("Must reject out-of-scope domain cookies", theftAttempt.saved)
            assertEquals(null, store.getHeaderForUrl("https://attacker.example/v"))

            // 2. [Critical 1 & Important 5] YouTube OAuth: LSID & __Host-1PLSID must NOT leak into flat youtube.header.txt,
            // and __Host- cookies must be host-only (no leading dot, FALSE in col 2) without copying to companion domains
            val ytSave = store.saveCapturedCookies(
                targetScopeOrUrl = "youtube",
                urlCookieMap = mapOf(
                    "https://www.youtube.com" to "SID=yt_sid_1; __Secure-1PSID=yt_sec\twith_tab",
                    "https://accounts.google.com" to "LSID=google_only_lsid; __Host-1PLSID=google_host_only"
                ),
                forceSaveGuest = false
            )
            assertTrue(ytSave.saved)
            val ytFlatHeader = store.getHeaderForUrl("https://www.youtube.com/watch?v=1")!!
            assertTrue(ytFlatHeader.contains("SID=yt_sid_1"))
            assertFalse("Cross-domain Google LSID must not enter flat YouTube header", ytFlatHeader.contains("LSID="))
            assertFalse("__Host- cookie must not enter flat multi-host header", ytFlatHeader.contains("__Host-1PLSID"))

            val ytTxt = store.getNetscapeFileForUrl("https://www.youtube.com/watch?v=1")!!.readText()
            for (line in ytTxt.lines()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val cols = line.split('\t')
                assertEquals("Every Netscape row must have exact 7 tab-separated columns: $line", 7, cols.size)
                assertEquals("MozillaCookieJar initial_dot invariant failed: $line", cols[0].startsWith("."), cols[1] == "TRUE")
            }
            assertTrue(ytTxt.contains("accounts.google.com\tFALSE\t/\tTRUE\t"))
            assertFalse(ytTxt.contains(".youtube.com\tTRUE\t/\tTRUE\t") && ytTxt.lines().any { it.startsWith(".youtube.com") && it.contains("__Host-1PLSID") })

            // 3. [Critical 2] Mozilla Public Suffix List isolation (multi-tenant github.io & co.za)
            val ghPages = CookiePlatformRegistry.resolveSpec("https://alice.github.io/secret-course")
            assertEquals("site:alice.github.io", ghPages.scope)
            store.saveCapturedCookies(
                targetScopeOrUrl = "https://alice.github.io/secret-course",
                urlCookieMap = mapOf("https://alice.github.io/secret-course" to "gh_sess=alice_only"),
                forceSaveGuest = false
            )
            assertEquals("gh_sess=alice_only", store.getHeaderForUrl("https://alice.github.io/video.mp4"))
            assertEquals(null, store.getHeaderForUrl("https://bob.github.io/video.mp4"))

            val coZa = CookiePlatformRegistry.resolveSpec("https://vip.media.co.za/login")
            assertEquals("site:media.co.za", coZa.scope)
            assertTrue(runCatching { CookiePlatformRegistry.resolveSpec("https://github.io") }.isFailure)
            assertTrue(runCatching { CookiePlatformRegistry.resolveSpec("site:com.cn") }.isFailure)

            // 4. [Important 3] Mid-flow redirect SSRF blocking & unencoded OAuth query tolerance
            assertFalse(CookiePlatformRegistry.shouldAllowInLoginWebView("http://127.0.0.1:8080/steal"))
            assertFalse(CookiePlatformRegistry.shouldAllowInLoginWebView("http://localhost/admin"))
            assertFalse(CookiePlatformRegistry.shouldAllowInLoginWebView("http://192.168.1.1/login"))
            assertTrue(
                CookiePlatformRegistry.shouldAllowInLoginWebView(
                    "https://accounts.google.com/o/oauth2/v2/auth?state=tok|123{abc}&redirect_uri=https://m.youtube.com"
                )
            )

            // 5. [Important 4 & 5] TikTok US CDN coverage & manual Netscape column normalization
            store.saveCapturedCookies(
                targetScopeOrUrl = "tiktok",
                urlCookieMap = mapOf("https://www.tiktok.com" to "sessionid=tt_sess_1; tt_chain_token=chain_2"),
                forceSaveGuest = false
            )
            assertNotNull(store.getHeaderForUrl("https://v16-webapp-prime.tiktok.com/video/1"))
            assertNotNull(store.getHeaderForUrl("https://v19.tiktokcdn-us.com/video/1"))
            assertNotNull(store.getHeaderForUrl("https://api16-normal-c-useast1a.tiktokv.com/aweme/v1/feed/"))

            // Manual Netscape with mismatched initial_dot vs col[1] and 8th extra column
            store.setCookie(
                "bilibili",
                "# Netscape HTTP Cookie File\nbilibili.com\tTRUE\t/\tFALSE\t1999999999\tSESSDATA\tbili_manual_ok\textra_junk"
            )
            val manualBiliTxt = store.getNetscapeFileForUrl("https://upos-sz-mirrorcos.bilivideo.cn/upgcxcode/1.m4s")!!.readText()
            for (line in manualBiliTxt.lines()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val cols = line.split('\t')
                assertEquals(7, cols.size)
                assertEquals(cols[0].startsWith("."), cols[1] == "TRUE")
            }

            // 6. [Round 3 Regression Guard] Inline data:image/* QR codes & captchas allowed as subresources,
            // while data:text/html and main-frame data: URIs and 127.0.0.1 subresources remain strictly blocked
            assertTrue(
                CookiePlatformRegistry.shouldAllowSubresourceInLoginWebView(
                    "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAUA",
                    isForMainFrame = false
                )
            )
            assertTrue(
                CookiePlatformRegistry.shouldAllowSubresourceInLoginWebView(
                    "data:font/woff2;base64,d09GMgABAAAAAA==",
                    isForMainFrame = false
                )
            )
            assertFalse(
                CookiePlatformRegistry.shouldAllowSubresourceInLoginWebView(
                    "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAUA",
                    isForMainFrame = true
                )
            )
            assertFalse(
                CookiePlatformRegistry.shouldAllowSubresourceInLoginWebView(
                    "data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg==",
                    isForMainFrame = false
                )
            )
            assertFalse(
                CookiePlatformRegistry.shouldAllowSubresourceInLoginWebView(
                    "http://127.0.0.1:9222/json",
                    isForMainFrame = false
                )
            )

            // 7. [Round 3 Hardening] When only accounts.google.com cookies exist (before redirect to youtube.com),
            // flat youtube.header.txt must NEVER fall back to leaking Google's LSID
            val tmpDir2 = kotlin.io.path.createTempDirectory("omni_idp_only_test").toFile()
            try {
                val store2 = SandboxCookieStore(tmpDir2)
                val idpOnly = store2.saveCapturedCookies(
                    targetScopeOrUrl = "youtube",
                    urlCookieMap = mapOf("https://accounts.google.com" to "SID=g_sid; LSID=g_root_lsid"),
                    forceSaveGuest = true
                )
                assertTrue(idpOnly.saved)
                val hdr = store2.getHeaderForUrl("https://www.youtube.com/watch?v=1")
                assertEquals(null, hdr)
                assertTrue(store2.listStatus().first { it.scope == "youtube" }.configured)
            } finally {
                tmpDir2.deleteRecursively()
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
