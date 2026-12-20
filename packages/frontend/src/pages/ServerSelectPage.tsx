import { useState } from 'react';
import ThemeToggle from '../components/ThemeToggle';
import { useServer } from '../context/ServerContext';
import styles from './AuthPage.module.css';

/**
 * 首次启动（打包配置里没填 serverUrl、本地也没存）时显示。
 * 让用户手输服务器地址，存本地后进入应用。Web 端通常不会命中这页。
 */
export default function ServerSelectPage() {
  const [url, setUrl] = useState('');
  const [error, setError] = useState('');
  const { selectServer } = useServer();

  const [probing, setProbing] = useState(false);

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    const trimmed = url.trim();
    if (!trimmed) {
      setError('请输入服务器地址');
      return;
    }
    setError('');
    /* 提交前探活：存了一个连不上的地址后，needsSelection 置 false 就再也没入口可改，
       用户只能清 localStorage 自救。探活失败就阻止保存。 */
    setProbing(true);
    try {
      const res = await fetch(`${trimmed.replace(/\/$/, '')}/actuator/health`, {
        signal: AbortSignal.timeout(5000),
      });
      if (!res.ok) {
        setError(`服务器无响应（HTTP ${res.status}），请确认地址`);
        setProbing(false);
        return;
      }
    } catch (_err) {
      setError('无法连接该服务器，请确认地址');
      setProbing(false);
      return;
    }
    selectServer(trimmed);
    setProbing(false);
  }

  return (
    <div className={styles.page}>
      <div className={styles.themeSlot}>
        <ThemeToggle />
      </div>

      <div className={styles.panel}>
        <div className={styles.brand}>
          <div className={styles.logo}>W</div>
          <div className={styles.brandText}>
            <span className={styles.wordmark}>WebChat</span>
            <span className={styles.wordmarkSub}>即时通讯</span>
          </div>
        </div>

        <div className={styles.heading}>
          <h1 className={styles.title}>连接服务器</h1>
          <p className={styles.subtitle}>输入要连接的 WebChat 服务器地址</p>
        </div>

        {error && <p className={styles.error}>{error}</p>}

        <form className={styles.form} onSubmit={handleSubmit}>
          <div className={styles.field}>
            <label className={styles.label} htmlFor="server-url">
              服务器地址
            </label>
            <input
              id="server-url"
              className={styles.input}
              type="text"
              placeholder="例如 https://chat.example.com"
              autoComplete="url"
              value={url}
              onChange={(e) => setUrl(e.target.value)}
              required
            />
          </div>

          <button className={styles.btn} type="submit" disabled={probing}>
            {probing ? '正在检查服务器…' : '连接'}
          </button>
        </form>

        <p className={styles.hint}>地址会保存在本设备，之后自动连接。</p>
      </div>
    </div>
  );
}
