import { useCallback, useEffect, useMemo, useState } from "react";
import {
  createDownloadTask,
  deleteDownloadTask,
  listDownloadTasks,
  loginCookieWeb,
  resolveMediaLink,
  subscribeWebTaskUpdates,
} from "./api";
import { FormatSheet } from "./components/FormatSheet";
import {
  IconClipboard,
  IconClose,
  IconDownload,
  IconLink,
  IconPhoneQr,
  IconSettings,
} from "./components/Icons";
import { SettingsDrawer } from "./components/SettingsDrawer";
import { TaskList } from "./components/TaskList";
import { isNativeAndroidApp } from "./engine/nativeBridge";
import { APK_RELEASE_URL } from "./engine/serverlessResolver";
import { detectPlatformStrict } from "./engine/socialParsers";
import type { ResolvedMedia, TargetFormat, TaskStatusResponse } from "./types";
import { extractUrlsFromText, formatShortUrlLabel } from "./utils/links";

const LAST_CLIPBOARD_KEY = "omnidown_last_clip_url";
const HIDE_APK_BANNER_KEY = "omnidown_hide_apk_bar";

const PRESET_LOGIN_LABELS: Record<string, string> = {
  bilibili: "哔哩哔哩 (B站)",
  douyin: "抖音",
  xiaohongshu: "小红书",
  youtube: "YouTube",
  twitter: "X (Twitter)",
  instagram: "Instagram",
  tiktok: "TikTok",
};

const AUTH_ERROR_PATTERN =
  /登录|cookie|访问限制|风控|会员|年龄|权限|私密|受限|401|403|login|sign in|members|age|private|bot|captcha/i;

const EXPANDED_PLAT_TAG_RE = /\[([a-z0-9_]+)\]/i;
const EXPANDED_TARGET_TAG_RE = /\[target:(https?:\/\/[^\]\s]+)\]/i;

function cleanAuthErrorDisplay(errorMsg: string): string {
  return errorMsg
    .replace(/\s*\[target:https?:\/\/[^\]\s]+\]/gi, "")
    .replace(/\s*\[(bilibili|douyin|xiaohongshu|youtube|twitter|instagram|tiktok)\]/gi, "")
    .trim();
}

function inferLoginRetryTarget(
  failedText: string,
  errorMsg: string | null,
  isNative: boolean
): { target: string; label: string } | null {
  if (!isNative || !errorMsg || !AUTH_ERROR_PATTERN.test(errorMsg)) {
    return null;
  }

  // 1. Highest priority: backend 302-expanded explicit target or preset tag (handles shorteners like t.cn / bit.ly)
  const platTag = EXPANDED_PLAT_TAG_RE.exec(errorMsg)?.[1]?.toLowerCase();
  if (platTag && PRESET_LOGIN_LABELS[platTag]) {
    return { target: platTag, label: PRESET_LOGIN_LABELS[platTag] };
  }

  const expandedUrl = EXPANDED_TARGET_TAG_RE.exec(errorMsg)?.[1];
  if (expandedUrl) {
    const expPlat = detectPlatformStrict(expandedUrl);
    if (PRESET_LOGIN_LABELS[expPlat]) {
      return { target: expPlat, label: PRESET_LOGIN_LABELS[expPlat] };
    }
    try {
      const parsedExp = new URL(expandedUrl);
      if (parsedExp.protocol === "http:" || parsedExp.protocol === "https:") {
        const host = parsedExp.hostname.replace(/^www\./i, "");
        if (host) return { target: expandedUrl, label: host };
      }
    } catch {
      // fall through
    }
  }

  for (const [scope, label] of Object.entries(PRESET_LOGIN_LABELS)) {
    if (errorMsg.toLowerCase().includes(scope) || errorMsg.includes(label)) {
      return { target: scope, label };
    }
  }

  // 2. Next priority: inspect user's raw input URL
  const firstUrl = extractUrlsFromText(failedText)[0];
  if (firstUrl) {
    const plat = detectPlatformStrict(firstUrl);
    if (PRESET_LOGIN_LABELS[plat]) {
      return { target: plat, label: PRESET_LOGIN_LABELS[plat] };
    }
    try {
      const parsed = new URL(firstUrl);
      if (parsed.protocol === "http:" || parsed.protocol === "https:") {
        const host = parsed.hostname.replace(/^www\./i, "");
        if (host) {
          return { target: firstUrl, label: host };
        }
      }
    } catch {
      // ignore invalid URL
    }
  }
  return null;
}

function readAndClearIncomingQueryShare(): string | null {
  const params = new URLSearchParams(window.location.search);
  const parts = [params.get("url"), params.get("text"), params.get("title")]
    .filter((v): v is string => Boolean(v && v.trim()))
    .map((v) => v.trim());

  if (parts.length === 0) return null;
  window.history.replaceState({}, "", window.location.pathname);
  return parts.join(" ");
}

export default function App() {
  const isNative = isNativeAndroidApp();

  const [inputText, setInputText] = useState("");
  const [lastAttemptText, setLastAttemptText] = useState("");
  const [resolving, setResolving] = useState(false);
  const [loggingInAndRetrying, setLoggingInAndRetrying] = useState(false);
  const [resolveError, setResolveError] = useState<string | null>(null);
  const [resolvedMedia, setResolvedMedia] = useState<ResolvedMedia | null>(null);

  const [submittingTask, setSubmittingTask] = useState(false);
  const [tasks, setTasks] = useState<TaskStatusResponse[]>([]);
  const [clipboardCandidate, setClipboardCandidate] = useState<string | null>(null);
  const [settingsTab, setSettingsTab] = useState<"install" | "cookies" | null>(null);
  const [showApkBar, setShowApkBar] = useState<boolean>(
    () => !isNative && localStorage.getItem(HIDE_APK_BANNER_KEY) !== "1"
  );

  const detectedUrls = useMemo(() => extractUrlsFromText(inputText), [inputText]);

  const loginRetryTarget = useMemo(
    () => inferLoginRetryTarget(lastAttemptText || inputText, resolveError, isNative),
    [lastAttemptText, inputText, resolveError, isNative]
  );

  const triggerResolve = useCallback(async (rawText: string) => {
    const trimmed = rawText.trim();
    if (!trimmed) return;
    setLastAttemptText(trimmed);
    setResolving(true);
    setResolveError(null);
    try {
      const media = await resolveMediaLink(trimmed);
      setResolvedMedia(media);
    } catch (err) {
      setResolveError(err instanceof Error ? err.message : "解析链接失败，请稍后重试");
    } finally {
      setResolving(false);
    }
  }, []);

  const handleLoginAndAutoRetry = async () => {
    if (!loginRetryTarget || loggingInAndRetrying || resolving) return;
    setLoggingInAndRetrying(true);
    try {
      const res = await loginCookieWeb(loginRetryTarget.target);
      if (res.saved) {
        const retryText = (lastAttemptText || inputText).trim();
        if (retryText) {
          await triggerResolve(retryText);
        }
      }
    } catch (err) {
      setResolveError(err instanceof Error ? err.message : "网页登录提取失败，请重试");
    } finally {
      setLoggingInAndRetrying(false);
    }
  };

  // Subscribe to task updates (both Web Serverless reactive stream and Android Native push callback)
  useEffect(() => {
    listDownloadTasks().then(setTasks).catch(() => undefined);

    const unsubWeb = subscribeWebTaskUpdates((nextList) => {
      setTasks(nextList);
    });

    window.__omniNativeTaskProgress = (taskJson: string) => {
      try {
        const updated = JSON.parse(taskJson) as TaskStatusResponse;
        setTasks((prev) => {
          const rest = prev.filter((t) => t.task_id !== updated.task_id);
          return [updated, ...rest].sort((a, b) => b.created_at - a.created_at);
        });
      } catch {
        // ignore malformed push
      }
    };

    window.__omniNativeIncomingShare = (sharedText: string) => {
      if (sharedText && sharedText.trim()) {
        setInputText(sharedText);
        void triggerResolve(sharedText);
      }
    };

    const incomingUrlShare = readAndClearIncomingQueryShare();
    if (incomingUrlShare) {
      setInputText(incomingUrlShare);
      void triggerResolve(incomingUrlShare);
    }

    return () => {
      unsubWeb();
    };
  }, [triggerResolve]);

  // Smart clipboard discovery on visibility return
  useEffect(() => {
    const inspectClipboard = async () => {
      try {
        let clip = "";
        if (isNative && window.OmniNative) {
          clip = window.OmniNative.readClipboardText() || "";
        } else if (navigator.clipboard && typeof navigator.clipboard.readText === "function") {
          clip = await navigator.clipboard.readText();
        }
        const urls = extractUrlsFromText(clip);
        if (urls.length > 0) {
          const first = urls[0];
          const lastSeen = sessionStorage.getItem(LAST_CLIPBOARD_KEY);
          if (first !== lastSeen) {
            setClipboardCandidate(first);
          }
        }
      } catch {
        // permission gated without user gesture
      }
    };

    const onVis = () => {
      if (document.visibilityState === "visible") {
        void inspectClipboard();
      }
    };

    document.addEventListener("visibilitychange", onVis);
    window.addEventListener("focus", onVis);
    return () => {
      document.removeEventListener("visibilitychange", onVis);
      window.removeEventListener("focus", onVis);
    };
  }, [isNative]);

  const handlePasteAndResolve = async () => {
    setResolveError(null);
    try {
      let text = "";
      if (isNative && window.OmniNative) {
        text = window.OmniNative.readClipboardText() || "";
      } else if (navigator.clipboard && typeof navigator.clipboard.readText === "function") {
        text = await navigator.clipboard.readText();
      } else {
        setResolveError("当前浏览器限制直接读取剪贴板，请长按输入框粘贴链接");
        return;
      }

      if (!text.trim()) {
        setResolveError("剪贴板为空，请先去复制视频、图文或文件链接");
        return;
      }
      setInputText(text);
      const urls = extractUrlsFromText(text);
      if (urls[0]) {
        sessionStorage.setItem(LAST_CLIPBOARD_KEY, urls[0]);
      }
      setClipboardCandidate(null);
      await triggerResolve(text);
    } catch {
      setResolveError("请允许读取剪贴板，或长按下方输入框直接粘贴链接");
    }
  };

  const handleConfirmTask = async (params: {
    target_format: TargetFormat;
    quality?: string | null;
    image_indices?: number[] | null;
  }) => {
    if (!resolvedMedia || submittingTask) return;
    setSubmittingTask(true);
    try {
      const created = await createDownloadTask({
        url: resolvedMedia.source_url,
        resolved: resolvedMedia,
        target_format: params.target_format,
        quality: params.quality,
        image_indices: params.image_indices,
      });
      setTasks((prev) => [created, ...prev.filter((t) => t.task_id !== created.task_id)]);
      setResolvedMedia(null);
    } catch (err) {
      setResolveError(err instanceof Error ? err.message : "创建下载任务失败");
    } finally {
      setSubmittingTask(false);
    }
  };

  const handleDeleteTask = async (taskId: string) => {
    setTasks((prev) => prev.filter((t) => t.task_id !== taskId));
    await deleteDownloadTask(taskId);
  };

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand-group">
          <span className="brand-mark">
            <IconDownload size={19} />
          </span>
          <h1 className="brand-title">万象下载</h1>
        </div>

        <div className="topbar-actions">
          <button
            type="button"
            className="icon-btn"
            aria-label="手机安装与独立引擎说明"
            onClick={() => setSettingsTab("install")}
          >
            <IconPhoneQr size={20} />
          </button>
          <button
            type="button"
            className="icon-btn"
            aria-label="引擎与平台设置"
            onClick={() => setSettingsTab(isNative ? "cookies" : "install")}
          >
            <IconSettings size={20} />
          </button>
        </div>
      </header>

      {showApkBar && !isNative && (
        <aside className="apk-install-bar" aria-label="Android 独立版安装包下载">
          <div className="apk-bar-copy">
            <strong>Android 独立软件 (.apk)</strong>
            <span>内置离线 yt-dlp + FFmpeg，免开电脑支持 1000+ 站点</span>
          </div>
          <div className="apk-bar-btns">
            <a className="btn btn-compact btn-primary" href={APK_RELEASE_URL}>
              下载 APK
            </a>
            <button
              type="button"
              className="icon-btn icon-btn-sm"
              aria-label="隐藏安装包提示"
              onClick={() => {
                localStorage.setItem(HIDE_APK_BANNER_KEY, "1");
                setShowApkBar(false);
              }}
            >
              <IconClose size={16} />
            </button>
          </div>
        </aside>
      )}

      {clipboardCandidate && (
        <button
          type="button"
          className="clipboard-banner"
          onClick={() => {
            sessionStorage.setItem(LAST_CLIPBOARD_KEY, clipboardCandidate);
            setInputText(clipboardCandidate);
            setClipboardCandidate(null);
            void triggerResolve(clipboardCandidate);
          }}
        >
          <span className="clipboard-banner-text">
            检测到新链接：{formatShortUrlLabel(clipboardCandidate)}
          </span>
          <span className="clipboard-banner-cta">选择格式</span>
        </button>
      )}

      <main className="composer-panel">
        <h2 className="composer-heading">提取视频、音乐、无损图片或文件</h2>

        <div className="composer-input-wrap">
          <textarea
            className="text-area"
            rows={3}
            placeholder="粘贴视频、图文或文件链接（支持整段分享口令）"
            value={inputText}
            onChange={(e) => {
              setInputText(e.target.value);
              if (resolveError) setResolveError(null);
            }}
          />
          {inputText && (
            <button
              type="button"
              className="clear-text-btn"
              onClick={() => {
                setInputText("");
                setResolveError(null);
              }}
            >
              清空
            </button>
          )}
        </div>

        {detectedUrls.length > 0 && (
          <div className="detected-links">
            <span className="detected-hint">点击识别到的链接立即选择 MP4 / MP3 / PNG：</span>
            <div className="chip-list">
              {detectedUrls.map((u) => (
                <button
                  key={u}
                  type="button"
                  className="link-chip"
                  disabled={resolving}
                  onClick={() => void triggerResolve(u)}
                >
                  <IconLink size={15} />
                  <span>{formatShortUrlLabel(u)}</span>
                </button>
              ))}
            </div>
          </div>
        )}

        {resolveError && (
          <div className="alert-banner alert-error alert-error-stack" role="alert">
            <span>{cleanAuthErrorDisplay(resolveError)}</span>
            {loginRetryTarget && (
              <button
                type="button"
                className="btn btn-primary btn-compact alert-retry-btn"
                disabled={loggingInAndRetrying || resolving}
                onClick={() => void handleLoginAndAutoRetry()}
              >
                <span>
                  {loggingInAndRetrying
                    ? `正在等待登录 ${loginRetryTarget.label}...`
                    : `去登录 ${loginRetryTarget.label} 并自动重试`}
                </span>
              </button>
            )}
          </div>
        )}

        <div className="composer-actions">
          <button
            type="button"
            className="btn btn-secondary"
            disabled={resolving}
            onClick={handlePasteAndResolve}
          >
            <IconClipboard size={19} />
            <span>粘贴并解析</span>
          </button>

          <button
            type="button"
            className="btn btn-primary"
            disabled={resolving || !inputText.trim()}
            onClick={() => void triggerResolve(inputText)}
          >
            <span>{resolving ? "正在解析..." : "立即解析"}</span>
          </button>
        </div>
      </main>

      <TaskList
        tasks={tasks}
        onReopenLink={(url) => void triggerResolve(url)}
        onDeleteTask={handleDeleteTask}
      />

      {resolvedMedia && (
        <FormatSheet
          media={resolvedMedia}
          busy={submittingTask}
          onClose={() => setResolvedMedia(null)}
          onConfirmTask={handleConfirmTask}
        />
      )}

      {settingsTab && (
        <SettingsDrawer
          initialTab={settingsTab}
          onClose={() => setSettingsTab(null)}
        />
      )}
    </div>
  );
}
