/**
 * 全应用统一的 API / WS 地址入口。
 *
 * 所有网络调用都必须经过这里，而不是写死 '/api' 或 location.host。
 * 这样打包产物只靠 public/config.js 的 serverUrl（或用户在「选择服务器」页
 * 手输的地址）就能指向任意后端，Web / 桌面 / 手机壳共用同一套逻辑。
 */
import { buildApiUrl, buildWsUrl, getConfiguredServerUrl, getSavedServerUrl, resolveServerUrl } from './runtimeConfig';

/** 当前生效的服务器地址（配置优先，其次本地保存，都没有为空串=同源）。 */
export function currentServerUrl(): string {
  return resolveServerUrl(getConfiguredServerUrl(), getSavedServerUrl());
}

/** 拼接 API 绝对路径，供 fetch 使用。 */
export function apiUrl(path: string): string {
  return buildApiUrl(currentServerUrl(), path);
}

/**
 * 统一 fetch 封装：自动把相对路径解析到当前服务器地址。
 * 保留原生 fetch 签名，现有调用点只需把 fetch 换成 apiFetch、路径不变。
 */
export function apiFetch(input: string, init?: RequestInit): Promise<Response> {
  return fetch(input.startsWith('/') || input.startsWith('http') ? apiUrl(input) : input, init);
}

/** 拼接 WebSocket URL，供 new WebSocket 使用。 */
export function wsUrl(path: string): string {
  return buildWsUrl(currentServerUrl(), path, location.protocol, location.host);
}

/**
 * 是否需要显示「选择服务器」页：配置里没填、本地也没存时。
 * Web 打包通常已在 config.js 里填好或走同源，桌面/手机壳首次启动会命中这里。
 */
export function needsServerSelection(): boolean {
  return getConfiguredServerUrl() === '' && getSavedServerUrl() === '';
}
