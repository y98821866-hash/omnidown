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
}
