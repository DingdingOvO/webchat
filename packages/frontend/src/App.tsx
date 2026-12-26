import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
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
  return (
    <BrowserRouter>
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
    </BrowserRouter>
  );
}
