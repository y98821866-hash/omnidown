import type { ImageItem, QualityOption, ResolvedMedia } from "../types";
import { extractUrlsFromText } from "../utils/links";
import {
  detectPlatformStrict,
  parseDouyinHtmlInBrowser,
  parseHtmlFallbackInBrowser,
  parseXiaohongshuHtmlInBrowser,
} from "./socialParsers";

export const APK_RELEASE_URL =
  "https://github.com/y98821866-hash/omnidown/releases/latest/download/OmniDown-v2.0.0.apk";

const IMAGE_EXTS = new Set(["png", "jpg", "jpeg", "webp", "gif", "bmp", "avif", "svg", "heic"]);
const VIDEO_EXTS = new Set(["mp4", "m4v", "mov", "webm", "mkv"]);
const AUDIO_EXTS = new Set(["mp3", "m4a", "aac", "wav", "flac", "ogg", "opus"]);
const FILE_EXTS = new Set([
  "pdf",
  "zip",
  "rar",
  "7z",
  "tar",
  "gz",
  "apk",
  "ipa",
  "exe",
  "dmg",
  "doc",
  "docx",
  "xls",
  "xlsx",
  "ppt",
  "pptx",
  "txt",
  "csv",
  "epub",
]);

const CORS_PROXIES: Array<(target: string) => string> = [
  (u) => `https://api.allorigins.win/raw?url=${encodeURIComponent(u)}`,
  (u) => `https://api.codetabs.com/v1/proxy?quest=${encodeURIComponent(u)}`,
  (u) => `https://corsproxy.io/?url=${encodeURIComponent(u)}`,
];

export function buildCorsSafeImageUrl(url?: string | null, isNative = false): string {
  if (!url) return "";
  if (url.startsWith("data:") || url.startsWith("blob:")) return url;
  if (!isNative && url.startsWith("http://")) {
    return `https://${url.slice(7)}`;
  }
  return url;
}

async function fetchWithTimeout(
  url: string,
  timeoutMs = 10000,
  externalSignal?: AbortSignal
): Promise<Response> {
  if (externalSignal?.aborted) {
    throw new DOMException("Aborted", "AbortError");
  }
  const controller = new AbortController();
  const onAbort = () => controller.abort();
  externalSignal?.addEventListener("abort", onAbort, { once: true });
  const timer = globalThis.setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, {
      credentials: "omit",
      referrerPolicy: "no-referrer",
      signal: controller.signal,
    });
  } finally {
    globalThis.clearTimeout(timer);
    externalSignal?.removeEventListener("abort", onAbort);
  }
}

export async function fetchBlobServerless(
  targetUrl: string,
  onProgress?: (loaded: number, total: number) => void,
  signal?: AbortSignal
): Promise<Blob> {
  const candidates = [targetUrl, ...CORS_PROXIES.map((fn) => fn(targetUrl))];
  let lastErr: Error | null = null;

  for (const candidate of candidates) {
    if (signal?.aborted) throw new DOMException("Aborted", "AbortError");
    try {
      const resp = await fetchWithTimeout(candidate, 45000, signal);
      if (!resp.ok) continue;

      const total = Number(resp.headers.get("content-length") || "0");
      if (!resp.body || !onProgress) {
        return await resp.blob();
      }

      const reader = resp.body.getReader();
      const chunks: Uint8Array[] = [];
      let loaded = 0;
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) {
          chunks.push(value);
          loaded += value.byteLength;
          onProgress(loaded, total);
        }
      }
      const mime = (resp.headers.get("content-type") || "application/octet-stream").split(";")[0].trim();
      return new Blob(chunks as BlobPart[], { type: mime });
    } catch (err) {
      lastErr = err instanceof Error ? err : new Error(String(err));
    }
  }

  throw lastErr || new Error("无法跨域获取该资源，请检查链接是否公开可访问");
}

async function fetchTextServerless(targetUrl: string): Promise<string> {
  const candidates = [targetUrl, ...CORS_PROXIES.map((fn) => fn(targetUrl))];
  for (const candidate of candidates) {
    try {
      const resp = await fetchWithTimeout(candidate, 10000);
      if (resp.ok) {
        const txt = await resp.text();
        if (txt && txt.length > 16) return txt;
      }
    } catch {
      // try next gateway
    }
  }
  throw new Error("无法读取目标页面内容");
}

async function fetchJsonServerless<T>(targetUrl: string, directOnly = false): Promise<T> {
  const candidates = directOnly ? [targetUrl] : [targetUrl, ...CORS_PROXIES.map((fn) => fn(targetUrl))];
  for (const candidate of candidates) {
    try {
      const resp = await fetchWithTimeout(candidate, 10000);
      if (resp.ok) {
        return (await resp.json()) as T;
      }
    } catch {
      // try next
    }
  }
  throw new Error("无法读取接口 JSON 数据");
}

function inspectByUrlExtension(sourceUrl: string): ResolvedMedia | null {
  try {
    const parsed = new URL(sourceUrl);
    const cleanPath = decodeURIComponent(parsed.pathname);
    const base = cleanPath.split("/").filter(Boolean).pop() || "";
    if (!base.includes(".")) return null;

    const ext = base.split(".").pop()?.toLowerCase() || "";
    const stem = base.slice(0, -(ext.length + 1)) || "download";

    if (IMAGE_EXTS.has(ext)) {
      return {
        source_url: sourceUrl,
        resolved_url: sourceUrl,
        platform: "direct",
        primary_kind: "image",
        title: stem,
        thumbnail: sourceUrl,
        referer: sourceUrl,
        capabilities: {
          can_mp4: false,
          can_mp3: false,
          can_png: true,
          can_cover_png: false,
          can_raw_file: true,
        },
        qualities: [],
        images: [{ index: 0, url: sourceUrl, referer: sourceUrl, ext }],
        file_info: { filename: base, ext, mime_type: `image/${ext === "jpg" ? "jpeg" : ext}` },
      };
    }

    if (VIDEO_EXTS.has(ext)) {
      return {
        source_url: sourceUrl,
        resolved_url: sourceUrl,
        platform: "direct",
        primary_kind: "video",
        title: stem,
        referer: sourceUrl,
        capabilities: {
          can_mp4: true,
          can_mp3: true,
          can_png: false,
          can_cover_png: false,
          can_raw_file: true,
        },
        qualities: [
          {
            id: "direct",
            label: "原画直链 · 相册兼容",
            ext: "mp4",
            album_compatible: true,
            recommended: true,
            direct_url: sourceUrl,
          },
        ],
        images: [],
        file_info: { filename: base, ext, mime_type: `video/${ext}` },
      };
    }

    if (AUDIO_EXTS.has(ext)) {
      return {
        source_url: sourceUrl,
        resolved_url: sourceUrl,
        platform: "direct",
        primary_kind: "audio",
        title: stem,
        referer: sourceUrl,
        capabilities: {
          can_mp4: false,
          can_mp3: true,
          can_png: false,
          can_cover_png: false,
          can_raw_file: true,
        },
        qualities: [],
        images: [],
        audio_url: sourceUrl,
        file_info: { filename: base, ext, mime_type: `audio/${ext}` },
      };
    }

    if (FILE_EXTS.has(ext)) {
      return {
        source_url: sourceUrl,
        resolved_url: sourceUrl,
        platform: "direct",
        primary_kind: "file",
        title: stem,
        referer: sourceUrl,
        capabilities: {
          can_mp4: false,
          can_mp3: false,
          can_png: false,
          can_cover_png: false,
          can_raw_file: true,
        },
        qualities: [],
        images: [],
        file_info: { filename: base, ext, mime_type: "application/octet-stream" },
      };
    }
  } catch {
    // ignore
  }
  return null;
}

async function resolveTwitterServerless(url: string): Promise<ResolvedMedia | null> {
  const m = url.match(/status\/(\d+)/i);
  if (!m?.[1]) return null;
  const tweetId = m[1];

  interface FxTweetResp {
    tweet?: {
      text?: string;
      author?: { name?: string };
      media?: {
        videos?: Array<{
          url: string;
          thumbnail_url?: string;
          duration?: number;
          height?: number;
        }>;
        photos?: Array<{ url: string; width?: number; height?: number }>;
      };
    };
  }

  const data = await fetchJsonServerless<FxTweetResp>(
    `https://api.fxtwitter.com/status/${tweetId}`,
    true
  );
  const tweet = data.tweet;
  if (!tweet?.media) return null;

  const videos = tweet.media.videos || [];
  const photos = tweet.media.photos || [];
  if (videos.length === 0 && photos.length === 0) return null;

  const title = (tweet.text || `X_推文_${tweetId}`).split(/\r?\n/)[0].slice(0, 72) || `X_推文_${tweetId}`;
  const qualities: QualityOption[] = videos.map((v, idx) => ({
    id: `tw_${idx}`,
    label: `${v.height || 1080}P 高清 MP4 · 相册兼容`,
    height: v.height || 1080,
    album_compatible: true,
    recommended: idx === 0,
    direct_url: v.url,
  }));

  const images: ImageItem[] = photos.map((p, idx) => ({
    index: idx,
    url: p.url,
    width: p.width || null,
    height: p.height || null,
    ext: "jpg",
  }));

  const hasV = qualities.length > 0;
  const hasP = images.length > 0;
  const thumb = videos[0]?.thumbnail_url || images[0]?.url || null;

  return {
    source_url: url,
    resolved_url: url,
    platform: "twitter",
    primary_kind: hasV && hasP ? "mixed" : hasV ? "video" : images.length > 1 ? "image_set" : "image",
    title,
    author: tweet.author?.name || null,
    thumbnail: thumb,
    duration: videos[0]?.duration || null,
    capabilities: {
      can_mp4: hasV,
      can_mp3: hasV,
      can_png: hasP,
      can_cover_png: hasV && !hasP && Boolean(thumb),
      can_raw_file: false,
    },
    qualities,
    images,
  };
}

async function resolveTikTokOrDouyinViaTikwm(url: string, platform: "tiktok" | "douyin"): Promise<ResolvedMedia | null> {
  interface TikWmResp {
    code?: number;
    data?: {
      title?: string;
      duration?: number;
      cover?: string;
      hdplay?: string;
      play?: string;
      music?: string;
      images?: string[];
      author?: { nickname?: string };
    };
  }

  const api = `https://www.tikwm.com/api/?url=${encodeURIComponent(url)}&hd=1`;
  const resp = await fetchJsonServerless<TikWmResp>(api);
  const d = resp?.data;
  if (resp?.code !== 0 || !d) return null;

  const title = (d.title || (platform === "douyin" ? "抖音作品" : "TikTok 作品")).slice(0, 72);
  const author = d.author?.nickname || null;

  const normTikUrl = (raw?: string | null): string | null => {
    if (!raw) return null;
    try {
      return new URL(raw, "https://www.tikwm.com").toString();
    } catch {
      return raw;
    }
  };

  if (Array.isArray(d.images) && d.images.length > 0) {
    const images: ImageItem[] = d.images.map((u, idx) => ({
      index: idx,
      url: normTikUrl(u) || u,
      ext: "webp",
    }));
    const bgm = normTikUrl(d.music);
    return {
      source_url: url,
      resolved_url: url,
      platform,
      primary_kind: images.length > 1 ? "image_set" : "image",
      title,
      author,
      thumbnail: images[0].url,
      capabilities: {
        can_mp4: false,
        can_mp3: Boolean(bgm),
        can_png: true,
        can_cover_png: false,
        can_raw_file: false,
      },
      qualities: [],
      images,
      audio_url: bgm,
    };
  }

  const qualities: QualityOption[] = [];
  const hdUrl = normTikUrl(d.hdplay);
  const sdUrl = normTikUrl(d.play);
  const coverUrl = normTikUrl(d.cover);
  const musicUrl = normTikUrl(d.music);

  if (hdUrl) {
    qualities.push({
      id: "hd",
      label: "1080P 无水印高清 · 相册兼容",
      height: 1080,
      album_compatible: true,
      recommended: true,
      direct_url: hdUrl,
    });
  }
  if (sdUrl) {
    qualities.push({
      id: "sd",
      label: "720P 无水印标清 · 相册兼容",
      height: 720,
      album_compatible: true,
      recommended: qualities.length === 0,
      direct_url: sdUrl,
    });
  }
  if (qualities.length === 0) return null;

  return {
    source_url: url,
    resolved_url: url,
    platform,
    primary_kind: "video",
    title,
    author,
    thumbnail: coverUrl,
    duration: d.duration || null,
    capabilities: {
      can_mp4: true,
      can_mp3: true,
      can_png: false,
      can_cover_png: Boolean(coverUrl),
      can_raw_file: false,
    },
    qualities,
    images: [],
    audio_url: musicUrl,
  };
}

async function resolveBilibiliServerless(url: string): Promise<ResolvedMedia | null> {
  let bvid = url.match(/(BV[0-9A-Za-z]{10})/)?.[1] || "";
  if (!bvid && url.includes("b23.tv")) {
    const html = await fetchTextServerless(url);
    bvid = html.match(/(BV[0-9A-Za-z]{10})/)?.[1] || "";
  }
  if (!bvid) return null;

  interface BiliView {
    code?: number;
    data?: {
      bvid: string;
      cid: number;
      title: string;
      pic: string;
      duration: number;
      owner?: { name?: string };
    };
  }
  const view = await fetchJsonServerless<BiliView>(
    `https://api.bilibili.com/x/web-interface/view?bvid=${bvid}`
  );
  if (view.code !== 0 || !view.data) return null;

  interface BiliPlay {
    code?: number;
    data?: {
      durl?: Array<{ url: string; size?: number }>;
    };
  }
  const play = await fetchJsonServerless<BiliPlay>(
    `https://api.bilibili.com/x/player/playurl?bvid=${bvid}&cid=${view.data.cid}&qn=80&fnval=1&platform=html5&high_quality=1`
  );
  const directMp4 = play.data?.durl?.[0]?.url;
  if (!directMp4) return null;

  const cover = view.data.pic?.replace(/^http:\/\//, "https://") || null;
  return {
    source_url: url,
    resolved_url: `https://www.bilibili.com/video/${bvid}`,
    platform: "bilibili",
    primary_kind: "video",
    title: view.data.title,
    author: view.data.owner?.name || null,
    thumbnail: cover,
    referer: "https://www.bilibili.com/",
    duration: view.data.duration,
    capabilities: {
      can_mp4: true,
      can_mp3: true,
      can_png: false,
      can_cover_png: Boolean(cover),
      can_raw_file: false,
    },
    qualities: [
      {
        id: "bili_html5_hd",
        label: "高清 MP4 · 相册兼容",
        height: 720,
        filesize_approx: play.data?.durl?.[0]?.size || null,
        album_compatible: true,
        recommended: true,
        direct_url: directMp4,
      },
    ],
    images: [],
  };
}

async function resolveRedditServerless(url: string): Promise<ResolvedMedia | null> {
  const parsed = new URL(url);
  let jsonEndpoint = "";
  if (parsed.hostname.endsWith("redd.it") && !parsed.hostname.startsWith("v.") && !parsed.hostname.startsWith("i.")) {
    const postId = parsed.pathname.replace(/^\/+|\/+$/g, "");
    if (!postId) return null;
    jsonEndpoint = `https://www.reddit.com/comments/${postId}.json?raw_json=1`;
  } else if (parsed.pathname.includes("/comments/")) {
    const clean = `${parsed.origin}${parsed.pathname}`.replace(/\/+$/, "");
    jsonEndpoint = `${clean}.json?raw_json=1`;
  } else {
    return null;
  }

  const listings = await fetchJsonServerless<Array<{ data?: { children?: Array<{ data?: Record<string, unknown> }> } }>>(
    jsonEndpoint
  );
  const post = listings?.[0]?.data?.children?.[0]?.data;
  if (!post) return null;

  const title = String(post.title || "Reddit 帖子").slice(0, 76);
  const author = typeof post.author === "string" ? post.author : null;
  const media = (post.secure_media || post.media) as Record<string, unknown> | undefined;
  const rv = media?.reddit_video as Record<string, unknown> | undefined;

  if (rv && typeof rv.fallback_url === "string") {
    const videoOnlyUrl = rv.fallback_url.replace(/&amp;/g, "&");
    return {
      source_url: url,
      resolved_url: url,
      platform: "reddit",
      primary_kind: "video",
      title,
      author,
      thumbnail: typeof post.thumbnail === "string" && post.thumbnail.startsWith("http") ? post.thumbnail : null,
      capabilities: {
        can_mp4: true,
        can_mp3: false, // Reddit DASH fallback_url is a video-only stream without muxed audio
        can_png: false,
        can_cover_png: false,
        can_raw_file: false,
      },
      qualities: [
        {
          id: "reddit_mp4",
          label: `${rv.height || 720}P MP4`,
          height: typeof rv.height === "number" ? rv.height : 720,
          album_compatible: true,
          recommended: true,
          direct_url: videoOnlyUrl,
        },
      ],
      images: [],
    };
  }

  if (post.media_metadata && typeof post.media_metadata === "object") {
    const metaMap = post.media_metadata as Record<string, Record<string, unknown>>;
    const galleryOrder = (
      (post.gallery_data as Record<string, unknown> | undefined)?.items as
        | Array<{ media_id?: string }>
        | undefined
    )?.map((g) => g.media_id).filter((id): id is string => Boolean(id));

    const orderedKeys = galleryOrder && galleryOrder.length > 0 ? galleryOrder : Object.keys(metaMap);
    const images: ImageItem[] = [];
    for (const key of orderedKeys) {
      const val = metaMap[key];
      const s = val?.s as Record<string, unknown> | undefined;
      const imgUrl = ((s?.u || s?.gif) as string | undefined)?.replace(/&amp;/g, "&");
      if (imgUrl) {
        images.push({ index: images.length, url: imgUrl, ext: "jpg" });
      }
    }
    if (images.length > 0) {
      return {
        source_url: url,
        resolved_url: url,
        platform: "reddit",
        primary_kind: images.length > 1 ? "image_set" : "image",
        title,
        author,
        thumbnail: images[0].url,
        capabilities: {
          can_mp4: false,
          can_mp3: false,
          can_png: true,
          can_cover_png: false,
          can_raw_file: false,
        },
        qualities: [],
        images,
      };
    }
  }

  if (typeof post.url_overridden_by_dest === "string") {
    return inspectByUrlExtension(post.url_overridden_by_dest);
  }
  return null;
}

export async function resolveServerlessInBrowser(rawText: string): Promise<ResolvedMedia> {
  const urls = extractUrlsFromText(rawText);
  if (urls.length === 0) {
    throw new Error("未检测到有效链接，请粘贴包含 http:// 或 https:// 的网址或分享口令");
  }

  const targetUrl = urls[0];
  const byExt = inspectByUrlExtension(targetUrl);
  if (byExt) return byExt;

  const plat = detectPlatformStrict(targetUrl);

  if (plat === "twitter") {
    const tw = await resolveTwitterServerless(targetUrl).catch(() => null);
    if (tw) return tw;
  }

  if (plat === "tiktok") {
    const tk = await resolveTikTokOrDouyinViaTikwm(targetUrl, "tiktok").catch(() => null);
    if (tk) return tk;
  }

  if (plat === "douyin") {
    const tkDy = await resolveTikTokOrDouyinViaTikwm(targetUrl, "douyin").catch(() => null);
    if (tkDy) return tkDy;
    const html = await fetchTextServerless(targetUrl).catch(() => "");
    const dy = parseDouyinHtmlInBrowser(targetUrl, html);
    if (dy) return dy;
  }

  if (plat === "xiaohongshu") {
    const html = await fetchTextServerless(targetUrl).catch(() => "");
    const xhs = parseXiaohongshuHtmlInBrowser(targetUrl, html);
    if (xhs) return xhs;
  }

  if (plat === "bilibili") {
    const bili = await resolveBilibiliServerless(targetUrl).catch(() => null);
    if (bili) return bili;
  }

  if (plat === "reddit") {
    const rd = await resolveRedditServerless(targetUrl).catch(() => null);
    if (rd) return rd;
  }

  // Generic web page or extensionless direct resource
  const htmlOrText = await fetchTextServerless(targetUrl).catch(() => "");
  if (htmlOrText) {
    const xhsTry = parseXiaohongshuHtmlInBrowser(targetUrl, htmlOrText);
    if (xhsTry) return xhsTry;
    const dyTry = parseDouyinHtmlInBrowser(targetUrl, htmlOrText);
    if (dyTry) return dyTry;
    const scraped = parseHtmlFallbackInBrowser(targetUrl, htmlOrText);
    if (scraped) return scraped;
  }

  if (plat === "youtube" || plat === "instagram") {
    throw new Error(
      `纯网页浏览器受限于 ${plat === "youtube" ? "YouTube" : "Instagram"} 跨域安全策略。Android 手机请点击页面顶部安装「万象下载独立版 (.apk)」，内置完整离线 yt-dlp + FFmpeg 引擎可直接下载 1000+ 视频网站！`
    );
  }

  throw new Error(
    "纯网页模式未能直接穿透该链接的反爬限制。若使用 Android 手机，请安装页面顶部的「万象下载独立版 APK」（内置完整离线 yt-dlp + FFmpeg 内核）。"
  );
}
