const URL_CANDIDATE_RE = /https?:\/\/[A-Za-z0-9\-._~:/?#[\]@!$&'()*+,;=%]+/g;
const TRAILING_PUNCT = new Set([
  ".",
  ",",
  ";",
  ":",
  "!",
  "?",
  "'",
  '"',
  "`",
  ">",
  "，",
  "。",
  "！",
  "？",
  "；",
  "：",
  "、",
  "）",
  "】",
  "》",
  "”",
  "’",
]);

function trimUnbalancedTrailing(raw: string): string {
  let u = raw;
  while (u.length > 0) {
    const last = u[u.length - 1];
    if (last === ")") {
      const opens = (u.match(/\(/g) || []).length;
      const closes = (u.match(/\)/g) || []).length;
      if (closes > opens) {
        u = u.slice(0, -1);
        continue;
      }
      break;
    }
    if (last === "]") {
      const opens = (u.match(/\[/g) || []).length;
      const closes = (u.match(/\]/g) || []).length;
      if (closes > opens) {
        u = u.slice(0, -1);
        continue;
      }
      break;
    }
    if (TRAILING_PUNCT.has(last)) {
      u = u.slice(0, -1);
      continue;
    }
    break;
  }
  return u;
}

export function extractUrlsFromText(text: string): string[] {
  if (!text) return [];
  const matches = text.match(URL_CANDIDATE_RE) || [];
  const seen = new Set<string>();
  const result: string[] = [];
  for (const m of matches) {
    const cleaned = trimUnbalancedTrailing(m);
    try {
      const parsed = new URL(cleaned);
      if ((parsed.protocol === "http:" || parsed.protocol === "https:") && !seen.has(cleaned)) {
        seen.add(cleaned);
        result.push(cleaned);
      }
    } catch {
      // ignore invalid URL fragments
    }
  }
  return result;
}

export function formatShortUrlLabel(url: string): string {
  try {
    const u = new URL(url);
    const host = u.hostname.replace(/^www\./, "");
    const path = u.pathname === "/" ? "" : u.pathname;
    const combined = `${host}${path}`;
    return combined.length > 42 ? `${combined.slice(0, 39)}...` : combined;
  } catch {
    return url.slice(0, 42);
  }
}

export function formatBytes(bytes?: number | null): string {
  if (!bytes || bytes <= 0) return "";
  if (bytes >= 1024 * 1024 * 1024) {
    return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
  }
  if (bytes >= 1024 * 1024) {
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

export function formatDuration(seconds?: number | null): string {
  if (!seconds || seconds <= 0) return "";
  const total = Math.round(seconds);
  const hrs = Math.floor(total / 3600);
  const mins = Math.floor((total % 3600) / 60);
  const secs = total % 60;
  const pad = (n: number) => String(n).padStart(2, "0");
  if (hrs > 0) {
    return `${hrs}:${pad(mins)}:${pad(secs)}`;
  }
  return `${mins}:${pad(secs)}`;
}

export const PLATFORM_NAMES: Record<string, string> = {
  youtube: "YouTube",
  bilibili: "哔哩哔哩",
  douyin: "抖音",
  xiaohongshu: "小红书",
  tiktok: "TikTok",
  twitter: "X / Twitter",
  instagram: "Instagram",
  reddit: "Reddit",
  direct: "直链文件",
  web: "网页媒体",
};
