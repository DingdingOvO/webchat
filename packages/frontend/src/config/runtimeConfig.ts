/**
 * 运行时服务器配置。
 *
 * 桌面端 / 手机端打包时，页面不是从同源 Web 服务器加载的，写死的 `/api`
 * 相对路径会指向 `file://` 或壳的本地地址，连不上后端。这里把「服务器地址」
 * 收敛成一层：
 *   - 打包时在 public/config.js 里填 serverUrl（产物固定）；
 *   - 没填时，应用会显示「选择服务器」页，让用户手输并存本地；
 *   - 都没填且是 Web 环境，则走同源（空前缀），保持原行为不变。
 */

/** 打包注入的全局配置形状。 */
export interface RuntimeConfig {
  serverUrl?: string;
}

declare global {
  interface Window {
    __WEBCHAT_CONFIG__?: RuntimeConfig;
  }
}

const SERVER_URL_KEY = 'webchat_server_url';

/**
 * 归一化用户/配置填进来的服务器地址：
 * 去尾斜杠、补默认 https、空白视为无效（空串）。
 * 不校验 URL 合法性（交给后续 fetch 报错），只做拼接层面的清理。
 */
export function normalizeServerUrl(input: string | undefined | null): string {
  const trimmed = (input ?? '').trim();
  if (!trimmed) return '';
  let value = trimmed.replace(/\/+$/, '');
  if (!/^https?:\/\//i.test(value)) {
    value = `https://${value}`;
  }
  return value;
}

/** 读取本地已保存的服务器地址（选择服务器页写入）。 */
export function getSavedServerUrl(): string {
  try {
    return normalizeServerUrl(localStorage.getItem(SERVER_URL_KEY));
  } catch {
    return '';
  }
}

/** 忘掉已保存的服务器地址（「更换服务器」入口）：下一次启动重新进入选择页。 */
export function clearServerUrl() {
  try {
    localStorage.removeItem(SERVER_URL_KEY);
  } catch {
    /* 隐私模式下 localStorage 不可用：静默降级为「本次会话内仍用当前地址」 */
  }
}

export function saveServerUrl(url: string): void {
  try {
    localStorage.setItem(SERVER_URL_KEY, normalizeServerUrl(url));
  } catch {
    /* localStorage 不可用（隐私模式）时静默忽略，本次会话内仍用内存值 */
  }
}

/**
 * 决定最终使用的服务器地址：配置优先，其次本地已保存，都没有则空串（同源）。
 * 返回的都是归一化后的值。
 */
export function resolveServerUrl(configServerUrl: string | undefined, savedServerUrl: string): string {
  const configured = normalizeServerUrl(configServerUrl);
  if (configured) return configured;
  return normalizeServerUrl(savedServerUrl);
}

/** 从全局配置读取打包时填入的 serverUrl。 */
/** 路由模式（分离部署的静态子路径场景用 hash）：'hash' | 'history'，默认 history。 */
export function getRoutingMode(): 'hash' | 'history' {
  try {
    const cfg = (window as { __WEBCHAT_CONFIG__?: { routingMode?: 'hash' | 'history' } })
      .__WEBCHAT_CONFIG__;
    return cfg?.routingMode === 'hash' ? 'hash' : 'history';
  } catch {
    return 'history';
  }
}

export function getConfiguredServerUrl(): string {
  return normalizeServerUrl(window.__WEBCHAT_CONFIG__?.serverUrl);
}

/** 拼接 API 路径：同源时空前缀直接返回相对路径，否则拼成绝对 URL。 */
export function buildApiUrl(base: string, path: string): string {
  if (!base) return path.startsWith('/') ? path : `/${path}`;
  const suffix = path.startsWith('/') ? path : `/${path}`;
  return `${base}${suffix}`;
}

/**
 * 拼接 WebSocket URL：
 * - 同源时用 location 的协议（http→ws，https→wss）和 host；
 * - 配了服务器地址时用该地址的协议（http→ws，https→wss）。
 */
export function buildWsUrl(base: string, path: string, locationProtocol: string, locationHost: string): string {
  const suffix = path.startsWith('/') ? path : `/${path}`;
  if (base) {
    const normalized = normalizeServerUrl(base);
    const scheme = normalized.toLowerCase().startsWith('https:') ? 'wss:' : 'ws:';
    const hostPart = normalized.replace(/^https?:\/\//i, '');
    return `${scheme}//${hostPart}${suffix}`;
  }
  const scheme = locationProtocol === 'https:' ? 'wss:' : 'ws:';
  return `${scheme}//${locationHost}${suffix}`;
}
