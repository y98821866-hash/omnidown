package com.omnidown.app.model

data class Capabilities(
    val can_mp4: Boolean = false,
    val can_mp3: Boolean = false,
    val can_png: Boolean = false,
    val can_cover_png: Boolean = false,
    val can_raw_file: Boolean = false
)

data class QualityOption(
    val id: String,
    val label: String,
    val height: Int? = null,
    val ext: String = "mp4",
    val vcodec: String? = null,
    val filesize_approx: Long? = null,
    val album_compatible: Boolean = true,
    val recommended: Boolean = false,
    val note: String? = null,
    val direct_url: String? = null,
    val playlist_item: Int? = null
)

data class ImageItem(
    val index: Int,
    val url: String,
    val referer: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val ext: String? = null,
    val live_video_url: String? = null
)

data class FileInfo(
    val filename: String,
    val ext: String,
    val mime_type: String,
    val size_bytes: Long? = null
)

data class ResolvedMedia(
    val source_url: String,
    val resolved_url: String,
    val platform: String = "web",
    val primary_kind: String,
    val title: String,
    val author: String? = null,
    val thumbnail: String? = null,
    val referer: String? = null,
    val duration: Double? = null,
    val capabilities: Capabilities,
    val qualities: List<QualityOption> = emptyList(),
    val images: List<ImageItem> = emptyList(),
    val audio_url: String? = null,
    val file_info: FileInfo? = null
)

data class TaskCreatePayload(
    val url: String,
    val resolved: ResolvedMedia? = null,
    val target_format: String,
    val quality: String? = null,
    val image_indices: List<Int>? = null
)

data class TaskStatusResponse(
    val task_id: String,
    val source_url: String,
    val title: String,
    val platform: String,
    val target_format: String,
    val quality_label: String? = null,
    var status: String,
    var progress: Float = 0f,
    var stage_text: String = "排队中",
    var speed_text: String? = null,
    var filename: String? = null,
    var file_size: Long? = null,
    var mime_type: String? = null,
    var saved_path: String? = null,
    var error: String? = null,
    val created_at: Double
)

data class CookieStatusItem(
    val scope: String,
    val label: String,
    val configured: Boolean,
    val updated_at: Double? = null,
    val can_web_login: Boolean = true,
    val login_url: String? = null,
    val is_custom: Boolean = false
)

data class CookieLoginResult(
    val saved: Boolean,
    val scope: String,
    val label: String,
    val cookie_count: Int,
    val cookies: List<CookieStatusItem>,
    val message: String
)
