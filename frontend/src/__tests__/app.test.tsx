import { render, screen, fireEvent, waitFor, act } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import App from "../App";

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
});
