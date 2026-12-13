import React, { useEffect, useState } from "react";
import {
  clearCookieScope,
  getEngineInfo,
  listCookies,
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
  const [saving, setSaving] = useState(false);
  const [updatingEngine, setUpdatingEngine] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    getEngineInfo().then(setEngineInfo).catch(() => undefined);
    if (isNative) {
      listCookies().then(setCookies).catch(() => undefined);
    }
  }, [isNative]);

  const handleSaveCookie = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!cookieDraft.trim() || saving) return;
    setSaving(true);
    setNotice(null);
    try {
      const updated = await saveCookieScope(activeScope, cookieDraft.trim());
      setCookies(updated);
      setCookieDraft("");
      setNotice("Cookie 已保存至手机本地沙箱并即时生效");
    } catch (err) {
      setNotice(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  };

  const handleClearCookie = async (scope: string) => {
    setNotice(null);
    try {
      const updated = await clearCookieScope(scope);
      setCookies(updated);
      setNotice("已清除该平台 Cookie");
    } catch (err) {
      setNotice(err instanceof Error ? err.message : "清除失败");
    }
  };

  const handleUpdateYtdlp = async () => {
    if (updatingEngine) return;
    setUpdatingEngine(true);
    setNotice(null);
    try {
      const msg = await triggerNativeYtdlpUpdate();
      setNotice(msg);
      const refreshed = await getEngineInfo();
      setEngineInfo(refreshed);
    } catch (err) {
      setNotice(err instanceof Error ? err.message : "内核更新失败，请检查手机网络");
    } finally {
      setUpdatingEngine(false);
    }
  };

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
              onClick={() => setTab("install")}
            >
              离线引擎与热更新
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={tab === "cookies"}
              className={`tab-btn ${tab === "cookies" ? "is-active" : ""}`}
              onClick={() => setTab("cookies")}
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
                {notice && <p className="cookie-notice">{notice}</p>}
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
                    APK 内置完整离线 <code>yt-dlp + FFmpeg</code> 内核，彻底摆脱浏览器跨域限制，电脑关机时支持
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
              所有 Cookie 仅保存在你手机本地应用私有沙箱内，绝不上传任何第三方服务器。遇到需登录高清画质或风控时粘贴{" "}
              <code>k=v; ...</code> 或 Netscape <code>cookies.txt</code> 即可。
            </p>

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
                        <IconCheck size={14} /> 已配置
                      </span>
                    )}
                  </button>
                  {c.configured && (
                    <button
                      type="button"
                      className="text-link-btn danger-link"
                      onClick={() => void handleClearCookie(c.scope)}
                    >
                      清除
                    </button>
                  )}
                </div>
              ))}
            </div>

            <form className="cookie-form" onSubmit={handleSaveCookie}>
              <label className="section-label" htmlFor="cookie-textarea">
                更新「{cookies.find((c) => c.scope === activeScope)?.label || activeScope}」Cookie
              </label>
              <textarea
                id="cookie-textarea"
                className="text-area"
                rows={4}
                placeholder="粘贴 Cookie: SESSDATA=... 或完整 Netscape cookies.txt"
                value={cookieDraft}
                onChange={(e) => setCookieDraft(e.target.value)}
              />
              {notice && <p className="cookie-notice">{notice}</p>}
              <button
                type="submit"
                className="btn btn-primary btn-block"
                disabled={saving || !cookieDraft.trim()}
              >
                {saving ? "正在保存..." : "保存平台 Cookie"}
              </button>
            </form>
          </div>
        )}
      </div>
    </div>
  );
};
