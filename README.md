# 万象下载 OmniDown v2.0（免开电脑独立运行版）

全平台手机端视频、音频、无损图片与文件下载软件。**无需开启任何电脑、无需自建或续费云服务器，手机 24 小时随时独立可用**。

支持在点击/分享/粘贴链接后立即弹出动态格式选择面板：
- **视频内容**：自由选择 **`MP4`**（支持画质选择，`1080P` 及以下优先手机相册原生兼容）或提取 **`MP3`**（`192kbps` 纯音频），并支持一键保存封面为 **`PNG`**；
- **图片 / 多图图集**（小红书、抖音图文、X/IG/Reddit 图片帖、任意图片直链）：自动校正旋转方向并无损转换为 **`PNG`**（多图支持勾选、一键存入系统相册或打包 `.zip`）；若图文帖带配乐（如抖音图文 BGM），同时显示 **`MP3`** 下载；
- **图文视频混排 / 实况图**：同一面板同时开放 **`MP4`**、**`MP3`** 与 **`PNG`**；
- **普通文件直链**（PDF、ZIP、APK、Office 文档等）：自动识别文件名与大小，原格式直接下载。

---

## 两种手机独立使用方式（电脑关闭照常运行）

### 1. Android 原生独立软件（强烈推荐 Android 手机安装）
- **安装包直链**：[点击下载 OmniDown-v2.0.0.apk](https://github.com/y98821866-hash/omnidown/releases/latest/download/OmniDown-v2.0.0.apk)
- **内置离线全能内核**：APK 内部直接集成了完整的 **`yt-dlp`（支持 YouTube、B站、抖音、小红书、TikTok、X/Twitter、Instagram、微博等 1000+ 站点）** + 原生 **`FFmpeg`** + 原生 **`ExifInterface` 无损 PNG 转换器**。
- **系统级直达弹窗**：
  - 在抖音、小红书、B站、YouTube 等任意 App 点系统 **「分享 → 万象下载」**，立即弹出 `MP4 / MP3 / PNG` 选择框；
  - 点击链接选择 **「用万象下载选择 MP4/MP3/PNG」** 打开，同样直接弹出格式选择框；
  - 下载完成的文件自动存入手机系统相册（`Movies/OmniDown`、`Pictures/OmniDown`）、音乐（`Music/OmniDown`）与下载（`Download/OmniDown`）目录，并支持在软件设置内一键**在线热更新 `yt-dlp` 解析规则**与管理本地沙箱 Cookie。

### 2. 24×365 永久在线手机网页版 PWA（iPhone / 免安装直接保存网址）
- **永久手机网址**：**https://y98821866-hash.github.io/omnidown/**
- 托管于 GitHub Pages 全球 CDN，永久免费、永不休眠、电脑关机随时秒开：
  - **iPhone / iPad**：用 Safari 打开上方网址 → 点击底部分享图标 → **「添加到主屏幕」**，即可作为全屏独立手机应用运行；
  - 内置纯浏览器无服务器解析引擎 + 手机浏览器本地 Canvas 无损 `PNG` 转码 + 本地 `AudioContext / LAME` `192kbps MP3` 音频编码 + 本地 `PKZIP` 图集打包。
