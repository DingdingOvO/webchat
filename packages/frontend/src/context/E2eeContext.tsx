/**
 * E2EE 会话上下文：在应用范围内提供单例 E2eeSessionManager。
 *
 * 设计为「opt-in」：默认不启用（明文），用户在设置里开启并发布公钥后，
 * 对已建立加密会话的联系人自动加密。这样不破坏现有用户与部署。
 */
import { createContext, type ReactNode, useContext, useMemo } from 'react';
import { E2eeSessionManager } from '../crypto/session';

interface E2eeContextValue {
  manager: E2eeSessionManager;
}

const E2eeContext = createContext<E2eeContextValue | null>(null);

export function E2eeProvider({ children }: { children: ReactNode }) {
  const value = useMemo(() => ({ manager: new E2eeSessionManager() }), []);
  return <E2eeContext.Provider value={value}>{children}</E2eeContext.Provider>;
}

export function useE2ee(): E2eeContextValue {
  const ctx = useContext(E2eeContext);
  if (!ctx) throw new Error('useE2ee 必须在 E2eeProvider 内使用');
  return ctx;
}
