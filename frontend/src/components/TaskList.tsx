import React, { useState } from "react";
import { getWebTaskBlob } from "../api";
import {
  isNativeAndroidApp,
  nativeOpenTask,
  nativeShareTask,
} from "../engine/nativeBridge";
import type { TaskStatusResponse } from "../types";
import { formatBytes, PLATFORM_NAMES } from "../utils/links";
import { IconDownload, IconLink, IconShare, IconTrash } from "./Icons";

interface TaskListProps {
  tasks: TaskStatusResponse[];
  onReopenLink: (url: string) => void;
  onDeleteTask: (taskId: string) => void;
}

const FORMAT_BADGE_MAP: Record<string, { text: string; cls: string }> = {
  mp4: { text: "MP4", cls: "fmt-tag-mp4" },
  mp3: { text: "MP3", cls: "fmt-tag-mp3" },
  png: { text: "PNG", cls: "fmt-tag-png" },
  png_zip: { text: "PNG·ZIP", cls: "fmt-tag-png" },
  cover_png: { text: "封面·PNG", cls: "fmt-tag-png" },
  raw: { text: "FILE", cls: "fmt-tag-raw" },
};

export const TaskList: React.FC<TaskListProps> = ({
  tasks,
  onReopenLink,
  onDeleteTask,
}) => {
  const [sharingId, setSharingId] = useState<string | null>(null);
  const isNative = isNativeAndroidApp();

  if (tasks.length === 0) {
    return (
      <section className="empty-state" aria-label="下载列表为空">
        <p className="empty-title">尚无下载任务</p>
        <p className="empty-desc">
          在其他 App 点击「分享」或粘贴链接后选择 MP4、MP3 或无损 PNG，电脑关闭时手机也可随时独立下载。
        </p>
      </section>
    );
  }

  const canUseWebFileShare =
    !isNative &&
    typeof navigator !== "undefined" &&
    typeof (navigator as Navigator & { canShare?: unknown }).canShare === "function";

  const handleWebShareFile = async (task: TaskStatusResponse) => {
    if (sharingId) return;
    setSharingId(task.task_id);
    try {
      const blob =
        getWebTaskBlob(task.task_id) ||
        (task.download_url ? await (await fetch(task.download_url)).blob() : null);
      if (!blob) return;
      const file = new File([blob], task.filename || `${task.title}.${task.target_format}`, {
        type: task.mime_type || blob.type || "application/octet-stream",
      });
      const nav = navigator as Navigator & { canShare?: (d?: ShareData) => boolean };
      if (nav.canShare && nav.canShare({ files: [file] })) {
        await nav.share({ files: [file], title: task.title });
      }
    } catch {
      // ignore user cancellation
    } finally {
      setSharingId(null);
    }
  };

  return (
    <section className="task-section" aria-label="下载任务队列">
      <div className="section-header-row">
        <h2 className="section-heading">下载任务</h2>
        <span className="task-count tabular">{tasks.length} 项</span>
      </div>

      <div className="task-list">
        {tasks.map((task) => {
          const badge = FORMAT_BADGE_MAP[task.target_format] || FORMAT_BADGE_MAP.raw;
          const isRunning =
            task.status === "queued" ||
            task.status === "downloading" ||
            task.status === "converting" ||
            task.status === "packaging";
          const sizeStr = formatBytes(task.file_size);

          return (
            <article key={task.task_id} className="task-card">
              <div className="task-top">
                <span className={`fmt-tag ${badge.cls}`}>{badge.text}</span>
                <span className="task-platform">
                  {PLATFORM_NAMES[task.platform] || task.platform}
                  {task.quality_label ? ` · ${task.quality_label}` : ""}
                </span>
                <button
                  type="button"
                  className="icon-btn icon-btn-sm"
                  aria-label="移除任务"
                  onClick={() => onDeleteTask(task.task_id)}
                >
                  <IconTrash size={16} />
                </button>
              </div>

              <button
                type="button"
                className="task-title-btn"
                onClick={() => onReopenLink(task.source_url)}
                title="点击重新选择其他格式"
              >
                <span>{task.title}</span>
                <IconLink size={14} />
              </button>

              {isRunning && (
                <div className="task-progress-wrap">
                  <div
                    className="progress-track"
                    role="progressbar"
                    aria-valuenow={Math.round(task.progress)}
                    aria-valuemin={0}
                    aria-valuemax={100}
                  >
                    <div
                      className="progress-fill"
                      style={{ width: `${Math.max(4, Math.min(100, task.progress))}%` }}
                    />
                  </div>
                  <div className="progress-meta">
                    <span>{task.stage_text}</span>
                    {task.speed_text && <span className="tabular">{task.speed_text}</span>}
                  </div>
                </div>
              )}

              {task.status === "failed" && (
                <p className="task-error" role="alert">
                  {task.error || "下载失败，请检查链接或重试"}
                </p>
              )}

              {task.status === "completed" && (
                <div className="task-completed-bar">
                  <span className="task-size tabular">
                    {sizeStr ? `${sizeStr}${task.saved_path ? ` · ${task.saved_path}` : ""}` : "已就绪"}
                  </span>
                  <div className="task-btn-group">
                    {isNative ? (
                      <>
                        <button
                          type="button"
                          className="btn btn-compact btn-secondary"
                          onClick={() => nativeShareTask(task.task_id)}
                        >
                          <IconShare size={16} />
                          <span>分享</span>
                        </button>
                        <button
                          type="button"
                          className="btn btn-compact btn-primary"
                          onClick={() => nativeOpenTask(task.task_id)}
                        >
                          <IconDownload size={16} />
                          <span>打开文件</span>
                        </button>
                      </>
                    ) : (
                      <>
                        {canUseWebFileShare && (
                          <button
                            type="button"
                            className="btn btn-compact btn-secondary"
                            disabled={sharingId === task.task_id}
                            onClick={() => void handleWebShareFile(task)}
                          >
                            <IconShare size={16} />
                            <span>{sharingId === task.task_id ? "准备中..." : "存相册/分享"}</span>
                          </button>
                        )}
                        <a
                          className="btn btn-compact btn-primary"
                          href={task.download_url || "#"}
                          download={task.filename || `${task.title}.${task.target_format}`}
                        >
                          <IconDownload size={16} />
                          <span>保存到手机</span>
                        </a>
                      </>
                    )}
                  </div>
                </div>
              )}
            </article>
          );
        })}
      </div>
    </section>
  );
};
