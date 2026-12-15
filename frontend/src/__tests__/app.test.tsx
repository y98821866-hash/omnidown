import { render, screen, fireEvent, waitFor, act } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import App from "../App";
import type { CookieStatusItem } from "../types";

function createJsonResponse(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

describe("OmniDown Dual-Mode Standalone App (Serverless PWA + Android Native)", () => {
  beforeEach(() => {
    sessionStorage.clear();
    localStorage.clear();
    delete window.OmniNative;
    window.history.replaceState({}, "", "/omnidown/");
    vi.restoreAllMocks();
  });

  it("resolves X/Twitter video serverless in browser without any PC backend and shows MP4 + MP3 + Cover PNG", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("api.fxtwitter.com/status/188001")) {
        return createJsonResponse({
          tweet: {
            text: "星空延时摄影 4K",
            author: { name: "AstroLab" },
            media: {
              videos: [
                {
                  url: "https://video.twimg.com/ext_tw_video/188001/pu/vid/1080.mp4",
                  thumbnail_url: "https://pbs.twimg.com/media/cover.jpg",
                  duration: 42,
                  height: 1080,
                },
              ],
            },
          },
        });
      }
      return createJsonResponse({}, 404);
    });

    render(<App />);

    // Shows standalone Android APK banner when running in browser
    expect(screen.getByText(/Android 独立软件 \(\.apk\)/i)).toBeInTheDocument();

    const input = screen.getByPlaceholderText(/粘贴视频、图文或文件链接/i);
    fireEvent.change(input, { target: { value: "看这个 https://x.com/astrolab/status/188001！" } });

    const chip = await screen.findByRole("button", { name: /x\.com\/astrolab\/status\/188001/i });
    fireEvent.click(chip);

    expect(await screen.findByText("星空延时摄影 4K")).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: /MP4/i })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: /MP3/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /封面存为 PNG/i })).toBeInTheDocument();
  });

  it("instantly resolves direct image & document links offline in browser with PNG / Raw file options", async () => {
    render(<App />);
    const input = screen.getByPlaceholderText(/粘贴视频、图文或文件链接/i);

    // 1. Direct WebP image -> offers lossless PNG conversion
    fireEvent.change(input, { target: { value: "https://cdn.example.com/poster.webp" } });
    fireEvent.click(screen.getByRole("button", { name: /立即解析/i }));

    expect(await screen.findByText("poster")).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: /PNG/i })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /关闭格式面板/i }));

    // 2. Direct PDF file -> offers raw file download without double extension
    fireEvent.change(input, { target: { value: "https://cdn.example.com/handbook.pdf" } });
    fireEvent.click(screen.getByRole("button", { name: /立即解析/i }));

    expect(await screen.findByText("handbook")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /下载原文件 \(handbook\.pdf\)/i })).toBeInTheDocument();
  });

  it("bridges seamlessly to Android Native offline yt-dlp + FFmpeg engine and handles system Share Intent", async () => {
    window.OmniNative = {
      getEngineInfoJson: () => JSON.stringify({ ytdlp_version: "2026.12" }),
      resolveAsync: (callId: string, rawText: string) => {
        setTimeout(() => {
          window.__omniNativeCallback?.(
            callId,
            true,
            JSON.stringify({
              source_url: rawText,
              resolved_url: "https://www.iesdouyin.com/share/note/99",
              platform: "douyin",
              primary_kind: "image_set",
              title: "原生引擎抖音图文",
              capabilities: {
                can_mp4: false,
                can_mp3: true,
                can_png: true,
                can_cover_png: false,
                can_raw_file: false,
              },
              qualities: [],
              images: [
                { index: 0, url: "https://p3.douyinpic.com/1.webp" },
                { index: 1, url: "https://p3.douyinpic.com/2.webp" },
              ],
              audio_url: "https://sf3.douyinstatic.com/bgm.mp3",
            })
          );
        }, 10);
      },
      startTaskAsync: (callId: string) => {
        window.__omniNativeCallback?.(
          callId,
          true,
          JSON.stringify({
            task_id: "nat_1",
            source_url: "https://v.douyin.com/native/",
            title: "原生引擎抖音图文",
            platform: "douyin",
            target_format: "png_zip",
            status: "completed",
            progress: 100,
            stage_text: "已存入系统下载",
            saved_path: "Download/OmniDown",
            created_at: 1000,
          })
        );
      },
      listTasksJson: () => "[]",
      deleteTask: () => undefined,
      openTaskFile: vi.fn(),
      shareTaskFile: vi.fn(),
      listCookiesJson: () => JSON.stringify([{ scope: "douyin", label: "抖音", configured: false }]),
      saveCookie: () => JSON.stringify([{ scope: "douyin", label: "抖音", configured: true }]),
      clearCookie: () => "[]",
      loginCookieWebAsync: (callId: string) => {
        window.__omniNativeCallback?.(
          callId,
          true,
          JSON.stringify({ saved: false, scope: "douyin", label: "抖音", cookie_count: 0, cookies: [], message: "已取消" })
        );
      },
      updateYtdlpAsync: (callId: string) => {
        window.__omniNativeCallback?.(callId, true, JSON.stringify({ message: "已是最新内核" }));
      },
      readClipboardText: () => "",
    };

    render(<App />);

    // APK banner must be hidden inside the native Android app
    expect(screen.queryByText(/Android 独立软件 \(\.apk\)/i)).not.toBeInTheDocument();

    // Simulate Android system Share menu (`ACTION_SEND`) pushing a link into the app
    act(() => {
      window.__omniNativeIncomingShare?.("7.12 复制打开抖音 https://v.douyin.com/native/");
    });

    await waitFor(() => {
      expect(screen.getByText("原生引擎抖音图文")).toBeInTheDocument();
    });
    expect(screen.getByRole("radio", { name: /PNG/i })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: /MP3/i })).toBeInTheDocument();
    expect(screen.getByText(/已选 2 \/ 2 张/)).toBeInTheDocument();

    // Clicking primary "保存 PNG (2张)" inside native Android MUST route to OmniNative.startTaskAsync with target_format="png"
    const startSpy = vi.spyOn(window.OmniNative!, "startTaskAsync");
    fireEvent.click(screen.getByRole("button", { name: /保存 PNG \(2张\)/i }));
    await waitFor(() => {
      expect(startSpy).toHaveBeenCalledTimes(1);
    });
    const sentPayload = JSON.parse(startSpy.mock.calls[0][1]);
    expect(sentPayload.target_format).toBe("png");
    expect(sentPayload.image_indices).toEqual([0, 1]);
    expect(await screen.findByText("打开文件")).toBeInTheDocument();
  });

  it("supports one-tap built-in WebView cookie login for preset platforms (including TikTok), custom websites, and full logout clear", async () => {
    let currentCookies: CookieStatusItem[] = [
      { scope: "bilibili", label: "哔哩哔哩 (B站)", configured: false, can_web_login: true },
      { scope: "tiktok", label: "TikTok", configured: false, can_web_login: true },
      { scope: "global", label: "全局受信任平台备用", configured: false, can_web_login: false },
    ];

    const loginSpy = vi.fn((callId: string, target: string) => {
      if (target === "tiktok") {
        currentCookies = currentCookies.map((c) =>
          c.scope === "tiktok" ? { ...c, configured: true } : c
        );
        window.__omniNativeCallback?.(
          callId,
          true,
          JSON.stringify({
            saved: true,
            scope: "tiktok",
            label: "TikTok",
            cookie_count: 6,
            cookies: currentCookies,
            message: "已自动提取并保存 TikTok 登录态",
          })
        );
        return;
      }
      if (target === "nicovideo.jp") {
        currentCookies = [
          ...currentCookies,
          {
            scope: "site:nicovideo.jp",
            label: "nicovideo.jp",
            configured: true,
            can_web_login: true,
            is_custom: true,
          },
        ];
        window.__omniNativeCallback?.(
          callId,
          true,
          JSON.stringify({
            saved: true,
            scope: "site:nicovideo.jp",
            label: "nicovideo.jp",
            cookie_count: 4,
            cookies: currentCookies,
            message: "已自动提取并保存 nicovideo.jp 登录态",
          })
        );
      }
    });

    const clearSpy = vi.fn((scope: string) => {
      currentCookies = currentCookies
        .filter((c) => !(c.scope === scope && scope.startsWith("site:")))
        .map((c) => (c.scope === scope ? { ...c, configured: false } : c));
      return JSON.stringify(currentCookies);
    });

    window.OmniNative = {
      getEngineInfoJson: () => JSON.stringify({ ytdlp_version: "2026.12" }),
      resolveAsync: () => undefined,
      startTaskAsync: () => undefined,
      listTasksJson: () => "[]",
      deleteTask: () => undefined,
      openTaskFile: () => undefined,
      shareTaskFile: () => undefined,
      listCookiesJson: () => JSON.stringify(currentCookies),
      saveCookie: () => JSON.stringify(currentCookies),
      clearCookie: clearSpy,
      loginCookieWebAsync: loginSpy,
      updateYtdlpAsync: () => undefined,
      readClipboardText: () => "",
    };

    render(<App />);
    fireEvent.click(screen.getByRole("button", { name: "引擎与平台设置" }));

    expect(await screen.findByText("TikTok")).toBeInTheDocument();

    // Tap one-click web login for TikTok
    const tiktokLoginBtn = screen.getByRole("button", { name: "网页登录 TikTok" });
    fireEvent.click(tiktokLoginBtn);

    await waitFor(() => {
      expect(loginSpy).toHaveBeenCalledWith(expect.any(String), "tiktok");
    });
    expect(await screen.findByText(/已自动提取并保存 TikTok 登录态/)).toBeInTheDocument();

    // Custom arbitrary website login
    const customInput = screen.getByPlaceholderText(/输入任意需登录的网站/i);
    fireEvent.change(customInput, { target: { value: "nicovideo.jp" } });
    fireEvent.click(screen.getByRole("button", { name: /打开网页登录/i }));

    await waitFor(() => {
      expect(loginSpy).toHaveBeenCalledWith(expect.any(String), "nicovideo.jp");
    });
    expect(await screen.findByText("自定义 · nicovideo.jp")).toBeInTheDocument();

    // Clear & logout custom site
    fireEvent.click(screen.getByRole("button", { name: "退出并清除 nicovideo.jp" }));
    await waitFor(() => {
      expect(clearSpy).toHaveBeenCalledWith("site:nicovideo.jp");
    });
    expect(await screen.findByText(/已清除 nicovideo\.jp Cookie/)).toBeInTheDocument();
  });

  it("offers one-tap login-and-auto-retry directly inside restricted link error banner and opens format picker upon return", async () => {
    let loggedInBili = false;
    const resolveSpy = vi.fn((callId: string, rawText: string) => {
      if (!loggedInBili) {
        window.__omniNativeCallback?.(
          callId,
          false,
          "该平台（bilibili）触发了登录或访问限制，请先登录该平台后重试。"
        );
        return;
      }
      window.__omniNativeCallback?.(
        callId,
        true,
        JSON.stringify({
          source_url: rawText,
          resolved_url: "https://www.bilibili.com/video/BV1vip",
          platform: "bilibili",
          primary_kind: "video",
          title: "4K 大会员高码率纪录片",
          capabilities: {
            can_mp4: true,
            can_mp3: true,
            can_png: false,
            can_cover_png: true,
            can_raw_file: false,
          },
          qualities: [
            {
              id: "120",
              label: "4K 超清",
              height: 2160,
              album_compatible: true,
              recommended: true,
            },
          ],
          images: [],
        })
      );
    });

    const loginSpy = vi.fn((callId: string, target: string) => {
      loggedInBili = true;
      window.__omniNativeCallback?.(
        callId,
        true,
        JSON.stringify({
          saved: true,
          scope: target,
          label: "哔哩哔哩 (B站)",
          cookie_count: 9,
          cookies: [{ scope: "bilibili", label: "哔哩哔哩 (B站)", configured: true }],
          message: "已自动提取并保存 哔哩哔哩 (B站) 登录态",
        })
      );
    });

    window.OmniNative = {
      getEngineInfoJson: () => JSON.stringify({ ytdlp_version: "2026.12" }),
      resolveAsync: resolveSpy,
      startTaskAsync: () => undefined,
      listTasksJson: () => "[]",
      deleteTask: () => undefined,
      openTaskFile: () => undefined,
      shareTaskFile: () => undefined,
      listCookiesJson: () => "[]",
      saveCookie: () => "[]",
      clearCookie: () => "[]",
      loginCookieWebAsync: loginSpy,
      updateYtdlpAsync: () => undefined,
      readClipboardText: () => "",
    };

    render(<App />);
    const input = screen.getByPlaceholderText(/粘贴视频、图文或文件链接/i);
    fireEvent.change(input, { target: { value: "https://www.bilibili.com/video/BV1vip" } });
    fireEvent.click(screen.getByRole("button", { name: /立即解析/i }));

    const retryLoginBtn = await screen.findByRole("button", {
      name: /去登录 哔哩哔哩 \(B站\) 并自动重试/i,
    });
    fireEvent.click(retryLoginBtn);

    await waitFor(() => {
      expect(loginSpy).toHaveBeenCalledWith(expect.any(String), "bilibili");
    });

    // Must automatically re-run resolve and pop open FormatSheet with MP4 & MP3!
    expect(await screen.findByText("4K 大会员高码率纪录片")).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: /MP4/i })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: /MP3/i })).toBeInTheDocument();
    expect(resolveSpy).toHaveBeenCalledTimes(2);
  });

  it("prioritizes backend-expanded platform over shortener host in login-retry banner and surfaces Chinese errors on async manual cookie save", async () => {
    const loginSpy = vi.fn((callId: string, target: string) => {
      window.__omniNativeCallback?.(
        callId,
        true,
        JSON.stringify({
          saved: false,
          scope: target,
          label: "哔哩哔哩 (B站)",
          cookie_count: 0,
          cookies: [],
          message: "已取消",
        })
      );
    });

    const saveCookieAsyncSpy = vi.fn((callId: string) => {
      window.__omniNativeCallback?.(
        callId,
        false,
        "Cookie 格式无效，请粘贴 k=v; ... 或 Netscape cookies.txt"
      );
    });

    window.OmniNative = {
      getEngineInfoJson: () => JSON.stringify({ ytdlp_version: "2026.12" }),
      resolveAsync: (callId: string) => {
        // Input was a third-party short link t.cn, which native 302-expanded to bilibili
        window.__omniNativeCallback?.(
          callId,
          false,
          "该平台（哔哩哔哩 (B站) [bilibili]）触发了登录或访问限制，请直接点击下方一键登录并自动重试。"
        );
      },
      startTaskAsync: () => undefined,
      listTasksJson: () => "[]",
      deleteTask: () => undefined,
      openTaskFile: () => undefined,
      shareTaskFile: () => undefined,
      listCookiesJson: () =>
        JSON.stringify([
          { scope: "bilibili", label: "哔哩哔哩 (B站)", configured: false, can_web_login: true },
        ]),
      saveCookie: () => "[]",
      saveCookieAsync: saveCookieAsyncSpy,
      clearCookie: () => "[]",
      loginCookieWebAsync: loginSpy,
      updateYtdlpAsync: () => undefined,
      readClipboardText: () => "",
    } as unknown as typeof window.OmniNative;

    render(<App />);
    const input = screen.getByPlaceholderText(/粘贴视频、图文或文件链接/i);
    fireEvent.change(input, { target: { value: "https://t.cn/A6shortBili" } });
    fireEvent.click(screen.getByRole("button", { name: /立即解析/i }));

    // Must target "bilibili" (from expanded backend error), NOT "https://t.cn/A6shortBili"!
    const retryBtn = await screen.findByRole("button", {
      name: /去登录 哔哩哔哩 \(B站\) 并自动重试/i,
    });
    fireEvent.click(retryBtn);
    await waitFor(() => {
      expect(loginSpy).toHaveBeenCalledWith(expect.any(String), "bilibili");
    });

    // Open settings -> expand manual paste -> verify async Chinese error message passes through cleanly
    fireEvent.click(screen.getByRole("button", { name: "引擎与平台设置" }));
    fireEvent.click(await screen.findByRole("button", { name: /高级备用：手动粘贴/i }));
    const manualArea = screen.getByPlaceholderText(/粘贴 Cookie:/i);
    fireEvent.change(manualArea, { target: { value: "invalid_garbage_without_equals" } });
    fireEvent.click(screen.getByRole("button", { name: /手动保存平台 Cookie/i }));

    expect(
      await screen.findByText(/Cookie 格式无效，请粘贴 k=v; \.\.\. 或 Netscape cookies\.txt/)
    ).toBeInTheDocument();
    expect(saveCookieAsyncSpy).toHaveBeenCalledTimes(1);
  });
});
