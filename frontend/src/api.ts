import {
  isNativeAndroidApp,
  nativeClearCookie,
  nativeDeleteTask,
  nativeListCookies,
  nativeListTasks,
  nativeLoginCookieWeb,
  nativeResolveMedia,
  nativeSaveCookie,
  nativeStartTask,
  nativeUpdateYtdlp,
} from "./engine/nativeBridge";
import {
  APK_RELEASE_URL,
  buildCorsSafeImageUrl,
  fetchBlobServerless,
  resolveServerlessInBrowser,
} from "./engine/serverlessResolver";
import {
  buildStoreZip,
  convertAudioOrVideoArrayBufferToMp3,
  convertImageBlobToLosslessPng,
} from "./engine/webConverter";
import type {
  CookieLoginResult,
  CookieStatusItem,
  EngineInfoResponse,
  ResolvedMedia,
  TargetFormat,
  TaskStatusResponse,
} from "./types";

// In-memory & localStorage task registry for pure Serverless Web PWA mode
const webTasks = new Map<string, TaskStatusResponse>();
const webTaskBlobs = new Map<string, Blob>();
const webTaskAborts = new Map<string, AbortController>();
const webTaskListeners = new Set<(tasks: TaskStatusResponse[]) => void>();

function sanitizeWebFilename(title: string, ext: string): string {
  const cleanExt = ext.replace(/^\.+/, "").toLowerCase() || "bin";
  let stem = (title || "download")
    .replace(/[<>:"/\\|?*\x00-\x1f]+/g, "_")
    .replace(/\s+/g, " ")
    .trim();
  const dotExt = `.${cleanExt}`;
  if (stem.length > dotExt.length && stem.toLowerCase().endsWith(dotExt)) {
    stem = stem.slice(0, -dotExt.length).trim();
  }
  if (!stem) stem = "download";
  const safeCodePoints = Array.from(stem).slice(0, 72).join("");
  return `${safeCodePoints}.${cleanExt}`;
}

function emitWebTasks(): void {
  const sorted = Array.from(webTasks.values()).sort((a, b) => b.created_at - a.created_at);
  webTaskListeners.forEach((fn) => fn(sorted));
}

export function subscribeWebTaskUpdates(listener: (tasks: TaskStatusResponse[]) => void): () => void {
  webTaskListeners.add(listener);
  return () => {
    webTaskListeners.delete(listener);
  };
}

export function getWebTaskBlob(taskId: string): Blob | undefined {
  return webTaskBlobs.get(taskId);
}

export function buildProxyImageUrl(url?: string | null): string {
  return buildCorsSafeImageUrl(url, isNativeAndroidApp());
}

export async function resolveMediaLink(text: string): Promise<ResolvedMedia> {
  if (isNativeAndroidApp()) {
    return nativeResolveMedia(text);
  }
  return resolveServerlessInBrowser(text);
}

export async function convertSingleImageToPngBlob(params: {
  url: string;
  referer?: string | null;
  filename?: string;
}): Promise<Blob> {
  const rawBlob = await fetchBlobServerless(params.url);
  return convertImageBlobToLosslessPng(rawBlob);
}

async function runServerlessBrowserTask(
  rec: TaskStatusResponse,
  resolved: ResolvedMedia,
  signal: AbortSignal,
  qualityId?: string | null,
  imageIndices?: number[] | null
): Promise<void> {
  const update = (patch: Partial<TaskStatusResponse>) => {
    if (signal.aborted || !webTasks.has(rec.task_id)) {
      if (patch.download_url?.startsWith("blob:")) {
        URL.revokeObjectURL(patch.download_url);
      }
      return;
    }
    Object.assign(rec, patch);
    webTasks.set(rec.task_id, { ...rec });
    emitWebTasks();
  };

  try {
    const fmt = rec.target_format;

    if (fmt === "cover_png") {
      const coverUrl = resolved.thumbnail || resolved.images[0]?.url;
      if (!coverUrl) throw new Error("该链接没有可用的封面图片");
      update({ status: "downloading", progress: 25, stage_text: "正在拉取封面原图..." });
      const raw = await fetchBlobServerless(coverUrl, undefined, signal);
      update({ status: "converting", progress: 75, stage_text: "正在本地无损编码 PNG..." });
      const pngBlob = await convertImageBlobToLosslessPng(raw);
      const fname = sanitizeWebFilename(`${resolved.title}_封面`, "png");
      webTaskBlobs.set(rec.task_id, pngBlob);
      update({
        status: "completed",
        progress: 100,
        stage_text: "转换完成",
        filename: fname,
        file_size: pngBlob.size,
        mime_type: "image/png",
        download_url: URL.createObjectURL(pngBlob),
      });
      return;
    }

    if (fmt === "png" || fmt === "png_zip") {
      const pool = resolved.images;
      if (pool.length === 0) throw new Error("未找到可转换的图片");
      const chosen =
        imageIndices && imageIndices.length > 0
          ? pool.filter((im) => imageIndices.includes(im.index))
          : pool;
      const list = chosen.length > 0 ? chosen : [pool[0]];

      if (list.length === 1 && fmt === "png") {
        update({ status: "downloading", progress: 30, stage_text: "正在获取原图..." });
        const raw = await fetchBlobServerless(list[0].url, undefined, signal);
        update({ status: "converting", progress: 78, stage_text: "正在本地校正方向并转 PNG..." });
        const pngBlob = await convertImageBlobToLosslessPng(raw);
        const fname = sanitizeWebFilename(resolved.title, "png");
        webTaskBlobs.set(rec.task_id, pngBlob);
        update({
          status: "completed",
          progress: 100,
          stage_text: "转换完成",
          filename: fname,
          file_size: pngBlob.size,
          mime_type: "image/png",
          download_url: URL.createObjectURL(pngBlob),
        });
        return;
      }

      const zipEntries: Array<{ name: string; data: Uint8Array }> = [];
      for (let i = 0; i < list.length; i++) {
        update({
          status: "converting",
          progress: Math.round((i / list.length) * 86),
          stage_text: `正在本地转换 PNG (${i + 1}/${list.length})...`,
        });
        const raw = await fetchBlobServerless(list[i].url, undefined, signal);
        const pngBlob = await convertImageBlobToLosslessPng(raw);
        const bytes = new Uint8Array(await pngBlob.arrayBuffer());
        zipEntries.push({
          name: sanitizeWebFilename(`${resolved.title}_${list[i].index + 1}`, "png"),
          data: bytes,
        });
      }
      update({ status: "packaging", progress: 94, stage_text: "正在本地打包 ZIP..." });
      const zipBlob = buildStoreZip(zipEntries);
      const zipName = sanitizeWebFilename(`${resolved.title}_PNG图集(${list.length}张)`, "zip");
      webTaskBlobs.set(rec.task_id, zipBlob);
      update({
        status: "completed",
        progress: 100,
        stage_text: "打包完成",
        filename: zipName,
        file_size: zipBlob.size,
        mime_type: "application/zip",
        download_url: URL.createObjectURL(zipBlob),
      });
      return;
    }

    if (fmt === "mp3") {
      const q =
        resolved.qualities.find((item) => item.id === qualityId) ||
        resolved.qualities.find((item) => item.recommended) ||
        resolved.qualities[0];
      const srcUrl = resolved.audio_url || q?.direct_url || resolved.resolved_url;
      update({ status: "downloading", progress: 20, stage_text: "正在下载音频源流..." });
      const mediaBlob = await fetchBlobServerless(srcUrl, (loaded, total) => {
        if (total > 0) {
          update({
            status: "downloading",
            progress: Math.min(76, Math.round((loaded / total) * 75)),
            stage_text: `正在获取音频源 ${Math.round((loaded / total) * 100)}%`,
          });
        }
      }, signal);

      const fname = sanitizeWebFilename(resolved.title, "mp3");
      let mp3Blob: Blob;
      if (mediaBlob.type === "audio/mpeg" || srcUrl.toLowerCase().includes(".mp3")) {
        mp3Blob = new Blob([mediaBlob], { type: "audio/mpeg" });
      } else {
        update({ status: "converting", progress: 84, stage_text: "正在手机本地编码 192kbps MP3..." });
        const buf = await mediaBlob.arrayBuffer();
        mp3Blob = await convertAudioOrVideoArrayBufferToMp3(buf, 192);
      }

      webTaskBlobs.set(rec.task_id, mp3Blob);
      update({
        status: "completed",
        progress: 100,
        stage_text: "MP3 转换完成",
        filename: fname,
        file_size: mp3Blob.size,
        mime_type: "audio/mpeg",
        download_url: URL.createObjectURL(mp3Blob),
      });
      return;
    }

    if (fmt === "mp4") {
      const q =
        resolved.qualities.find((item) => item.id === qualityId) ||
        resolved.qualities.find((item) => item.recommended) ||
        resolved.qualities[0];
      const liveFallback = resolved.images.find((im) => im.live_video_url)?.live_video_url;
      const srcUrl = q?.direct_url || liveFallback || resolved.resolved_url;
      update({ status: "downloading", progress: 12, stage_text: "正在拉取高清 MP4 视频流..." });
      const rawVideo = await fetchBlobServerless(srcUrl, (loaded, total) => {
        if (total > 0) {
          update({
            status: "downloading",
            progress: Math.min(96, Math.round((loaded / total) * 95)),
            stage_text: `正在下载视频 ${Math.round((loaded / total) * 100)}%`,
          });
        }
      }, signal);
      const mp4Blob = new Blob([rawVideo], { type: "video/mp4" });
      const fname = sanitizeWebFilename(resolved.title, "mp4");
      webTaskBlobs.set(rec.task_id, mp4Blob);
      update({
        status: "completed",
        progress: 100,
        stage_text: "MP4 下载就绪",
        filename: fname,
        file_size: mp4Blob.size,
        mime_type: "video/mp4",
        download_url: URL.createObjectURL(mp4Blob),
      });
      return;
    }

    // Raw file download
    const ext = resolved.file_info?.ext || "bin";
    const targetUrl =
      resolved.images.length > 0 && (resolved.primary_kind === "image" || resolved.primary_kind === "image_set")
        ? resolved.images[imageIndices?.[0] || 0]?.url || resolved.resolved_url
        : resolved.resolved_url;

    update({ status: "downloading", progress: 15, stage_text: "正在拉取原文件..." });
    const rawBlob = await fetchBlobServerless(targetUrl, (loaded, total) => {
      if (total > 0) {
        update({
          status: "downloading",
          progress: Math.min(96, Math.round((loaded / total) * 95)),
          stage_text: `正在下载文件 ${Math.round((loaded / total) * 100)}%`,
        });
      }
    }, signal);
    const fname = sanitizeWebFilename(resolved.title, ext);
    webTaskBlobs.set(rec.task_id, rawBlob);
    update({
      status: "completed",
      progress: 100,
      stage_text: "文件已就绪",
      filename: fname,
      file_size: rawBlob.size,
      mime_type: resolved.file_info?.mime_type || rawBlob.type || "application/octet-stream",
      download_url: URL.createObjectURL(rawBlob),
    });
  } catch (err) {
    if (signal.aborted || (err instanceof DOMException && err.name === "AbortError")) {
      return;
    }
    update({
      status: "failed",
      stage_text: "处理失败",
      error: err instanceof Error ? err.message : "下载或本地转码失败",
    });
  } finally {
    webTaskAborts.delete(rec.task_id);
  }
}

export async function createDownloadTask(params: {
  url: string;
  resolved: ResolvedMedia;
  target_format: TargetFormat;
  quality?: string | null;
  image_indices?: number[] | null;
}): Promise<TaskStatusResponse> {
  if (isNativeAndroidApp()) {
    return nativeStartTask(params);
  }

  const qObj =
    params.resolved.qualities.find((q) => q.id === params.quality) ||
    params.resolved.qualities.find((q) => q.recommended) ||
    params.resolved.qualities[0];

  const taskId = `w_${Date.now()}_${Math.random().toString(36).slice(2, 7)}`;
  const initial: TaskStatusResponse = {
    task_id: taskId,
    source_url: params.resolved.source_url,
    title: params.resolved.title,
    platform: params.resolved.platform,
    target_format: params.target_format,
    quality_label: params.target_format === "mp4" ? qObj?.label || null : null,
    status: "queued",
    progress: 4,
    stage_text: "准备在本地处理...",
    created_at: Date.now() / 1000,
  };
  const abortCtrl = new AbortController();
  webTaskAborts.set(taskId, abortCtrl);
  webTasks.set(taskId, initial);
  emitWebTasks();
  void runServerlessBrowserTask(
    { ...initial },
    params.resolved,
    abortCtrl.signal,
    params.quality,
    params.image_indices
  );
  return initial;
}

export async function listDownloadTasks(): Promise<TaskStatusResponse[]> {
  if (isNativeAndroidApp()) {
    return nativeListTasks();
  }
  return Array.from(webTasks.values()).sort((a, b) => b.created_at - a.created_at);
}

export async function deleteDownloadTask(taskId: string): Promise<void> {
  if (isNativeAndroidApp()) {
    nativeDeleteTask(taskId);
    return;
  }
  webTaskAborts.get(taskId)?.abort();
  webTaskAborts.delete(taskId);
  const existing = webTasks.get(taskId);
  if (existing?.download_url?.startsWith("blob:")) {
    URL.revokeObjectURL(existing.download_url);
  }
  webTasks.delete(taskId);
  webTaskBlobs.delete(taskId);
  emitWebTasks();
}

export async function listCookies(): Promise<CookieStatusItem[]> {
  if (isNativeAndroidApp()) {
    return nativeListCookies();
  }
  return [];
}

export async function saveCookieScope(scope: string, cookieText: string): Promise<CookieStatusItem[]> {
  if (isNativeAndroidApp()) {
    return nativeSaveCookie(scope, cookieText);
  }
  return [];
}

export async function clearCookieScope(scope: string): Promise<CookieStatusItem[]> {
  if (isNativeAndroidApp()) {
    return nativeClearCookie(scope);
  }
  return [];
}

export async function loginCookieWeb(targetScopeOrUrl: string): Promise<CookieLoginResult> {
  if (!isNativeAndroidApp()) {
    throw new Error("内置网页登录提取仅支持 Android 独立版软件");
  }
  return nativeLoginCookieWeb(targetScopeOrUrl);
}

export async function getEngineInfo(): Promise<EngineInfoResponse> {
  if (isNativeAndroidApp() && window.OmniNative) {
    try {
      const info = JSON.parse(window.OmniNative.getEngineInfoJson()) as {
        ytdlp_version?: string;
      };
      return {
        mode: "android-native",
        app_url: "https://y98821866-hash.github.io/omnidown/",
        apk_download_url: APK_RELEASE_URL,
        engine_label: "Android 原生离线引擎 (内置 yt-dlp + FFmpeg)",
        ytdlp_version: info.ytdlp_version || "内置稳定版",
      };
    } catch {
      // ignore
    }
  }
  return {
    mode: "serverless-pwa",
    app_url:
      typeof window !== "undefined" && window.location.origin.startsWith("http")
        ? window.location.origin + window.location.pathname
        : "https://y98821866-hash.github.io/omnidown/",
    apk_download_url: APK_RELEASE_URL,
    engine_label: "纯前端无服务器离线引擎 (无需开启电脑)",
  };
}

export async function triggerNativeYtdlpUpdate(): Promise<string> {
  const res = await nativeUpdateYtdlp();
  return res.message || "解析内核已更新至最新版本";
}
