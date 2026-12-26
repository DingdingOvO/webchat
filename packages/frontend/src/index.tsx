import { createRoot } from 'react-dom/client';
import App from './App';
import './global.css';

/* PWA 安装提示捕获：Chrome/Edge 会触发 beforeinstallprompt 并默认弹原生小条。
   拦截后把事件挂到 window——App 里的安装横幅在合适时机调用 prompt()。
   （iOS Safari 没有该事件，用户走「分享→添加到主屏幕」，见 CLIENTS.md。） */
declare global {
  interface Window {
    __deferredInstallPrompt?: Event & { prompt: () => Promise<void> };
    __webchatOffline?: boolean;
  }
}
window.addEventListener('beforeinstallprompt', (e) => {
  e.preventDefault();
  window.__deferredInstallPrompt = e as Event & { prompt: () => Promise<void> };
});

/* 离线兜底：断网时挂标记（App 渲染离线提示条），恢复联网自动清除。 */
window.addEventListener('offline', () => {
  window.__webchatOffline = true;
  document.documentElement.dataset.offline = 'true';
});
window.addEventListener('online', () => {
  window.__webchatOffline = false;
  delete document.documentElement.dataset.offline;
});

createRoot(document.getElementById('root')!).render(<App />);
