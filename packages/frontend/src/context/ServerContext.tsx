import { createContext, type ReactNode, useCallback, useContext, useMemo, useState } from 'react';
import { currentServerUrl, needsServerSelection } from '../config/apiClient';
import { saveServerUrl, clearServerUrl } from '../config/runtimeConfig';

interface ServerContextValue {
  /** 当前生效的服务器地址；空串表示同源。 */
  serverUrl: string;
  /** 是否需要在启动时显示「选择服务器」页。 */
  needsSelection: boolean;
  /** 用户提交服务器地址后调用：存本地并解除选择页。 */
  selectServer: (url: string) => void;
  /** 忘掉已存的服务器地址并回到选择页——存错了地址后唯一的自救入口。 */
  resetServer: () => void;
}

const ServerContext = createContext<ServerContextValue | null>(null);

export function ServerProvider({ children }: { children: ReactNode }) {
  const [serverUrl, setServerUrl] = useState(() => currentServerUrl());
  const [needsSelection, setNeedsSelection] = useState(() => needsServerSelection());

  const selectServer = useCallback((url: string) => {
    saveServerUrl(url);
    setServerUrl(currentServerUrl());
    setNeedsSelection(false);
  }, []);

  const resetServer = useCallback(() => {
    clearServerUrl();
    setServerUrl(currentServerUrl());
    setNeedsSelection(true);
  }, []);

  const value = useMemo(
    () => ({ serverUrl, needsSelection, selectServer, resetServer }),
    [serverUrl, needsSelection, selectServer, resetServer],
  );

  return <ServerContext.Provider value={value}>{children}</ServerContext.Provider>;
}

export function useServer() {
  const ctx = useContext(ServerContext);
  if (!ctx) throw new Error('useServer must be used within ServerProvider');
  return ctx;
}
