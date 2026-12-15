import type {
  CookieLoginResult,
  CookieStatusItem,
  ResolvedMedia,
  TaskStatusResponse,
} from "../types";

export interface OmniNativeInterface {
  getEngineInfoJson(): string;
  resolveAsync(callId: string, rawText: string): void;
  startTaskAsync(callId: string, requestJson: string): void;
  listTasksJson(): string;
  deleteTask(taskId: string): void;
  openTaskFile(taskId: string): void;
  shareTaskFile(taskId: string): void;
  listCookiesJson(): string;
  saveCookie(scope: string, cookieText: string): string;
  saveCookieAsync?(callId: string, scope: string, cookieText: string): void;
  clearCookie(scope: string): string;
  loginCookieWebAsync(callId: string, targetScopeOrUrl: string): void;
  updateYtdlpAsync(callId: string): void;
  readClipboardText(): string;
}

declare global {
  interface Window {
    OmniNative?: OmniNativeInterface;
    __omniNativeCallback?: (callId: string, ok: boolean, payload: string) => void;
    __omniNativeTaskProgress?: (taskJson: string) => void;
    __omniNativeIncomingShare?: (sharedText: string) => void;
  }
}

const pendingCalls = new Map<
  string,
  { resolve: (val: string) => void; reject: (err: Error) => void }
>();

let callSeq = 0;

if (typeof window !== "undefined") {
  window.__omniNativeCallback = (callId: string, ok: boolean, payload: string) => {
    const entry = pendingCalls.get(callId);
    if (!entry) return;
    pendingCalls.delete(callId);
    if (ok) {
      entry.resolve(payload);
    } else {
      entry.reject(new Error(payload || "原生引擎处理失败"));
    }
  };
}

export function isNativeAndroidApp(): boolean {
  return typeof window !== "undefined" && typeof window.OmniNative !== "undefined";
}

function invokeNativeAsync<T>(
  launcher: (native: OmniNativeInterface, callId: string) => void
): Promise<T> {
  const native = window.OmniNative;
  if (!native) {
    return Promise.reject(new Error("非原生 Android 环境"));
  }
  const callId = `c_${Date.now()}_${++callSeq}`;
  return new Promise<T>((resolve, reject) => {
    pendingCalls.set(callId, {
      resolve: (jsonStr) => {
        try {
          resolve(JSON.parse(jsonStr) as T);
        } catch (err) {
          reject(err instanceof Error ? err : new Error("解析原生返回数据失败"));
        }
      },
      reject,
    });
    try {
      launcher(native, callId);
    } catch (err) {
      pendingCalls.delete(callId);
      reject(err instanceof Error ? err : new Error("调用原生接口失败"));
    }
  });
}

export function nativeResolveMedia(rawText: string): Promise<ResolvedMedia> {
  return invokeNativeAsync<ResolvedMedia>((n, id) => n.resolveAsync(id, rawText));
}

export function nativeStartTask(payload: Record<string, unknown>): Promise<TaskStatusResponse> {
  return invokeNativeAsync<TaskStatusResponse>((n, id) =>
    n.startTaskAsync(id, JSON.stringify(payload))
  );
}

export function nativeListTasks(): TaskStatusResponse[] {
  if (!window.OmniNative) return [];
  try {
    return JSON.parse(window.OmniNative.listTasksJson()) as TaskStatusResponse[];
  } catch {
    return [];
  }
}

export function nativeDeleteTask(taskId: string): void {
  window.OmniNative?.deleteTask(taskId);
}

export function nativeOpenTask(taskId: string): void {
  window.OmniNative?.openTaskFile(taskId);
}

export function nativeShareTask(taskId: string): void {
  window.OmniNative?.shareTaskFile(taskId);
}

export function nativeListCookies(): CookieStatusItem[] {
  if (!window.OmniNative) return [];
  try {
    return JSON.parse(window.OmniNative.listCookiesJson()) as CookieStatusItem[];
  } catch {
    return [];
  }
}

export function nativeSaveCookie(scope: string, text: string): Promise<CookieStatusItem[]> {
  const native = window.OmniNative;
  if (!native) return Promise.resolve([]);
  if (typeof native.saveCookieAsync === "function") {
    return invokeNativeAsync<CookieStatusItem[]>((n, id) =>
      n.saveCookieAsync!(id, scope, text)
    );
  }
  try {
    return Promise.resolve(JSON.parse(native.saveCookie(scope, text)) as CookieStatusItem[]);
  } catch (err) {
    return Promise.reject(err instanceof Error ? err : new Error("保存 Cookie 失败"));
  }
}

export function nativeClearCookie(scope: string): CookieStatusItem[] {
  if (!window.OmniNative) return [];
  return JSON.parse(window.OmniNative.clearCookie(scope)) as CookieStatusItem[];
}

export function nativeLoginCookieWeb(targetScopeOrUrl: string): Promise<CookieLoginResult> {
  return invokeNativeAsync<CookieLoginResult>((n, id) =>
    n.loginCookieWebAsync(id, targetScopeOrUrl)
  );
}

export function nativeUpdateYtdlp(): Promise<{ message: string; version?: string }> {
  return invokeNativeAsync<{ message: string; version?: string }>((n, id) =>
    n.updateYtdlpAsync(id)
  );
}
