export type Doc = Record<string, any>;
async function request(url: string, options: RequestInit = {}) {
  try {
    return await fetch(url, { ...options, signal: AbortSignal.timeout(20000) });
  } catch (error) {
    if (
      error instanceof DOMException &&
      (error.name === "TimeoutError" || error.name === "AbortError")
    )
      throw new Error("请求超时，请检查后端连接后重试");
    throw error;
  }
}
let csrf: { token: string; headerName: string } | undefined;
export async function refreshCsrf() {
  const r = await request("/api/v1/csrf");
  csrf = await r.json();
}
export async function api<T = any>(
  path: string,
  method = "GET",
  body?: unknown,
): Promise<T> {
  if (!csrf) await refreshCsrf();
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
  };
  if (method !== "GET" && csrf) headers[csrf.headerName] = csrf.token;
  const r = await request("/api/v1" + path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (r.status === 401) {
    window.dispatchEvent(new Event("unauthorized"));
    throw new Error("请先登录");
  }
  if (!r.ok) {
    const e = await r
      .json()
      .catch(() => ({ message: `请求失败 (${r.status})` }));
    throw new Error(e.message || `请求失败 (${r.status})`);
  }
  if (r.status === 204) return undefined as T;
  return r.json();
}
export async function login(username: string, password: string) {
  await refreshCsrf();
  const r = await request("/api/v1/login", {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded",
      [csrf!.headerName]: csrf!.token,
    },
    body: new URLSearchParams({ username, password }),
  });
  if (!r.ok) throw new Error("用户名或密码错误");
  await refreshCsrf();
}
export const labels: Record<string, string> = {
  PASSED: "成功",
  FAILED: "失败",
  RUNNING: "运行中",
  QUEUED: "排队中",
  SKIPPED: "已跳过",
  CANCELED: "已取消",
  INTERRUPTED: "已中断",
};
export function time(value?: string) {
  return value
    ? new Date(value).toLocaleString("zh-CN", { hour12: false })
    : "—";
}
