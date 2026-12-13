import React, { useEffect, useMemo, useState } from "react";
import { buildProxyImageUrl, convertSingleImageToPngBlob } from "../api";
import { isNativeAndroidApp } from "../engine/nativeBridge";
import type { ImageItem, ResolvedMedia, TargetFormat } from "../types";
import { formatBytes, formatDuration, PLATFORM_NAMES } from "../utils/links";
import {
  IconAudio,
  IconCheck,
  IconClose,
  IconDownload,
  IconFile,
  IconImage,
  IconShare,
  IconVideo,
} from "./Icons";

type PrimaryChoice = "mp4" | "mp3" | "png" | "raw";

interface FormatSheetProps {
  media: ResolvedMedia;
  busy: boolean;
  onClose: () => void;
  onConfirmTask: (params: {
    target_format: TargetFormat;
    quality?: string | null;
    image_indices?: number[] | null;
  }) => Promise<void>;
}

async function convertImagesConcurrently(
  items: ImageItem[],
  media: ResolvedMedia,
  concurrency = 3
): Promise<File[]> {
  const results = new Array<File>(items.length);
  let cursor = 0;

  async function worker() {
    while (cursor < items.length) {
      const idx = cursor++;
      const item = items[idx];
      const blob = await convertSingleImageToPngBlob({
        url: item.url,
        referer: item.referer || media.referer,
        filename: `${media.title}_${item.index + 1}`,
      });
      results[idx] = new File(
        [blob],
        `${media.title.slice(0, 32)}_${item.index + 1}.png`,
        { type: "image/png" }
      );
    }
  }

  const workers = Array.from({ length: Math.min(concurrency, items.length) }, () => worker());
  await Promise.all(workers);
  return results;
}

export const FormatSheet: React.FC<FormatSheetProps> = ({
  media,
  busy,
  onClose,
  onConfirmTask,
}) => {
  const availableChoices = useMemo<PrimaryChoice[]>(() => {
    const list: PrimaryChoice[] = [];
    if (media.capabilities.can_mp4) list.push("mp4");
    if (media.capabilities.can_mp3) list.push("mp3");
    if (media.capabilities.can_png) list.push("png");
    if (media.primary_kind === "file" && media.capabilities.can_raw_file) {
      list.push("raw");
    }
    return list;
  }, [media]);

  const defaultChoice = useMemo<PrimaryChoice>(() => {
    if (media.primary_kind === "image" || media.primary_kind === "image_set") {
      if (media.capabilities.can_png) return "png";
    }
    if (media.primary_kind === "audio" && media.capabilities.can_mp3) {
      return "mp3";
    }
    if (media.primary_kind === "file") {
      return "raw";
    }
    if (media.capabilities.can_mp4) return "mp4";
    return availableChoices[0] || "raw";
  }, [media, availableChoices]);

  const [choice, setChoice] = useState<PrimaryChoice>(defaultChoice);
  const [selectedQuality, setSelectedQuality] = useState<string>(() => {
    const rec = media.qualities.find((q) => q.recommended) || media.qualities[0];
    return rec ? rec.id : "best";
  });
  const [selectedIndices, setSelectedIndices] = useState<number[]>(() =>
    media.images.map((img) => img.index)
  );
  const [directSaving, setDirectSaving] = useState(false);
  const [readyShareFiles, setReadyShareFiles] = useState<File[] | null>(null);
  const [sheetError, setSheetError] = useState<string | null>(null);

  useEffect(() => {
    setChoice(defaultChoice);
    const rec = media.qualities.find((q) => q.recommended) || media.qualities[0];
    setSelectedQuality(rec ? rec.id : "best");
    setSelectedIndices(media.images.map((img) => img.index));
    setReadyShareFiles(null);
    setSheetError(null);
  }, [media, defaultChoice]);

  const activeQualityObj = useMemo(
    () => media.qualities.find((q) => q.id === selectedQuality) || media.qualities[0],
    [media.qualities, selectedQuality]
  );

  const toggleImageIndex = (idx: number) => {
    setReadyShareFiles(null);
    setSelectedIndices((prev) =>
      prev.includes(idx) ? prev.filter((i) => i !== idx) : [...prev, idx].sort((a, b) => a - b)
    );
  };

  const toggleSelectAllImages = () => {
    setReadyShareFiles(null);
    if (selectedIndices.length === media.images.length) {
      setSelectedIndices([]);
    } else {
      setSelectedIndices(media.images.map((im) => im.index));
    }
  };

  const triggerSequentialBrowserDownloads = (files: File[]) => {
    for (const file of files) {
      const objUrl = URL.createObjectURL(file);
      const a = document.createElement("a");
      a.href = objUrl;
      a.download = file.name;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(objUrl), 5000);
    }
  };

  const handleInstantPreparedShare = async () => {
    if (!readyShareFiles || readyShareFiles.length === 0) return;
    setSheetError(null);
    const nav = navigator as Navigator & { canShare?: (data?: ShareData) => boolean };
    try {
      if (typeof nav.share === "function" && typeof nav.canShare === "function" && nav.canShare({ files: readyShareFiles })) {
        await nav.share({ files: readyShareFiles, title: media.title });
      } else {
        triggerSequentialBrowserDownloads(readyShareFiles);
      }
      setReadyShareFiles(null);
      onClose();
    } catch (err) {
      if (err instanceof DOMException && err.name === "AbortError") {
        return;
      }
      triggerSequentialBrowserDownloads(readyShareFiles);
      setReadyShareFiles(null);
      onClose();
    }
  };

  const handleSaveImagesDirectlyToPhone = async () => {
    if (isNativeAndroidApp()) {
      await onConfirmTask({
        target_format: "png",
        image_indices: selectedIndices,
      });
      return;
    }
    if (readyShareFiles && readyShareFiles.length > 0) {
      await handleInstantPreparedShare();
      return;
    }
    if (selectedIndices.length === 0 || directSaving) return;
    setDirectSaving(true);
    setSheetError(null);
    try {
      const chosenItems = media.images.filter((im) => selectedIndices.includes(im.index));
      const files = await convertImagesConcurrently(chosenItems, media, 3);

      const nav = navigator as Navigator & {
        canShare?: (data?: ShareData) => boolean;
      };
      if (typeof nav.share === "function" && typeof nav.canShare === "function" && nav.canShare({ files })) {
        try {
          await nav.share({ files, title: media.title });
          onClose();
          return;
        } catch (shareErr) {
          if (shareErr instanceof DOMException && shareErr.name === "AbortError") {
            return;
          }
          if (shareErr instanceof DOMException && shareErr.name === "NotAllowedError") {
            // Transient user gesture expired (>5s conversion); keep files ready for 0ms tap!
            setReadyShareFiles(files);
            return;
          }
        }
      }

      triggerSequentialBrowserDownloads(files);
      onClose();
    } catch (err) {
      setSheetError(err instanceof Error ? err.message : "保存 PNG 图片失败");
    } finally {
      setDirectSaving(false);
    }
  };

  const handlePrimarySubmit = async () => {
    setSheetError(null);
    if (choice === "mp4") {
      await onConfirmTask({ target_format: "mp4", quality: selectedQuality });
      return;
    }
    if (choice === "mp3") {
      await onConfirmTask({ target_format: "mp3", quality: selectedQuality });
      return;
    }
    if (choice === "raw") {
      await onConfirmTask({ target_format: "raw" });
      return;
    }
    if (choice === "png") {
      if (media.images.length > 1 && selectedIndices.length === 0) {
        setSheetError("请至少勾选 1 张需要转换下载的图片");
        return;
      }
      if (selectedIndices.length <= 1) {
        await onConfirmTask({
          target_format: "png",
          image_indices: selectedIndices.length === 1 ? selectedIndices : [0],
        });
      } else {
        await handleSaveImagesDirectlyToPhone();
      }
    }
  };

  const platformName = PLATFORM_NAMES[media.platform] || media.platform;
  const durationLabel = formatDuration(media.duration);
  const fileSizeLabel = formatBytes(media.file_info?.size_bytes);

  return (
    <div className="sheet-backdrop" onClick={onClose} role="presentation">
      <div
        className="bottom-sheet"
        role="dialog"
        aria-modal="true"
        aria-labelledby="format-sheet-title"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="sheet-handle" aria-hidden="true" />

        <div className="sheet-header">
          {media.thumbnail ? (
            <img
              className="media-thumb"
              src={buildProxyImageUrl(media.thumbnail)}
              alt={media.title}
              referrerPolicy="no-referrer"
              loading="eager"
            />
          ) : (
            <div className="media-thumb media-thumb-placeholder">
              {media.primary_kind === "file" ? <IconFile size={26} /> : <IconVideo size={26} />}
            </div>
          )}

          <div className="media-meta">
            <div className="media-badges">
              <span className="badge badge-platform">{platformName}</span>
              {durationLabel && <span className="badge badge-neutral tabular">{durationLabel}</span>}
              {media.images.length > 1 && (
                <span className="badge badge-neutral tabular">{media.images.length} 张图</span>
              )}
              {fileSizeLabel && <span className="badge badge-neutral tabular">{fileSizeLabel}</span>}
            </div>
            <h2 id="format-sheet-title" className="media-title">
              {media.title}
            </h2>
            {media.author && <p className="media-author">{media.author}</p>}
          </div>

          <button
            type="button"
            className="icon-btn"
            aria-label="关闭格式面板"
            onClick={onClose}
          >
            <IconClose size={20} />
          </button>
        </div>

        <div className="sheet-section">
          <div className="section-label">选择保存格式</div>
          <div className="format-grid" role="radiogroup" aria-label="下载格式">
            {availableChoices.includes("mp4") && (
              <button
                type="button"
                role="radio"
                aria-checked={choice === "mp4"}
                className={`format-card format-mp4 ${choice === "mp4" ? "is-selected" : ""}`}
                onClick={() => setChoice("mp4")}
              >
                <span className="format-icon">
                  <IconVideo size={22} />
                </span>
                <span className="format-name">MP4</span>
                <span className="format-desc">高清视频</span>
              </button>
            )}

            {availableChoices.includes("mp3") && (
              <button
                type="button"
                role="radio"
                aria-checked={choice === "mp3"}
                className={`format-card format-mp3 ${choice === "mp3" ? "is-selected" : ""}`}
                onClick={() => setChoice("mp3")}
              >
                <span className="format-icon">
                  <IconAudio size={22} />
                </span>
                <span className="format-name">MP3</span>
                <span className="format-desc">
                  {media.primary_kind === "image_set" ? "背景配乐" : "纯享音频"}
                </span>
              </button>
            )}

            {availableChoices.includes("png") && (
              <button
                type="button"
                role="radio"
                aria-checked={choice === "png"}
                className={`format-card format-png ${choice === "png" ? "is-selected" : ""}`}
                onClick={() => setChoice("png")}
              >
                <span className="format-icon">
                  <IconImage size={22} />
                </span>
                <span className="format-name">PNG</span>
                <span className="format-desc tabular">
                  {media.images.length > 1 ? `无损图集 (${media.images.length})` : "无损图片"}
                </span>
              </button>
            )}

            {availableChoices.includes("raw") && (
              <button
                type="button"
                role="radio"
                aria-checked={choice === "raw"}
                className={`format-card format-raw ${choice === "raw" ? "is-selected" : ""}`}
                onClick={() => setChoice("raw")}
              >
                <span className="format-icon">
                  <IconFile size={22} />
                </span>
                <span className="format-name">
                  {(media.file_info?.ext || "FILE").toUpperCase()}
                </span>
                <span className="format-desc">原始文件</span>
              </button>
            )}
          </div>
        </div>

        {choice === "mp4" && media.qualities.length > 0 && (
          <div className="sheet-section">
            <div className="section-label">选择清晰度</div>
            <div className="quality-pills">
              {media.qualities.map((q) => {
                const sz = formatBytes(q.filesize_approx);
                return (
                  <button
                    key={q.id}
                    type="button"
                    className={`quality-pill ${selectedQuality === q.id ? "is-selected" : ""}`}
                    onClick={() => setSelectedQuality(q.id)}
                  >
                    <span>{q.label}</span>
                    {sz && <span className="pill-meta tabular">{sz}</span>}
                  </button>
                );
              })}
            </div>
            {activeQualityObj?.note && (
              <p className="compat-note">{activeQualityObj.note}</p>
            )}
          </div>
        )}

        {choice === "png" && media.images.length > 1 && (
          <div className="sheet-section">
            <div className="gallery-toolbar">
              <span className="section-label tabular">
                已选 {selectedIndices.length} / {media.images.length} 张（自动转无损 PNG）
              </span>
              <button
                type="button"
                className="text-link-btn"
                onClick={toggleSelectAllImages}
              >
                {selectedIndices.length === media.images.length ? "取消全选" : "全选"}
              </button>
            </div>

            <div className="gallery-grid">
              {media.images.map((img) => {
                const checked = selectedIndices.includes(img.index);
                return (
                  <button
                    key={img.index}
                    type="button"
                    className={`gallery-cell ${checked ? "is-checked" : ""}`}
                    onClick={() => toggleImageIndex(img.index)}
                    aria-pressed={checked}
                    aria-label={`选择第 ${img.index + 1} 张图片`}
                  >
                    <img
                      src={buildProxyImageUrl(img.url)}
                      alt={`图 ${img.index + 1}`}
                      referrerPolicy="no-referrer"
                      loading="lazy"
                    />
                    <span className="gallery-check tabular">
                      {checked ? <IconCheck size={14} /> : img.index + 1}
                    </span>
                  </button>
                );
              })}
            </div>
          </div>
        )}

        {sheetError && (
          <div className="alert-banner alert-error" role="alert">
            {sheetError}
          </div>
        )}

        <div className="sheet-actions">
          {choice === "png" && media.images.length > 1 && selectedIndices.length > 1 ? (
            readyShareFiles && readyShareFiles.length > 0 ? (
              <button
                type="button"
                className="btn btn-primary btn-block"
                onClick={handleInstantPreparedShare}
              >
                <IconShare size={18} />
                <span>已转换就绪，点击存入相册 ({readyShareFiles.length}张)</span>
              </button>
            ) : (
              <div className="dual-actions">
                <button
                  type="button"
                  className="btn btn-primary"
                  disabled={busy || directSaving}
                  onClick={handleSaveImagesDirectlyToPhone}
                >
                  <IconShare size={18} />
                  <span>
                    {directSaving
                      ? "正在转换 PNG..."
                      : `保存 PNG (${selectedIndices.length}张)`}
                  </span>
                </button>
                <button
                  type="button"
                  className="btn btn-secondary"
                  disabled={busy || directSaving}
                  onClick={() =>
                    onConfirmTask({
                      target_format: "png_zip",
                      image_indices: selectedIndices,
                    })
                  }
                >
                  <IconDownload size={18} />
                  <span>打包 PNG (.zip)</span>
                </button>
              </div>
            )
          ) : (
            <button
              type="button"
              className="btn btn-primary btn-block"
              disabled={
                busy ||
                directSaving ||
                (choice === "png" && media.images.length > 1 && selectedIndices.length === 0)
              }
              onClick={handlePrimarySubmit}
            >
              <IconDownload size={20} />
              <span>
                {busy
                  ? "正在创建下载任务..."
                  : choice === "mp4"
                  ? "下载 MP4 视频"
                  : choice === "mp3"
                  ? "提取并下载 MP3"
                  : choice === "png"
                  ? "转换为 PNG 并下载"
                  : `下载原文件 (${media.file_info?.filename || "直链"})`}
              </span>
            </button>
          )}

          <div className="aux-actions">
            {choice !== "png" && media.capabilities.can_cover_png && (
              <button
                type="button"
                className="text-link-btn"
                disabled={busy}
                onClick={() => onConfirmTask({ target_format: "cover_png" })}
              >
                仅将封面存为 PNG
              </button>
            )}
            {choice === "png" &&
              media.capabilities.can_raw_file &&
              selectedIndices.length <= 1 && (
                <button
                  type="button"
                  className="text-link-btn"
                  disabled={busy}
                  onClick={() =>
                    onConfirmTask({
                      target_format: "raw",
                      image_indices: selectedIndices,
                    })
                  }
                >
                  保留原图格式 ({(media.file_info?.ext || "原图").toUpperCase()})
                </button>
              )}
          </div>
        </div>
      </div>
    </div>
  );
};
