export type PlatformId =
  | "youtube"
  | "bilibili"
  | "douyin"
  | "xiaohongshu"
  | "tiktok"
  | "twitter"
  | "instagram"
  | "reddit"
  | "direct"
  | "web";

export type PrimaryKind = "video" | "audio" | "image" | "image_set" | "mixed" | "file";

export type TargetFormat = "mp4" | "mp3" | "png" | "png_zip" | "cover_png" | "raw";

export type TaskStage =
  | "queued"
  | "downloading"
  | "converting"
  | "packaging"
  | "completed"
  | "failed";

export interface Capabilities {
  can_mp4: boolean;
  can_mp3: boolean;
  can_png: boolean;
  can_cover_png: boolean;
  can_raw_file: boolean;
}

export interface QualityOption {
  id: string;
  label: string;
  height?: number | null;
  ext?: string;
  vcodec?: string | null;
  filesize_approx?: number | null;
  album_compatible: boolean;
  recommended: boolean;
  note?: string | null;
  direct_url?: string | null;
  playlist_item?: number | null;
}

export interface ImageItem {
  index: number;
  url: string;
  referer?: string | null;
  width?: number | null;
  height?: number | null;
  ext?: string | null;
  live_video_url?: string | null;
}

export interface FileInfo {
  filename: string;
  ext: string;
  mime_type: string;
  size_bytes?: number | null;
}

export interface ResolvedMedia {
  source_url: string;
  resolved_url: string;
  platform: PlatformId;
  primary_kind: PrimaryKind;
  title: string;
  author?: string | null;
  thumbnail?: string | null;
  referer?: string | null;
  duration?: number | null;
  capabilities: Capabilities;
  qualities: QualityOption[];
  images: ImageItem[];
  audio_url?: string | null;
  file_info?: FileInfo | null;
}

export interface TaskStatusResponse {
  task_id: string;
  source_url: string;
  title: string;
  platform: PlatformId;
  target_format: TargetFormat;
  quality_label?: string | null;
  status: TaskStage;
  progress: number;
  stage_text: string;
  speed_text?: string | null;
  filename?: string | null;
  file_size?: number | null;
  mime_type?: string | null;
  download_url?: string | null;
  saved_path?: string | null;
  error?: string | null;
  created_at: number;
}

export interface CookieStatusItem {
  scope: string;
  label: string;
  configured: boolean;
  updated_at?: number | null;
  can_web_login?: boolean;
  login_url?: string | null;
  is_custom?: boolean;
}

export interface CookieLoginResult {
  saved: boolean;
  scope: string;
  label: string;
  cookie_count: number;
  cookies: CookieStatusItem[];
  message: string;
}

export interface EngineInfoResponse {
  mode: "android-native" | "serverless-pwa";
  app_url: string;
  apk_download_url: string;
  engine_label: string;
  ytdlp_version?: string;
}
