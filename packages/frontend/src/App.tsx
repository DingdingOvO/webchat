import { useEffect, useState } from 'react';
import { BrowserRouter, HashRouter, Navigate, Route, Routes } from 'react-router-dom';
import { getRoutingMode } from './config/runtimeConfig';
import styles from './App.module.css';
import ErrorBoundary from './components/ErrorBoundary';
import { AuthProvider, useAuth } from './context/AuthContext';
import { E2eeProvider } from './context/E2eeContext';
import { ServerProvider, useServer } from './context/ServerContext';
import { ThemeProvider } from './context/ThemeContext';
import { WebSocketProvider } from './context/WebSocketContext';
import ChatPage from './pages/ChatPage';
import DocsPage from './pages/DocsPage';
import FeedbackPage from './pages/FeedbackPage';
import FriendsPage from './pages/FriendsPage';
import ProfilePage from './pages/ProfilePage';
import LandingPage from './pages/LandingPage';
import LoginPage from './pages/LoginPage';
import RegisterPage from './pages/RegisterPage';
import ServerSelectPage from './pages/ServerSelectPage';
import SettingsPage from './pages/SettingsPage';

function ProtectedRoute({ children }: { readonly children: React.ReactNode }) {
  const { auth } = useAuth();
  if (!auth) return <Navigate to="/login" replace />;
  return <>{children}</>;
}

function PublicRoute({ children }: { readonly children: React.ReactNode }) {
  const { auth } = useAuth();
  if (auth) return <Navigate to="/app" replace />;
  return <>{children}</>;
}

function HomeRoute() {
  const { auth } = useAuth();
  if (auth) return <Navigate to="/app/chat" replace />;
  return <LandingPage />;
}

/** 服务器未选定时不渲染业务路由，先让用户连接服务器。 */
/* PWA 安装横幅：只有浏览器触发过 beforeinstallprompt（Chrome/Edge/安卓）才显示。
   iOS Safari 无此事件——安装引导见 CLIENTS.md（手动「添加到主屏幕」）。 */
function InstallBanner() {
  const [canInstall, setCanInstall] = useState(false);
  const [dismissed, setDismissed] = useState(() => {
    try {
      return window.localStorage.getItem('webchat_install_dismissed') === '1';
    } catch {
      return false;
    }
  });
  useEffect(() => {
    const tick = () => setCanInstall(Boolean(window.__deferredInstallPrompt));
    tick();
    const t = window.setInterval(tick, 1000);
    return () => window.clearInterval(t);
  }, []);
  if (!canInstall || dismissed) return null;
  return (
    <div style={{ position: 'fixed', left: '50%', transform: 'translateX(-50%)', bottom: 16, zIndex: 70 }}>
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          gap: 12,
          padding: '8px 16px',
          borderRadius: 12,
          border: '1px solid var(--border)',
          background: 'var(--surface)',
          boxShadow: 'var(--shadow-app)',
          fontSize: 14,
        }}
        role="dialog"
        aria-label="安装应用"
      >
        <span>把 WebChat 装到桌面，离线也能开</span>
        <button
          type="button"
          onClick={async () => {
            const ev = window.__deferredInstallPrompt;
            await ev?.prompt();
          }}
          style={{
            padding: '4px 12px',
            borderRadius: 8,
            border: 'none',
            background: 'var(--accent)',
            color: 'var(--text-on-accent)',
            cursor: 'pointer',
            fontWeight: 600,
          }}
        >
          安装
        </button>
        <button
          type="button"
          aria-label="关闭安装提示"
          onClick={() => {
            try {
              window.localStorage.setItem('webchat_install_dismissed', '1');
            } catch {
              /* 忽略 */
            }
            setDismissed(true);
          }}
          style={{ border: 'none', background: 'transparent', color: 'var(--text-tertiary)', cursor: 'pointer' }}
        >
          ×
        </button>
      </div>
    </div>
  );
}

/* 离线提示条（index.tsx 维护 window.__webchatOffline） */
function OfflineBar() {
  const [offline, setOffline] = useState(window.__webchatOffline === true);
  useEffect(() => {
    const tick = () => setOffline(window.__webchatOffline === true);
    tick();
    const t = window.setInterval(tick, 1000);
    return () => window.clearInterval(t);
  }, []);
  if (!offline) return null;
  return (
    <div
      role="status"
      style={{
        position: 'fixed',
        top: 0,
        left: 0,
        right: 0,
        zIndex: 80,
        padding: '6px 16px',
        textAlign: 'center',
        fontSize: 13,
        background: 'var(--warning)',
        color: 'var(--text-on-accent)',
      }}
    >
      当前离线——已缓存的应用壳可用，消息将在联网后同步
    </div>
  );
}

function AppRoutes() {
  const { needsSelection } = useServer();
  if (needsSelection) return <ServerSelectPage />;
  return (
    /* WebSocketProvider 提升到路由层：此前挂在 ChatPage 内部，去一趟设置页就把
       长连接拆掉（回来靠全量预取补消息）。放在受保护路由之外也没问题——
       provider 只在「有 token」时才建立连接。 */
    <WebSocketProvider>
      <div className={styles.app}>
        <Routes>
          {/* 公开页面 */}
          <Route path="/" element={<HomeRoute />} />
          <Route
            path="/login"
            element={
              <PublicRoute>
                <LoginPage />
              </PublicRoute>
            }
          />
          <Route
            path="/register"
            element={
              <PublicRoute>
                <RegisterPage />
              </PublicRoute>
            }
          />
          <Route path="/docs" element={<DocsPage />} />
          <Route path="/feedback" element={<FeedbackPage />} />

          {/* 应用（需登录） */}
          <Route
            path="/app"
            element={
              <ProtectedRoute>
                <Navigate to="/app/chat" replace />
              </ProtectedRoute>
            }
          />
          <Route
            path="/app/chat"
            element={
              <ProtectedRoute>
                <ChatPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/app/settings"
            element={
              <ProtectedRoute>
                <SettingsPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/profile/:userId"
            element={
              <ProtectedRoute>
                <ProfilePage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/app/friends"
            element={
              <ProtectedRoute>
                <FriendsPage />
              </ProtectedRoute>
            }
          />

          {/* 回退 */}
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </div>
    </WebSocketProvider>
  );
}

export default function App() {
  /* 分离部署在静态子路径（GitHub Pages /<repo>/ 等）时用 HashRouter——
     BrowserRouter 的绝对路由在子路径下不匹配。根域名部署不受影响。 */
  const Router = getRoutingMode() === 'hash' ? HashRouter : BrowserRouter;
  return (
    <Router>
      <OfflineBar />
      <InstallBanner />
      <ThemeProvider>
        <ServerProvider>
          <AuthProvider>
            <E2eeProvider>
              <ErrorBoundary>
                <AppRoutes />
              </ErrorBoundary>
            </E2eeProvider>
          </AuthProvider>
        </ServerProvider>
      </ThemeProvider>
    </Router>
  );
}
