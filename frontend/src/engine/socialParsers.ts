import type {
  ImageItem,
  PlatformId,
  QualityOption,
  ResolvedMedia,
} from "../types";

const PLATFORM_DOMAIN_MAP: Array<[PlatformId, string[]]> = [
  ["bilibili", ["bilibili.com", "b23.tv", "bilivideo.com", "bilivideo.cn", "hdslb.com"]],
  [
    "douyin",
    [
      "douyin.com",
      "iesdouyin.com",
      "douyinpic.com",
      "douyinvod.com",
      "douyinstatic.com",
      "snssdk.com",
      "amemv.com",
    ],
  ],
  ["xiaohongshu", ["xiaohongshu.com", "xhslink.com", "xhscdn.com"]],
  ["youtube", ["youtube.com", "youtu.be", "googlevideo.com", "ytimg.com"]],
  ["tiktok", ["tiktok.com", "tiktokcdn.com", "tiktokcdn-us.com", "tiktokcdn-eu.com", "tiktokv.com"]],
  ["twitter", ["twitter.com", "x.com", "twimg.com", "t.co"]],
  ["instagram", ["instagram.com", "cdninstagram.com", "instagr.am"]],
  ["reddit", ["reddit.com", "redd.it", "v.redd.it", "i.redd.it"]],
];

export function hostMatchesAny(host: string, domains: string[]): boolean {
  const norm = host.trim().toLowerCase().replace(/\.+$/, "");
  if (!norm) return false;
  return domains.some((d) => {
    const clean = d.trim();
    return norm === clean || norm.endsWith(`.${clean}`);
  });
}

export function detectPlatformStrict(url: string): PlatformId {
  try {
    const host = new URL(url).hostname;
    for (const [plat, domains] of PLATFORM_DOMAIN_MAP) {
      if (hostMatchesAny(host, domains)) {
        return plat;
      }
    }
  } catch {
    // ignore malformed URL
  }
  return "web";
}

function ensureHttps(u: string): string {
  if (u.startsWith("http://")) return `https://${u.slice(7)}`;
  if (u.startsWith("//")) return `https:${u}`;
  return u;
}

export function extractBalancedJsonAfter(
  html: string,
  marker: string
): Record<string, unknown> | null {
  const idx = html.indexOf(marker);
  if (idx < 0) return null;
  const start = html.indexOf("{", idx + marker.length);
  if (start < 0) return null;

  let depth = 0;
  let inStr = false;
  let escape = false;
  let end = -1;

  for (let pos = start; pos < html.length; pos++) {
    const ch = html[pos];
    if (inStr) {
      if (escape) {
        escape = false;
      } else if (ch === "\\") {
        escape = true;
      } else if (ch === '"') {
        inStr = false;
      }
      continue;
    }
    if (ch === '"') {
      inStr = true;
    } else if (ch === "{") {
      depth += 1;
    } else if (ch === "}") {
      depth -= 1;
      if (depth === 0) {
        end = pos + 1;
        break;
      }
    }
  }

  if (end < 0) return null;
  const raw = html.slice(start, end).replace(/([:[,])\s*undefined\b/g, "$1null");
  try {
    return JSON.parse(raw) as Record<string, unknown>;
  } catch {
    return null;
  }
}

export function parseXiaohongshuHtmlInBrowser(
  url: string,
  html: string
): ResolvedMedia | null {
  if (!html) return null;
  const state = extractBalancedJsonAfter(html, "window.__INITIAL_STATE__");
  if (!state) return null;

  const noteRoot = (state.note || {}) as Record<string, unknown>;
  const detailMap = (noteRoot.noteDetailMap || {}) as Record<string, Record<string, unknown>>;
  const firstId = typeof noteRoot.firstNoteId === "string" ? noteRoot.firstNoteId : "";

  let note: Record<string, unknown> | null = null;
  if (firstId && detailMap[firstId] && typeof detailMap[firstId].note === "object") {
    note = detailMap[firstId].note as Record<string, unknown>;
  } else {
    for (const entry of Object.values(detailMap)) {
      if (entry && typeof entry.note === "object" && entry.note) {
        note = entry.note as Record<string, unknown>;
        break;
      }
    }
  }
  if (!note) {
    const nd = ((state.noteData as Record<string, unknown>)?.data as Record<string, unknown>)
      ?.noteData;
    if (nd && typeof nd === "object") note = nd as Record<string, unknown>;
  }
  if (!note) return null;

  const rawTitle = String(note.title || note.desc || "小红书笔记").trim();
  const title = (rawTitle.split(/\r?\n/)[0] || "小红书笔记").slice(0, 80);
  const author = (note.user as Record<string, unknown> | undefined)?.nickname as string | undefined;
  const noteType = String(note.type || "normal").toLowerCase();
  const rawImages = Array.isArray(note.imageList) ? note.imageList : [];

  const images: ImageItem[] = [];
  const liveQualities: QualityOption[] = [];

  for (let i = 0; i < rawImages.length; i++) {
    const item = rawImages[i] as Record<string, unknown>;
    if (!item) continue;
    let imgUrl = String(item.urlDefault || item.urlPre || item.url || "");
    if (!imgUrl && Array.isArray(item.infoList) && item.infoList.length > 0) {
      const lastInfo = item.infoList[item.infoList.length - 1] as Record<string, unknown>;
      imgUrl = String(lastInfo?.url || "");
    }
    if (!imgUrl) continue;
    imgUrl = ensureHttps(imgUrl);

    let liveUrl: string | null = null;
    if (item.livePhoto && item.stream && typeof item.stream === "object") {
      const streamObj = item.stream as Record<string, unknown>;
      for (const codec of ["h264", "h265", "av1"]) {
        const arr = streamObj[codec];
        if (Array.isArray(arr) && arr[0] && typeof arr[0] === "object") {
          const master = (arr[0] as Record<string, unknown>).masterUrl;
          if (typeof master === "string" && master) {
            liveUrl = ensureHttps(master);
            break;
          }
        }
      }
    }

    if (liveUrl) {
      liveQualities.push({
        id: `live_${i}`,
        label: `实况动态图 #${i + 1} (MP4)`,
        album_compatible: true,
        recommended: liveQualities.length === 0,
        direct_url: liveUrl,
      });
    }

    images.push({
      index: images.length,
      url: imgUrl,
      referer: "https://www.xiaohongshu.com/",
      width: typeof item.width === "number" ? item.width : null,
      height: typeof item.height === "number" ? item.height : null,
      ext: "webp",
      live_video_url: liveUrl,
    });
  }

  const videoQualities: QualityOption[] = [];
  const streamDict = (
    ((note.video as Record<string, unknown>)?.media as Record<string, unknown>)
      ?.stream as Record<string, unknown>
  ) || {};

  for (const [codec, albumOk] of [
    ["h264", true],
    ["h265", true],
    ["av1", false],
  ] as const) {
    const list = streamDict[codec];
    if (Array.isArray(list)) {
      for (const s of list) {
        if (s && typeof s === "object") {
          const rec = s as Record<string, unknown>;
          if (typeof rec.masterUrl === "string" && rec.masterUrl) {
            const h = typeof rec.height === "number" ? rec.height : 1080;
            videoQualities.push({
              id: `${codec}_${h}_${videoQualities.length}`,
              label: `${h}P 无水印 (${codec.toUpperCase()})`,
              height: h,
              vcodec: codec,
              album_compatible: albumOk,
              recommended: false,
              direct_url: ensureHttps(rec.masterUrl),
            });
          }
        }
      }
    }
  }

  if (noteType === "video" && videoQualities.length > 0) {
    videoQualities[0].recommended = true;
    const cover = images[0]?.url || null;
    return {
      source_url: url,
      resolved_url: url,
      platform: "xiaohongshu",
      primary_kind: "video",
      title,
      author: author || null,
      thumbnail: cover,
      referer: "https://www.xiaohongshu.com/",
      capabilities: {
        can_mp4: true,
        can_mp3: true,
        can_png: false,
        can_cover_png: Boolean(cover),
        can_raw_file: false,
      },
      qualities: videoQualities,
      images: images.slice(0, 1),
    };
  }

  if (images.length === 0) return null;
  const hasLive = liveQualities.length > 0;
  return {
    source_url: url,
    resolved_url: url,
    platform: "xiaohongshu",
    primary_kind: hasLive ? "mixed" : images.length > 1 ? "image_set" : "image",
    title,
    author: author || null,
    thumbnail: images[0].url,
    referer: "https://www.xiaohongshu.com/",
    capabilities: {
      can_mp4: hasLive,
      can_mp3: hasLive,
      can_png: true,
      can_cover_png: false,
      can_raw_file: false,
    },
    qualities: liveQualities,
    images,
  };
}

function findAwemeItem(obj: unknown): Record<string, unknown> | null {
  if (!obj || typeof obj !== "object") return null;
  if (Array.isArray(obj)) {
    for (const el of obj) {
      const f = findAwemeItem(el);
      if (f) return f;
    }
    return null;
  }
  const rec = obj as Record<string, unknown>;
  if (Array.isArray(rec.item_list) && rec.item_list[0] && typeof rec.item_list[0] === "object") {
    return rec.item_list[0] as Record<string, unknown>;
  }
  if (rec.aweme_detail && typeof rec.aweme_detail === "object") {
    return rec.aweme_detail as Record<string, unknown>;
  }
  for (const val of Object.values(rec)) {
    const f = findAwemeItem(val);
    if (f) return f;
  }
  return null;
}

export function parseDouyinHtmlInBrowser(
  url: string,
  html: string
): ResolvedMedia | null {
  if (!html) return null;
  let data = extractBalancedJsonAfter(html, "window._ROUTER_DATA");
  if (!data) {
    const m = html.match(/<script[^>]+id=["']RENDER_DATA["'][^>]*>([\s\S]*?)<\/script>/i);
    if (m?.[1]) {
      try {
        data = JSON.parse(decodeURIComponent(m[1].trim())) as Record<string, unknown>;
      } catch {
        data = null;
      }
    }
  }
  if (!data) return null;
  const item = findAwemeItem(data);
  if (!item) return null;

  const rawDesc = String(item.desc || item.preview_title || "抖音作品").trim();
  const title = (rawDesc.split(/\r?\n/)[0] || "抖音作品").slice(0, 80);
  const author = (item.author as Record<string, unknown> | undefined)?.nickname as string | undefined;

  let bgmUrl: string | null = null;
  const musicUrls = (
    (item.music as Record<string, unknown> | undefined)?.play_url as Record<string, unknown> | undefined
  )?.url_list;
  if (Array.isArray(musicUrls) && typeof musicUrls[0] === "string" && musicUrls[0].startsWith("http")) {
    bgmUrl = ensureHttps(musicUrls[0]);
  }

  if (Array.isArray(item.images) && item.images.length > 0) {
    const images: ImageItem[] = [];
    for (const rawImg of item.images) {
      if (!rawImg || typeof rawImg !== "object") continue;
      const im = rawImg as Record<string, unknown>;
      const list = Array.isArray(im.url_list)
        ? im.url_list.filter((u): u is string => typeof u === "string" && u.startsWith("http"))
        : [];
      if (list.length === 0) continue;
      const nonHeic = list.filter((u) => !u.toLowerCase().includes(".heic"));
      const chosen = ensureHttps(nonHeic[nonHeic.length - 1] || list[list.length - 1]);
      images.push({
        index: images.length,
        url: chosen,
        referer: "https://www.douyin.com/",
        width: typeof im.width === "number" ? im.width : null,
        height: typeof im.height === "number" ? im.height : null,
        ext: "webp",
      });
    }
    if (images.length > 0) {
      return {
        source_url: url,
        resolved_url: url,
        platform: "douyin",
        primary_kind: images.length > 1 ? "image_set" : "image",
        title,
        author: author || null,
        thumbnail: images[0].url,
        referer: "https://www.douyin.com/",
        capabilities: {
          can_mp4: false,
          can_mp3: Boolean(bgmUrl),
          can_png: true,
          can_cover_png: false,
          can_raw_file: false,
        },
        qualities: [],
        images,
        audio_url: bgmUrl,
      };
    }
  }

  const videoObj = (item.video || {}) as Record<string, unknown>;
  const playList = (videoObj.play_addr as Record<string, unknown> | undefined)?.url_list;
  if (Array.isArray(playList) && typeof playList[0] === "string") {
    const wmFree = ensureHttps(playList[0].replace("/playwm/", "/play/"));
    const coverList = (videoObj.cover as Record<string, unknown> | undefined)?.url_list;
    const cover =
      Array.isArray(coverList) && typeof coverList[0] === "string"
        ? ensureHttps(coverList[0])
        : null;
    return {
      source_url: url,
      resolved_url: url,
      platform: "douyin",
      primary_kind: "video",
      title,
      author: author || null,
      thumbnail: cover,
      referer: "https://www.douyin.com/",
      capabilities: {
        can_mp4: true,
        can_mp3: true,
        can_png: false,
        can_cover_png: Boolean(cover),
        can_raw_file: false,
      },
      qualities: [
        {
          id: "douyin_origin",
          label: "1080P 无水印原画 · 相册兼容",
          height: 1080,
          album_compatible: true,
          recommended: true,
          direct_url: wmFree,
        },
      ],
      images: [],
      audio_url: bgmUrl,
    };
  }

  return null;
}

export function parseHtmlFallbackInBrowser(
  url: string,
  html: string
): ResolvedMedia | null {
  if (!html || typeof DOMParser === "undefined") return null;
  const doc = new DOMParser().parseFromString(html, "text/html");

  const metaContent = (sel: string) =>
    doc.querySelector(sel)?.getAttribute("content")?.trim() || "";

  const title =
    metaContent('meta[property="og:title"]') ||
    metaContent('meta[name="twitter:title"]') ||
    doc.title?.trim() ||
    new URL(url).hostname;

  const videos: string[] = [];
  const audios: string[] = [];
  const imgs: string[] = [];

  const pushAbs = (arr: string[], raw?: string | null) => {
    if (!raw || raw.startsWith("data:") || raw.startsWith("blob:")) return;
    try {
      const full = new URL(raw.trim(), url).toString();
      if ((full.startsWith("http://") || full.startsWith("https://")) && !arr.includes(full)) {
        arr.push(full);
      }
    } catch {
      // ignore
    }
  };

  for (const prop of ["og:video:secure_url", "og:video:url", "og:video"]) {
    const v = metaContent(`meta[property="${prop}"]`);
    if (v && !v.endsWith(".html")) pushAbs(videos, v);
  }
  doc.querySelectorAll("video, video source").forEach((el) => pushAbs(videos, el.getAttribute("src")));
  doc.querySelectorAll("audio, audio source").forEach((el) => pushAbs(audios, el.getAttribute("src")));

  for (const prop of ["og:image:secure_url", "og:image", "twitter:image"]) {
    pushAbs(imgs, metaContent(`meta[property="${prop}"]`) || metaContent(`meta[name="${prop}"]`));
  }
  doc.querySelectorAll("img").forEach((el) => {
    const src = el.getAttribute("data-src") || el.getAttribute("src") || "";
    if (/avatar|favicon|logo|icon|emoji|sprite/i.test(src)) return;
    const w = Number(el.getAttribute("width") || "0");
    if (w > 0 && w < 120) return;
    pushAbs(imgs, src);
  });

  if (videos.length === 0 && audios.length === 0 && imgs.length === 0) return null;

  const hasVideo = videos.length > 0;
  const hasAudio = audios.length > 0 || hasVideo;
  const hasImages = imgs.length > 0;
  const primaryKind =
    hasVideo && imgs.length >= 2
      ? "mixed"
      : hasVideo
      ? "video"
      : imgs.length >= 2
      ? "image_set"
      : hasImages
      ? "image"
      : "audio";

  return {
    source_url: url,
    resolved_url: url,
    platform: detectPlatformStrict(url),
    primary_kind: primaryKind,
    title,
    thumbnail: imgs[0] || null,
    referer: url,
    capabilities: {
      can_mp4: hasVideo,
      can_mp3: hasAudio,
      can_png: hasImages && primaryKind !== "video",
      can_cover_png: primaryKind === "video" && hasImages,
      can_raw_file: false,
    },
    qualities: videos.map((v, idx) => ({
      id: `web_${idx}`,
      label: idx === 0 ? "网页原画视频" : `视频源 ${idx + 1}`,
      album_compatible: true,
      recommended: idx === 0,
      direct_url: v,
    })),
    images: imgs.slice(0, 36).map((u, idx) => ({ index: idx, url: u, referer: url })),
    audio_url: audios[0] || null,
  };
}
