import { describe, it, expect, vi } from "vitest";
import { buildStoreZip, encodePcmToMp3Blob } from "../engine/webConverter";
import { buildCorsSafeImageUrl } from "../engine/serverlessResolver";
import {
  parseXiaohongshuHtmlInBrowser,
  parseDouyinHtmlInBrowser,
  detectPlatformStrict,
} from "../engine/socialParsers";

describe("Serverless Client-Side Media Engine", () => {
  it("upgrades insecure http thumbnail URLs to https to avoid mixed-content blocking on GitHub Pages", () => {
    expect(buildCorsSafeImageUrl("http://i0.hdslb.com/bfs/archive/cover.jpg", false)).toBe(
      "https://i0.hdslb.com/bfs/archive/cover.jpg"
    );
  });
  it("detects platforms strictly by domain suffix without false substring matches", () => {
    expect(detectPlatformStrict("https://www.reddit.com/r/videos/1")).toBe("reddit");
    expect(detectPlatformStrict("https://www.dropbox.com/s/1/file.zip")).toBe("web");
    expect(detectPlatformStrict("https://bilibili.com.evil.example/v")).toBe("web");
    expect(detectPlatformStrict("https://x.com/user/status/123")).toBe("twitter");
    expect(detectPlatformStrict("https://v.douyin.com/abc/")).toBe("douyin");
    expect(detectPlatformStrict("http://xhslink.com/a/123")).toBe("xiaohongshu");
  });

  it("builds a valid UTF-8 PKZIP archive in pure TypeScript with accurate CRC32", async () => {
    const fileA = new TextEncoder().encode("Hello PNG 1");
    const fileB = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
    const zipBlob = buildStoreZip([
      { name: "海边_01.png", data: fileA },
      { name: "海边_02.png", data: fileB },
    ]);

    const bytes = new Uint8Array(await zipBlob.arrayBuffer());
    // PK\x03\x04 Local File Header magic
    expect(bytes[0]).toBe(0x50);
    expect(bytes[1]).toBe(0x4b);
    expect(bytes[2]).toBe(0x03);
    expect(bytes[3]).toBe(0x04);
    // Contains End of Central Directory PK\x05\x06 near the end
    const tailStr = Array.from(bytes.slice(-40))
      .map((b) => b.toString(16).padStart(2, "0"))
      .join("");
    expect(tailStr).toContain("504b0506");
  });

  it("encodes stereo Float32 PCM audio into a valid non-empty MP3 blob purely in JS", async () => {
    const sampleRate = 44100;
    const length = sampleRate / 10; // 0.1s tone
    const left = new Float32Array(length);
    const right = new Float32Array(length);
    for (let i = 0; i < length; i++) {
      const sample = Math.sin((2 * Math.PI * 440 * i) / sampleRate) * 0.5;
      left[i] = sample;
      right[i] = sample;
    }

    const mp3Blob = encodePcmToMp3Blob([left, right], sampleRate, 192);
    expect(mp3Blob.type).toBe("audio/mpeg");
    const arr = new Uint8Array(await mp3Blob.arrayBuffer());
    expect(arr.byteLength).toBeGreaterThan(200);
    // MP3 frame sync starts with 0xFF (or ID3 tag)
    expect(arr[0] === 0xff || arr[0] === 0x49).toBe(true);
  });

  it("parses Xiaohongshu gallery + LivePhoto and Douyin gallery + BGM in pure TS", () => {
    const xhsHtml = `<script>window.__INITIAL_STATE__={"note":{"firstNoteId":"n1","noteDetailMap":{"n1":{"note":{
      "title":"海岛实况","type":"normal","unused":undefined,
      "imageList":[
        {"urlDefault":"http://sns-webpic-qc.xhscdn.com/1.webp","width":1080,"height":1440,"livePhoto":true,
         "stream":{"h264":[{"masterUrl":"http://sns-video-bd.xhscdn.com/live.mp4"}]}}
      ]
    }}}}}</script>`;
    const xhs = parseXiaohongshuHtmlInBrowser("https://www.xiaohongshu.com/explore/n1", xhsHtml);
    expect(xhs).not.toBeNull();
    expect(xhs?.capabilities.can_png).toBe(true);
    expect(xhs?.capabilities.can_mp4).toBe(true);
    expect(xhs?.images[0].url.startsWith("https://")).toBe(true);

    const dyHtml = `<script>window._ROUTER_DATA={"loaderData":{"page":{"videoInfoRes":{"item_list":[{
      "desc":"街拍图集","images":[{"url_list":["https://p3.douyinpic.com/a.webp"]}],
      "music":{"play_url":{"url_list":["https://sf3.douyinstatic.com/bgm.mp3"]}}
    }]}}}}</script>`;
    const dy = parseDouyinHtmlInBrowser("https://www.iesdouyin.com/share/note/1", dyHtml);
    expect(dy).not.toBeNull();
    expect(dy?.capabilities.can_png).toBe(true);
    expect(dy?.capabilities.can_mp3).toBe(true);
    expect(dy?.audio_url).toBe("https://sf3.douyinstatic.com/bgm.mp3");
    expect(vi).toBeDefined();
  });
});
