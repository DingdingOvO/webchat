/* WebChat Service Worker —— 仅缓存 app shell（静态资源）。
 *
 * 原则（与产品语义直接相关）：
 * 1. API（/api/*）与 WebSocket（/ws/*）永不被缓存——聊天数据必须实时，
 *    缓存会让「发消息读到旧状态」这类诡异行为无处排查。
 * 2. HTML 永远走网络（保证发版后用户拿到新 shell）；仅离线时回退缓存。
 * 3. 静态资产（js/css/图标）按内容哈希缓存（webpack 产物名带 hash，天然可长缓存）。
 * 4. 新 SW 接管时通知页面提示刷新（注册逻辑在 index.html）。
 */

const CACHE = 'webchat-shell-v1';
const SHELL_ASSETS = [];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE).then((cache) => cache.addAll(SHELL_ASSETS)).then(() => self.skipWaiting()),
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener('message', (event) => {
  if (event.data === 'skip-waiting') self.skipWaiting();
});

/* ---- Web Push：离线通知 --------------------------------------------
 * 浏览器即使关闭了页面也会把推送投递到这里。服务端只发元数据（发送者名），
 * 不发送正文——payload 的 title/body/icon 直接用于系统通知。
 */
self.addEventListener('push', (event) => {
  let title = 'WebChat 新消息';
  let body = '你收到一条新消息';
  let icon = '/icons/icon-192.png';
  if (event.data) {
    try {
      const payload = event.data.json();
      if (payload.title) title = payload.title;
      if (payload.body) body = payload.body;
      if (payload.icon) icon = payload.icon;
    } catch (_) {
      // 非 JSON payload：用默认文案兜底，不让通知丢失
    }
  }
  event.waitUntil(self.registration.showNotification(title, {
    body,
    icon,
    badge: '/icons/icon-192.png',
    tag: 'webchat-message', // 同一 tag 的新通知替换旧的，避免刷屏
    data: { url: '/' },
  }));
});

/* 点击通知：聚焦已有窗口，没有则打开应用，避免重复开标签页。 */
self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  const target = (event.notification.data && event.notification.data.url) || '/';
  event.waitUntil(
    self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((clientList) => {
      for (const client of clientList) {
        if ('focus' in client) return client.focus();
      }
      return self.clients.openWindow(target);
    }),
  );
});

self.addEventListener('fetch', (event) => {
  const { request } = event;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin) return; // 只管同源

  // 聊天数据与配置：直连
  if (url.pathname.startsWith('/api/') || url.pathname.startsWith('/ws/')) return;
  // config.js 是运行时配置，绝不缓存（否则换服务器地址不生效）
  if (url.pathname.endsWith('/config.js')) return;

  // HTML：网络优先，离线回退缓存（保证新版本优先）
  if (request.mode === 'navigate' || (request.headers.get('accept') || '').includes('text/html')) {
    event.respondWith(
      fetch(request)
        .then((res) => {
          const copy = res.clone();
          caches.open(CACHE).then((c) => c.put(request, copy));
          return res;
        })
        .catch(() => caches.match(request).then((hit) => hit || Response.error())),
    );
    return;
  }

  // 静态资产：缓存优先（内容哈希名，命中即永久有效）
  event.respondWith(
    caches.match(request).then((hit) => {
      if (hit) return hit;
      return fetch(request).then((res) => {
        if (res.ok && request.method === 'GET') {
          const copy = res.clone();
          caches.open(CACHE).then((c) => c.put(request, copy));
        }
        return res;
      });
    }),
  );
});
