import React, { useEffect, useState } from "react";
import {
  clearCookieScope,
  getEngineInfo,
  listCookies,
  loginCookieWeb,
  saveCookieScope,
  triggerNativeYtdlpUpdate,
} from "../api";
import { isNativeAndroidApp } from "../engine/nativeBridge";
import { APK_RELEASE_URL } from "../engine/serverlessResolver";
import type { CookieStatusItem, EngineInfoResponse } from "../types";
import { IconCheck, IconClose, IconDownload } from "./Icons";

interface SettingsDrawerProps {
  initialTab?: "install" | "cookies";
  onClose: () => void;
}

export const SettingsDrawer: React.FC<SettingsDrawerProps> = ({
  initialTab = "install",
  onClose,
}) => {
  const isNative = isNativeAndroidApp();
  const [tab, setTab] = useState<"install" | "cookies">(initialTab);
  const [engineInfo, setEngineInfo] = useState<EngineInfoResponse | null>(null);
  const [cookies, setCookies] = useState<CookieStatusItem[]>([]);
  const [activeScope, setActiveScope] = useState<string>("douyin");
  const [cookieDraft, setCookieDraft] = useState<string>("");
  const [customSiteInput, setCustomSiteInput] = useState<string>("");
  const [loginBusyTarget, setLoginBusyTarget] = useState<string | null>(null);
  const [showManual, setShowManual] = useState<boolean>(false);
  const [saving, setSaving] = useState(false);
  const [updatingEngine, setUpdatingEngine] = useState(false);
  const [notice, setNotice] = useState<{ text: string; isError?: boolean } | null>(null);

  useEffect(() => {
    getEngineInfo().then(setEngineInfo).catch(() => undefined);
    if (isNative) {
      listCookies().then(setCookies).catch(() => undefined);
    }
  }, [isNative]);

  const handleWebLogin = async (targetScopeOrUrl: string) => {
    const cleaned = targetScopeOrUrl.trim();
    if (!cleaned || loginBusyTarget) return;
    setLoginBusyTarget(cleaned);
    setNotice(null);
    try {
      const res = await loginCookieWeb(cleaned);
      if (Array.isArray(res.cookies) && res.cookies.length > 0) {
        setCookies(res.cookies);
      } else {
        const refreshed = await listCookies();
        setCookies(refreshed);
      }
      if (res.saved) {
        setNotice({ text: res.message || `已自动提取并保存 ${res.label} 登录态` });
        if (cleaned === customSiteInput.trim()) {
          setCustomSiteInput("");
        }
      }
    } catch (err) {
      setNotice({
        text: err instanceof Error ? err.message : "网页登录提取失败",
        isError: true,
      });
    } finally {
      setLoginBusyTarget(null);
    }
  };

  const handleCustomSiteSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!customSiteInput.trim()) return;
    await handleWebLogin(customSiteInput.trim());
  };

  const handleSaveCookie = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!cookieDraft.trim() || saving) return;
    setSaving(true);
    setNotice(null);
    try {
      const updated = await saveCookieScope(activeScope, cookieDraft.trim());
      setCookies(updated);
      setCookieDraft("");
      setNotice({ text: "Cookie 已保存至手机本地沙箱并即时生效" });
    } catch (err) {
      setNotice({
        text: err instanceof Error ? err.message : "保存失败",
        isError: true,
      });
    } finally {
      setSaving(false);
    }
  };

  const handleClearCookie = async (scope: string, label?: string) => {
    setNotice(null);
    try {
      const updated = await clearCookieScope(scope);
      setCookies(updated);
      setNotice({
        text: `已清除${label ? ` ${label}` : "该平台"} Cookie 并退出内置网页登录态`,
      });
    } catch (err) {
      setNotice({
        text: err instanceof Error ? err.message : "清除失败",
        isError: true,
      });
    }
  };

  const handleUpdateYtdlp = async () => {
    if (updatingEngine) return;
    setUpdatingEngine(true);
    setNotice(null);
    try {
      const msg = await triggerNativeYtdlpUpdate();
      setNotice({ text: msg });
      const refreshed = await getEngineInfo();
      setEngineInfo(refreshed);
    } catch (err) {
      setNotice({
        text: err instanceof Error ? err.message : "内核更新失败，请检查手机网络",
        isError: true,
      });
    } finally {
      setUpdatingEngine(false);
    }
  };

  const webLoginItems = cookies.filter((c) => c.can_web_login !== false && c.scope !== "global");

  return (
    <div className="sheet-backdrop" onClick={onClose} role="presentation">
      <div
        className="bottom-sheet settings-sheet"
        role="dialog"
        aria-modal="true"
        aria-labelledby="settings-sheet-title"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="sheet-handle" aria-hidden="true" />

        <div className="settings-top-row">
          <h2 id="settings-sheet-title" className="settings-title">
            独立运行与手机安装设置
          </h2>
          <button type="button" className="icon-btn" aria-label="关闭设置" onClick={onClose}>
            <IconClose size={20} />
          </button>
        </div>

        {isNative && (
          <div className="tab-strip" role="tablist">
            <button
              type="button"
              role="tab"
              aria-selected={tab === "install"}
              className={`tab-btn ${tab === "install" ? "is-active" : ""}`}
              onClick={() => {
                setNotice(null);
                setTab("install");
              }}
            >
              离线引擎与热更新
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={tab === "cookies"}
              className={`tab-btn ${tab === "cookies" ? "is-active" : ""}`}
              onClick={() => {
                setNotice(null);
                setTab("cookies");
              }}
            >
              平台 Cookie 登录态
            </button>
          </div>
        )}

        {(tab === "install" || !isNative) && (
          <div className="settings-body">
            <div className="guide-block">
              <h3>当前运行模式</h3>
              <p>
                {engineInfo?.engine_label || "免开电脑独立运行模式"}
                {engineInfo?.ytdlp_version ? ` · yt-dlp ${engineInfo.ytdlp_version}` : ""}
              </p>
            </div>

            {isNative ? (
              <>
                <div className="guide-block">
                  <h3>系统级分享与链接点击直达</h3>
                  <p>
                    已激活原生 Android 集成：在抖音、小红书、B站、YouTube 等任意软件点击「分享 →
                    万象下载」，或点击链接选择「万象下载」打开，即刻直接弹出 MP4 / MP3 / PNG
                    选择框；下载文件自动存入手机相册与下载目录。
                  </p>
                </div>
                {notice && (
                  <p className={`cookie-notice ${notice.isError ? "is-error" : ""}`}>
                    {notice.text}
                  </p>
                )}
                <button
                  type="button"
                  className="btn btn-primary btn-block"
                  disabled={updatingEngine}
                  onClick={handleUpdateYtdlp}
                >
                  <span>
                    {updatingEngine
                      ? "正在检查并热更新 yt-dlp 内核..."
                      : "在线热更新 yt-dlp 解析规则"}
                  </span>
                </button>
              </>
            ) : (
              <>
                <div className="apk-promo-box">
                  <h3>Android 手机推荐安装独立版 APK</h3>
                  <p>
                    APK 内置完整离线 <code>yt-dlp + FFmpeg</code> 内核与手机一键网页登录提取
                    Cookie，彻底摆脱浏览器跨域限制，电脑关机时支持
                    YouTube、B站、抖音、小红书、TikTok、X、IG 等 1000+ 站点及系统分享菜单一键唤起。
                  </p>
                  <a
                    className="btn btn-primary btn-block"
                    href={engineInfo?.apk_download_url || APK_RELEASE_URL}
                  >
                    <IconDownload size={19} />
                    <span>下载 Android 独立安装包 (.apk)</span>
                  </a>
                </div>

                <div className="guide-block">
                  <h3>iPhone / 网页直接添加到主屏幕（免开电脑 24 小时可用）</h3>
                  <p>
                    当前 GitHub Pages 网址永久在线，无需开启任何电脑。iPhone 用 Safari 打开点底部分享
                    →「添加到主屏幕」，Android 用 Chrome 打开点右上角菜单 →「添加到主屏幕」，即可直接在手机本地转换无损
                    PNG、提取 192kbps MP3 与下载 MP4 视频。
                  </p>
                </div>
              </>
            )}
          </div>
        )}

        {isNative && tab === "cookies" && (
          <div className="settings-body">
            <p className="settings-note">
              无需电脑或手抠文本：点击平台即可在隔离网页中直接登录，App
              自动提取完整登录态保存在你手机本地私有沙箱内，绝不上传任何第三方服务器。
            </p>

            {notice && (
              <p className={`cookie-notice ${notice.isError ? "is-error" : ""}`}>{notice.text}</p>
            )}

            <div className="cookie-login-list">
              {webLoginItems.map((c) => {
                const busy = loginBusyTarget === c.scope;
                return (
                  <div key={c.scope} className="cookie-login-card">
                    <div className="cookie-login-info">
                      <span className="cookie-login-name">
                        {c.is_custom ? `自定义 · ${c.label}` : c.label}
                      </span>
                      <span className="cookie-login-state">
                        {c.configured ? (
                          <span className="cookie-ok">
                            <IconCheck size={14} /> 已登录就绪
                          </span>
                        ) : (
                          "未登录（仅公开画质）"
                        )}
                      </span>
                    </div>

                    <div className="cookie-login-actions">
                      <button
                        type="button"
                        aria-label={`网页登录 ${c.label}`}
                        className={`btn btn-compact ${c.configured ? "btn-secondary" : "btn-primary"}`}
                        disabled={Boolean(loginBusyTarget)}
                        onClick={() => void handleWebLogin(c.scope)}
                      >
                        <span>
                          {busy ? "登录中..." : c.configured ? "重新登录" : "去网页登录"}
                        </span>
                      </button>

                      {c.configured && (
                        <button
                          type="button"
                          aria-label={`退出并清除 ${c.label}`}
                          className="text-link-btn danger-link"
                          disabled={Boolean(loginBusyTarget)}
                          onClick={() => void handleClearCookie(c.scope, c.label)}
                        >
                          退出并清除
                        </button>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>

            <form className="custom-login-box" onSubmit={handleCustomSiteSubmit}>
              <label className="section-label" htmlFor="custom-site-input">
                自定义任意网站一键登录（支持 1000+ 站点）
              </label>
              <div className="custom-login-form">
                <input
                  id="custom-site-input"
                  type="text"
                  className="text-field"
                  placeholder="输入任意需登录的网站，如 nicovideo.jp 或完整链接"
                  value={customSiteInput}
                  onChange={(e) => setCustomSiteInput(e.target.value)}
                />
                <button
                  type="submit"
                  className="btn btn-secondary btn-compact"
                  disabled={Boolean(loginBusyTarget) || !customSiteInput.trim()}
                >
                  <span>打开网页登录</span>
                </button>
              </div>
            </form>

            <div className="manual-cookie-details">
              <button
                type="button"
                className="manual-cookie-toggle"
                aria-expanded={showManual}
                onClick={() => setShowManual((v) => !v)}
              >
                <span>高级备用：手动粘贴 cookies.txt 或 Cookie 字符串</span>
                <span>{showManual ? "收起" : "展开"}</span>
              </button>
              {showManual && (
                <div className="manual-cookie-inner">
                  <div className="cookie-status-list">
                    {cookies.map((c) => (
                      <div key={c.scope} className="cookie-row">
                        <button
                          type="button"
                          className={`cookie-scope-pill ${activeScope === c.scope ? "is-selected" : ""}`}
                          onClick={() => setActiveScope(c.scope)}
                        >
                          <span>{c.label}</span>
                          {c.configured && (
                            <span className="cookie-ok">
                              <IconCheck size={14} />
                            </span>
                          )}
                        </button>
                      </div>
                    ))}
                  </div>

                  <form className="cookie-form" onSubmit={handleSaveCookie}>
                    <label className="section-label" htmlFor="cookie-textarea">
                      手动写入「
                      {cookies.find((c) => c.scope === activeScope)?.label || activeScope}
                      」Cookie
                    </label>
                    <textarea
                      id="cookie-textarea"
                      className="text-area"
                      rows={3}
                      placeholder="粘贴 Cookie: SESSDATA=... 或完整 Netscape cookies.txt"
                      value={cookieDraft}
                      onChange={(e) => setCookieDraft(e.target.value)}
                    />
                    <button
                      type="submit"
                      className="btn btn-secondary btn-block"
                      disabled={saving || !cookieDraft.trim()}
                    >
                      {saving ? "正在保存..." : "手动保存平台 Cookie"}
                    </button>
                  </form>
                </div>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
