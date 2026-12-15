package com.omnidown.app.core

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.omnidown.app.OmniApplication
import com.omnidown.app.model.QualityOption
import com.omnidown.app.model.ResolvedMedia
import com.omnidown.app.model.TaskCreatePayload
import com.omnidown.app.model.TaskStatusResponse
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NativeDownloadEngine(
    private val app: OmniApplication,
    private val router: NativeMediaRouter,
    private val cookieStore: SandboxCookieStore,
    private val onTaskProgressPush: (TaskStatusResponse) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(3)
    private val tasks = ConcurrentHashMap<String, TaskStatusResponse>()
    private val taskUris = ConcurrentHashMap<String, Uri>()
    private val taskJobs = ConcurrentHashMap<String, Job>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

    fun listTasks(): List<TaskStatusResponse> {
        return tasks.values.sortedByDescending { it.created_at }
    }

    fun deleteTask(taskId: String) {
        cancelledIds.add(taskId)
        tasks.remove(taskId)
        taskUris.remove(taskId)
        YoutubeDL.getInstance().destroyProcessById(taskId)
        taskJobs.remove(taskId)?.cancel()
    }

    fun openTaskFile(taskId: String) {
        val uri = taskUris[taskId] ?: return
        val mime = tasks[taskId]?.mime_type ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }
    }

    fun shareTaskFile(taskId: String) {
        val uri = taskUris[taskId] ?: return
        val rec = tasks[taskId] ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = rec.mime_type ?: "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, rec.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, rec.title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(chooser) }
    }

    suspend fun submitTask(payload: TaskCreatePayload): TaskStatusResponse {
        val resolved = payload.resolved ?: router.resolve(payload.url)
        val qOpt = pickQuality(resolved, payload.quality)
        val taskId = "n_" + UUID.randomUUID().toString().replace("-", "").take(10)

        val record = TaskStatusResponse(
            task_id = taskId,
            source_url = resolved.source_url,
            title = resolved.title,
            platform = resolved.platform,
            target_format = payload.target_format,
            quality_label = if (payload.target_format == "mp4") qOpt?.label else null,
            status = "queued",
            progress = 2f,
            stage_text = "已加入队列...",
            created_at = System.currentTimeMillis() / 1000.0
        )
        tasks[taskId] = record
        push(record, allowInitial = true)

        val job = scope.launch {
            semaphore.withPermit {
                if (taskId !in cancelledIds && tasks.containsKey(taskId)) {
                    executeWorker(record, resolved, payload, qOpt)
                }
            }
        }
        taskJobs[taskId] = job
        return record
    }

    private fun push(record: TaskStatusResponse, allowInitial: Boolean = false) {
        if (!allowInitial && (record.task_id in cancelledIds || !tasks.containsKey(record.task_id))) {
            return
        }
        onTaskProgressPush(record.copy())
    }

    private fun pickQuality(resolved: ResolvedMedia, requestedId: String?): QualityOption? {
        if (resolved.qualities.isEmpty()) return null
        if (!requestedId.isNullOrBlank()) {
            resolved.qualities.firstOrNull { it.id == requestedId }?.let { return it }
        }
        return resolved.qualities.firstOrNull { it.recommended } ?: resolved.qualities.first()
    }

    private fun fetchBytesWithSafeRedirects(targetUrl: String, referer: String?): ByteArray {
        var current = targetUrl
        for (hop in 0..6) {
            val b = Request.Builder()
                .url(current)
                .header("User-Agent", NativeMediaRouter.DESKTOP_UA)
            if (!referer.isNullOrBlank()) b.header("Referer", referer)
            cookieStore.getHeaderForUrl(current)?.let { b.header("Cookie", it) }

            val nextLoc: String? = router.httpClient.newCall(b.build()).execute().use { resp ->
                if (resp.code in listOf(301, 302, 303, 307, 308)) {
                    resp.header("Location") ?: throw IllegalStateException("重定向缺少目标地址")
                } else {
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("请求媒体失败 (HTTP ${resp.code})")
                    }
                    return resp.body?.bytes() ?: throw IllegalStateException("媒体响应为空")
                }
            }
            if (nextLoc != null) {
                current = URI(current).resolve(nextLoc.trim()).toString()
            }
        }
        throw IllegalStateException("重定向次数过多")
    }

    private fun streamToFileWithProgress(
        targetUrl: String,
        referer: String?,
        dest: File,
        onProgress: (Float, String) -> Unit
    ) {
        var current = targetUrl
        for (hop in 0..6) {
            val b = Request.Builder()
                .url(current)
                .header("User-Agent", NativeMediaRouter.DESKTOP_UA)
            if (!referer.isNullOrBlank()) b.header("Referer", referer)
            cookieStore.getHeaderForUrl(current)?.let { b.header("Cookie", it) }

            val nextLoc: String? = router.httpClient.newCall(b.build()).execute().use { resp ->
                if (resp.code in listOf(301, 302, 303, 307, 308)) {
                    resp.header("Location") ?: throw IllegalStateException("重定向缺少目标地址")
                } else {
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("下载失败 (HTTP ${resp.code})")
                    }
                    val body = resp.body ?: throw IllegalStateException("响应内容为空")
                    val total = body.contentLength()
                    var loaded = 0L
                    val buf = ByteArray(65536)
                    body.byteStream().use { input ->
                        FileOutputStream(dest).use { out ->
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                loaded += read
                                if (total > 0) {
                                    val pct = (loaded * 92f / total).coerceAtMost(94f)
                                    onProgress(pct, "正在下载 ${(loaded * 100 / total)}%")
                                } else {
                                    onProgress(50f, "正在下载 (${String.format("%.1f", loaded / 1048576f)} MB)")
                                }
                            }
                        }
                    }
                    return
                }
            }
            if (nextLoc != null) {
                current = URI(current).resolve(nextLoc.trim()).toString()
            }
        }
        throw IllegalStateException("重定向次数过多")
    }

    private fun convertRawImageBytesToLosslessPng(rawBytes: ByteArray): ByteArray {
        val exif = ExifInterface(ByteArrayInputStream(rawBytes))
        val orientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: throw IllegalStateException("无法解码该图片格式")

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
        }

        val oriented = if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated !== decoded) decoded.recycle()
            rotated
        } else {
            decoded
        }

        val out = ByteArrayOutputStream()
        oriented.compress(Bitmap.CompressFormat.PNG, 100, out)
        oriented.recycle()
        return out.toByteArray()
    }

    private fun exportFileToMediaStore(
        sourceFile: File,
        displayName: String,
        mimeType: String,
        category: String
    ): Pair<Uri, String> {
        val subFolder = when (category) {
            "image" -> Environment.DIRECTORY_PICTURES + "/OmniDown"
            "video" -> Environment.DIRECTORY_MOVIES + "/OmniDown"
            "audio" -> Environment.DIRECTORY_MUSIC + "/OmniDown"
            else -> Environment.DIRECTORY_DOWNLOADS + "/OmniDown"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = when (category) {
                "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, subFolder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = app.contentResolver
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("无法写入系统媒体库")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("无法打开系统输出流")

                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                return uri to subFolder
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val baseDir = when (category) {
                "image" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                "video" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
                "audio" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                else -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            }
            val targetDir = File(baseDir, "OmniDown").apply { mkdirs() }
            val dest = File(targetDir, displayName)
            sourceFile.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(app, arrayOf(dest.absolutePath), arrayOf(mimeType), null)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", dest)
            return uri to subFolder
        }
    }

    private suspend fun executeWorker(
        rec: TaskStatusResponse,
        resolved: ResolvedMedia,
        payload: TaskCreatePayload,
        qOpt: QualityOption?
    ) {
        val workDir = File(app.cacheDir, "tasks/${rec.task_id}").apply { mkdirs() }
        try {
            when (payload.target_format) {
                "cover_png" -> {
                    val coverUrl = resolved.thumbnail ?: resolved.images.firstOrNull()?.url
                        ?: throw IllegalArgumentException("该内容没有可用的封面图片")
                    rec.status = "downloading"
                    rec.progress = 25f
                    rec.stage_text = "正在获取高清封面..."
                    push(rec)

                    val raw = fetchBytesWithSafeRedirects(coverUrl, resolved.referer)
                    rec.status = "converting"
                    rec.progress = 75f
                    rec.stage_text = "正在无损转换为 PNG..."
                    push(rec)

                    val pngBytes = convertRawImageBytesToLosslessPng(raw)
                    val outName = UrlAndSocialParser.sanitizeFilename("${resolved.title}_封面", "png")
                    val tmp = File(workDir, outName).apply { writeBytes(pngBytes) }
                    val (uri, savedIn) = exportFileToMediaStore(tmp, outName, "image/png", "image")
                    completeRecord(rec, uri, outName, tmp.length(), "image/png", savedIn)
                }

                "png" -> {
                    val pool = resolved.images
                    if (pool.isEmpty()) throw IllegalArgumentException("未找到可转换的图片")
                    val selected = if (!payload.image_indices.isNullOrEmpty()) {
                        val set = payload.image_indices.toSet()
                        pool.filter { it.index in set }.ifEmpty { listOf(pool.first()) }
                    } else {
                        pool
                    }

                    // Export every selected image directly to system Photos gallery (`Pictures/OmniDown`) as lossless PNG
                    var lastUri: Uri? = null
                    var lastFilename = ""
                    var totalBytes = 0L
                    var savedInFolder = "Pictures/OmniDown"

                    selected.forEachIndexed { idx, item ->
                        rec.status = "converting"
                        rec.progress = ((idx.toFloat() / selected.size) * 90f).coerceAtLeast(10f)
                        rec.stage_text = if (selected.size == 1) {
                            "正在校正旋转方向并无损转 PNG..."
                        } else {
                            "正在转码并存入相册 (${idx + 1}/${selected.size})..."
                        }
                        push(rec)

                        val raw = fetchBytesWithSafeRedirects(item.url, item.referer ?: resolved.referer)
                        val pngBytes = convertRawImageBytesToLosslessPng(raw)
                        val nameStem = if (selected.size == 1) {
                            resolved.title
                        } else {
                            "${resolved.title}_${item.index + 1}"
                        }
                        val outName = UrlAndSocialParser.sanitizeFilename(nameStem, "png")
                        val tmp = File(workDir, outName).apply { writeBytes(pngBytes) }
                        val (uri, savedIn) = exportFileToMediaStore(tmp, outName, "image/png", "image")
                        lastUri = uri
                        lastFilename = outName
                        totalBytes += tmp.length()
                        savedInFolder = savedIn
                        tmp.delete()
                    }

                    val summaryName = if (selected.size == 1) {
                        lastFilename
                    } else {
                        "${resolved.title} (${selected.size}张 PNG)"
                    }
                    completeRecord(rec, lastUri!!, summaryName, totalBytes, "image/png", savedInFolder)
                }

                "png_zip" -> {
                    val pool = resolved.images
                    if (pool.isEmpty()) throw IllegalArgumentException("未找到可转换的图片")
                    val selected = if (!payload.image_indices.isNullOrEmpty()) {
                        val set = payload.image_indices.toSet()
                        pool.filter { it.index in set }.ifEmpty { listOf(pool.first()) }
                    } else {
                        pool
                    }

                    val zipName = UrlAndSocialParser.sanitizeFilename(
                        "${resolved.title}_PNG图集(${selected.size}张)",
                        "zip"
                    )
                    val zipTmp = File(workDir, zipName)
                    ZipOutputStream(FileOutputStream(zipTmp)).use { zos ->
                        selected.forEachIndexed { idx, item ->
                            rec.status = "converting"
                            rec.progress = (idx * 88f / selected.size)
                            rec.stage_text = "正在转换无损 PNG (${idx + 1}/${selected.size})..."
                            push(rec)

                            val raw = fetchBytesWithSafeRedirects(item.url, item.referer ?: resolved.referer)
                            val pngBytes = convertRawImageBytesToLosslessPng(raw)
                            val entryName = UrlAndSocialParser.sanitizeFilename(
                                "${resolved.title}_${item.index + 1}",
                                "png"
                            )
                            zos.putNextEntry(ZipEntry(entryName))
                            zos.write(pngBytes)
                            zos.closeEntry()
                        }
                    }
                    val (uri, savedIn) = exportFileToMediaStore(zipTmp, zipName, "application/zip", "file")
                    completeRecord(rec, uri, zipName, zipTmp.length(), "application/zip", savedIn)
                }

                "raw" -> {
                    var targetUrl = resolved.resolved_url
                    var ref = resolved.referer
                    var ext = resolved.file_info?.ext ?: "bin"
                    val mime = resolved.file_info?.mime_type ?: "application/octet-stream"

                    if (resolved.images.isNotEmpty() && resolved.primary_kind in listOf("image", "image_set")) {
                        val idx = payload.image_indices?.firstOrNull() ?: 0
                        val chosenImg = resolved.images.firstOrNull { it.index == idx } ?: resolved.images.first()
                        targetUrl = chosenImg.url
                        ext = chosenImg.ext ?: ext
                        ref = chosenImg.referer ?: ref
                    }

                    val category = when {
                        mime.startsWith("image/") -> "image"
                        mime.startsWith("video/") -> "video"
                        mime.startsWith("audio/") -> "audio"
                        else -> "file"
                    }
                    val outName = UrlAndSocialParser.sanitizeFilename(resolved.title, ext)
                    val tmp = File(workDir, outName)
                    streamToFileWithProgress(targetUrl, ref, tmp) { pct, txt ->
                        rec.status = "downloading"
                        rec.progress = pct
                        rec.stage_text = txt
                        push(rec)
                    }
                    val (uri, savedIn) = exportFileToMediaStore(tmp, outName, mime, category)
                    completeRecord(rec, uri, outName, tmp.length(), mime, savedIn)
                }

                "mp3" -> {
                    app.awaitEngineReady()
                    val targetUrl = resolved.audio_url ?: qOpt?.direct_url ?: resolved.resolved_url
                    val req = YoutubeDLRequest(targetUrl).apply {
                        if (qOpt?.playlist_item != null && targetUrl == resolved.resolved_url) {
                            addOption("--playlist-items", qOpt.playlist_item.toString())
                        } else {
                            addOption("--no-playlist")
                        }
                        addOption("-x")
                        addOption("--audio-format", "mp3")
                        addOption("--audio-quality", "192K")
                        addOption("-o", "${workDir.absolutePath}/out.%(ext)s")
                        resolved.referer?.let { addOption("--add-header", "Referer:$it") }
                        val mp3CookieFile = cookieStore.getNetscapeFileForUrl(targetUrl)
                            ?: cookieStore.getNetscapeFileForUrl(resolved.resolved_url)
                            ?: cookieStore.getNetscapeFileForUrl(resolved.source_url)
                        mp3CookieFile?.let { cf ->
                            addOption("--cookies", cf.absolutePath)
                        }
                    }

                    YoutubeDL.getInstance().execute(req, rec.task_id) { progress, _, _ ->
                        if (progress >= 0f) {
                            rec.status = if (progress >= 99f) "converting" else "downloading"
                            rec.progress = progress.coerceIn(4f, 96f)
                            rec.stage_text = if (progress >= 99f) "正在使用内置 FFmpeg 转码 MP3..." else "正在提取音频 ${progress.toInt()}%"
                            push(rec)
                        }
                    }

                    val produced = workDir.listFiles()?.firstOrNull { it.isFile && it.extension.lowercase() == "mp3" }
                        ?: workDir.listFiles()?.maxByOrNull { it.length() }
                        ?: throw IllegalStateException("未能提取出音频文件")

                    val outName = UrlAndSocialParser.sanitizeFilename(resolved.title, "mp3")
                    val (uri, savedIn) = exportFileToMediaStore(produced, outName, "audio/mpeg", "audio")
                    completeRecord(rec, uri, outName, produced.length(), "audio/mpeg", savedIn)
                }

                "mp4" -> {
                    app.awaitEngineReady()
                    val liveFallback = resolved.images.firstOrNull { !it.live_video_url.isNullOrBlank() }?.live_video_url
                    val isDirectStream = qOpt?.direct_url != null || (qOpt == null && liveFallback != null)
                    val targetUrl = qOpt?.direct_url ?: (if (qOpt == null) liveFallback else null) ?: resolved.resolved_url
                    val h = qOpt?.height
                    val albumOk = qOpt?.album_compatible ?: true

                    val fmtSelector = if (isDirectStream) {
                        "best"
                    } else if (h != null && albumOk) {
                        "bestvideo[height<=?$h][vcodec^=avc1]+bestaudio[acodec^=mp4a]/bestvideo[height<=?$h][vcodec^=avc1]+bestaudio/bestvideo[height<=?$h]+bestaudio/best[height<=?$h]/best"
                    } else if (h != null) {
                        "bestvideo[height<=?$h]+bestaudio/best[height<=?$h]/best"
                    } else {
                        "bestvideo[height<=?1080][vcodec^=avc1]+bestaudio[acodec^=mp4a]/bestvideo+bestaudio/best"
                    }

                    val req = YoutubeDLRequest(targetUrl).apply {
                        if (qOpt?.playlist_item != null && targetUrl == resolved.resolved_url) {
                            addOption("--playlist-items", qOpt.playlist_item.toString())
                        } else {
                            addOption("--no-playlist")
                        }
                        addOption("-f", fmtSelector)
                        addOption("--merge-output-format", "mp4")
                        addOption("--remux-video", "mp4")
                        addOption("-o", "${workDir.absolutePath}/out.%(ext)s")
                        resolved.referer?.let { addOption("--add-header", "Referer:$it") }
                        val mp3CookieFile = cookieStore.getNetscapeFileForUrl(targetUrl)
                            ?: cookieStore.getNetscapeFileForUrl(resolved.resolved_url)
                            ?: cookieStore.getNetscapeFileForUrl(resolved.source_url)
                        mp3CookieFile?.let { cf ->
                            addOption("--cookies", cf.absolutePath)
                        }
                    }

                    YoutubeDL.getInstance().execute(req, rec.task_id) { progress, _, _ ->
                        if (progress >= 0f) {
                            rec.status = if (progress >= 99f) "converting" else "downloading"
                            rec.progress = progress.coerceIn(4f, 96f)
                            rec.stage_text = if (progress >= 99f) "正在使用内置 FFmpeg 合并相册兼容 MP4..." else "正在下载视频 ${progress.toInt()}%"
                            push(rec)
                        }
                    }

                    val produced = workDir.listFiles()?.firstOrNull { it.isFile && !it.name.endsWith(".part") }
                        ?: throw IllegalStateException("未能下载到视频文件")

                    val outName = UrlAndSocialParser.sanitizeFilename(resolved.title, "mp4")
                    val (uri, savedIn) = exportFileToMediaStore(produced, outName, "video/mp4", "video")
                    completeRecord(rec, uri, outName, produced.length(), "video/mp4", savedIn)
                }

                else -> throw IllegalArgumentException("不支持的目标格式: ${payload.target_format}")
            }
        } catch (e: Exception) {
            if (e is CancellationException || rec.task_id in cancelledIds || !tasks.containsKey(rec.task_id)) {
                return
            }
            rec.status = "failed"
            rec.stage_text = "处理失败"
            rec.error = e.message ?: "下载或转码出错"
            push(rec)
        } finally {
            taskJobs.remove(rec.task_id)
            cancelledIds.remove(rec.task_id)
            workDir.deleteRecursively()
        }
    }

    private fun completeRecord(
        rec: TaskStatusResponse,
        uri: Uri,
        filename: String,
        size: Long,
        mime: String,
        savedIn: String
    ) {
        if (rec.task_id in cancelledIds || !tasks.containsKey(rec.task_id)) return
        taskUris[rec.task_id] = uri
        rec.filename = filename
        rec.file_size = size
        rec.mime_type = mime
        rec.saved_path = savedIn
        rec.progress = 100f
        rec.status = "completed"
        rec.stage_text = "已存入手机 ($savedIn)"
        push(rec)
    }
}
