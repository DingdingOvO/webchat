import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { ArrowLeftIcon } from '../components/Icons';
import ThemeToggle from '../components/ThemeToggle';
import { apiFetch } from '../config/apiClient';
import { isPushSupported, type PushConfig, toPayload, urlBase64ToUint8Array } from '../config/webPush';
import { useAuth } from '../context/AuthContext';
import { useE2ee } from '../context/E2eeContext';
import { useServer } from '../context/ServerContext';
import styles from './SettingsPage.module.css';

export default function SettingsPage() {
  const { auth, setAuth } = useAuth();
  const { manager: e2ee } = useE2ee();
  const navigate = useNavigate();
  const fileInput = useRef<HTMLInputElement>(null);

  const [username, setUsername] = useState(auth?.username || '');
  const [avatar, setAvatar] = useState('');
  const [oldPw, setOldPw] = useState('');
  const [newPw, setNewPw] = useState('');
  const [msg, setMsg] = useState<{ type: 'ok' | 'error'; text: string } | null>(null);
  const [loading, setLoading] = useState(false);
  /* Web Push 通知开关状态 */
  const [pushConfig, setPushConfig] = useState<PushConfig | null>(null);
  const [pushState, setPushState] = useState<'checking' | 'on' | 'off' | 'unsupported'>('checking');
  const [pushBusy, setPushBusy] = useState(false);
  /* E2EE 公钥发布状态 */
  const [e2eeState, setE2eeState] = useState<'checking' | 'on' | 'off'>('checking');
  const [e2eeBusy, setE2eeBusy] = useState(false);

  useEffect(() => {
    if (!auth) return;
    apiFetch('/api/keys/me', { headers: { 'X-Auth-Token': auth.token } })
      .then((r) => r.json())
      .then((d) => setE2eeState(d.published ? 'on' : 'off'))
      .catch(() => setE2eeState('off'));
  }, [auth]);

  async function enableE2ee() {
    if (!auth || e2eeBusy) return;
    setE2eeBusy(true);
    try {
      const opk = await e2ee.generateOneTimeKey();
      const bundle = await e2ee.publicBundle([opk]);
      const res = await apiFetch('/api/keys/publish', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Auth-Token': auth.token },
        body: JSON.stringify(bundle),
      });
      if (!res.ok) throw new Error('publish failed');
      setE2eeState('on');
      setMsg({ type: 'ok', text: '端到端加密已启用（私钥仅保存在本设备）' });
    } catch {
      setMsg({ type: 'error', text: '启用加密失败，请重试' });
    } finally {
      setE2eeBusy(false);
    }
  }

  useEffect(() => {
    if (!auth) return;
    apiFetch('/api/push/config')
      .then((r) => (r.ok ? (r.json() as Promise<PushConfig>) : Promise.reject()))
      .then((cfg) => {
        setPushConfig(cfg);
        if (!cfg.enabled || !isPushSupported()) {
          setPushState('unsupported');
          return;
        }
        navigator.serviceWorker.getRegistration().then((reg) => {
          reg?.pushManager.getSubscription().then((sub) => setPushState(sub ? 'on' : 'off'));
        });
      })
      .catch(() => setPushState('unsupported'));
  }, [auth]);

  async function togglePush() {
    if (!auth || !pushConfig || pushBusy) return;
    setPushBusy(true);
    try {
      if (pushState === 'on') {
        const reg = await navigator.serviceWorker.getRegistration();
        const sub = await reg?.pushManager.getSubscription();
        if (sub) {
          await apiFetch(`/api/push/subscribe?endpoint=${encodeURIComponent(sub.endpoint)}`, {
            method: 'DELETE',
            headers: { 'X-Auth-Token': auth.token },
          });
          await sub.unsubscribe();
        }
        setPushState('off');
      } else {
        const permission = await Notification.requestPermission();
        if (permission !== 'granted') {
          setMsg({ type: 'error', text: '需要允许通知才能接收离线消息' });
          setPushBusy(false);
          return;
        }
        const reg = await navigator.serviceWorker.ready;
        const sub = await reg.pushManager.subscribe({
          userVisibleOnly: true,
          applicationServerKey: urlBase64ToUint8Array(pushConfig.publicKey),
        });
        const payload = toPayload(sub);
        if (!payload) throw new Error('订阅信息不完整');
        const res = await apiFetch('/api/push/subscribe', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-Auth-Token': auth.token },
          body: JSON.stringify(payload),
        });
        if (!res.ok) throw new Error('保存订阅失败');
        setPushState('on');
      }
    } catch {
      setMsg({ type: 'error', text: '通知设置失败，请重试' });
    } finally {
      setPushBusy(false);
    }
  }

  useEffect(() => {
    if (!auth) return;
    apiFetch('/api/auth/me', { headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token } })
      .then((r) => r.json())
      .then((d) => {
        if (d.avatar) setAvatar(d.avatar);
        if (d.username) setUsername(d.username);
      })
      .catch(() => {});
  }, [auth]);

  async function handleUsername() {
    if (!auth || !username.trim()) return;
    setLoading(true);
    setMsg(null);
    try {
      const res = await apiFetch('/api/users/profile/username', {
        method: 'PUT',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${auth.token}`,
          'X-Auth-Token': auth.token,
        },
        body: JSON.stringify({ username: username.trim() }),
      });
      const data = await res.json();
      if (!res.ok) {
        setMsg({ type: 'error', text: data.error });
        setLoading(false);
        return;
      }
      setAuth({ ...auth, username: data.username });
      setMsg({ type: 'ok', text: '用户名已更新' });
      setLoading(false);
    } catch {
      setMsg({ type: 'error', text: '网络错误' });
      setLoading(false);
    }
  }

  async function handleAvatar(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    if (!file || !auth) return;
    if (file.size > 500_000) {
      setMsg({ type: 'error', text: '图片过大，请选择 500KB 以内的图片' });
      return;
    }

    const reader = new FileReader();
    /* 读取失败（文件被移动/权限）时必须反馈，否则界面静默卡住、无任何提示。 */
    reader.onerror = () => {
      setMsg({ type: 'error', text: '读取图片失败，请重试' });
    };
    reader.onload = async () => {
      const base64 = reader.result as string;
      setLoading(true);
      setMsg(null);
      try {
        const res = await apiFetch('/api/users/profile/avatar', {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            Authorization: `Bearer ${auth.token}`,
            'X-Auth-Token': auth.token,
          },
          body: JSON.stringify({ avatar: base64 }),
        });
        const data = await res.json();
        if (!res.ok) {
          setMsg({ type: 'error', text: data.error });
        } else {
          setAvatar(base64);
          setMsg({ type: 'ok', text: '头像已更新' });
        }
        setLoading(false);
      } catch {
        setMsg({ type: 'error', text: '上传失败' });
        setLoading(false);
      }
    };
    reader.readAsDataURL(file);
  }

  async function handlePassword() {
    if (!auth) return;
    if (newPw.length < 4) {
      setMsg({ type: 'error', text: '新密码至少 4 个字符' });
      return;
    }
    setLoading(true);
    setMsg(null);
    try {
      const res = await apiFetch('/api/users/profile/password', {
        method: 'PUT',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${auth.token}`,
          'X-Auth-Token': auth.token,
        },
        body: JSON.stringify({ oldPassword: oldPw, newPassword: newPw }),
      });
      const data = await res.json();
      if (!res.ok) {
        setMsg({ type: 'error', text: data.error });
      } else {
        setMsg({ type: 'ok', text: '密码已更新' });
        setOldPw('');
        setNewPw('');
      }
      setLoading(false);
    } catch {
      setMsg({ type: 'error', text: '网络错误' });
      setLoading(false);
    }
  }

  const { resetServer } = useServer();

  return (
    <div className={styles.page}>
      <div className={styles.topbar}>
        <div className={styles.topbarInner}>
          <button className={styles.backBtn} onClick={() => navigate('/app/chat')} aria-label="返回">
            <ArrowLeftIcon />
          </button>
          <h1 className={styles.topbarTitle}>设置</h1>
        </div>
      </div>

      {msg && (
        <div className={`${styles.toast} ${msg.type === 'ok' ? styles.toastOk : styles.toastErr}`}>{msg.text}</div>
      )}

      <div className={styles.body}>
        {/* 服务器 */}
        <section className={styles.section}>
          <h2 className={styles.sectionTitle}>服务器</h2>
          <button type="button" className={styles.actionBtn} onClick={resetServer}>
            更换服务器
          </button>
          <p className={styles.sectionHint}>
            忘掉当前服务器地址并回到选择页——手输错地址后在这里自救，无需清除浏览器数据。
          </p>
        </section>

        {/* 外观 */}
        <section className={styles.section}>
          <h2 className={styles.sectionTitle}>外观</h2>
          <ThemeToggle variant="segmented" className={styles.themeField} />
          <p className={styles.sectionHint}>选择「跟随系统」时，将随操作系统在浅色与深色之间自动切换。</p>
        </section>

        {/* 通知（Web Push） */}
        <section className={styles.section}>
          <h2 className={styles.sectionTitle}>离线通知</h2>
          <div className={styles.row}>
            <button
              className={styles.btn}
              onClick={togglePush}
              disabled={pushBusy || pushState === 'checking' || pushState === 'unsupported'}
            >
              {pushState === 'on'
                ? '关闭消息通知'
                : pushState === 'unsupported'
                  ? '当前浏览器/服务器不支持'
                  : pushState === 'checking'
                    ? '检查中…'
                    : '开启消息通知'}
            </button>
          </div>
          <p className={styles.sectionHint}>
            开启后，即使关闭页面也能收到新消息提醒。通知只显示发送者名，不显示消息正文。
          </p>
        </section>

        {/* 端到端加密 */}
        <section className={styles.section}>
          <h2 className={styles.sectionTitle}>端到端加密</h2>
          <div className={styles.row}>
            <button className={styles.btn} onClick={enableE2ee} disabled={e2eeBusy || e2eeState === 'on'}>
              {e2eeState === 'on'
                ? '已启用（本设备持有私钥）'
                : e2eeState === 'checking'
                  ? '检查中…'
                  : '启用端到端加密'}
            </button>
          </div>
          <p className={styles.sectionHint}>
            启用后生成仅存于本设备的密钥对，服务端只保存公钥。开启后与新联系人自动协商加密会话。
            开启加密前已有的历史消息仍为明文。
          </p>
        </section>

        {/* 头像 */}
        <section className={styles.section}>
          <h2 className={styles.sectionTitle}>头像</h2>
          <div className={styles.avatarRow}>
            <div className={styles.avatar} onClick={() => fileInput.current?.click()}>
              {avatar ? (
                <img src={avatar} alt="头像" className={styles.avatarImg} />
              ) : (
                <span>{(auth?.nickname || auth?.username)?.charAt(0).toUpperCase()}</span>
              )}
              <div className={styles.avatarOverlay}>更换</div>
            </div>
            <div className={styles.avatarHint}>
              <span className={styles.avatarText}>点击头像上传新图片</span>
              <span className={styles.avatarText}>支持 JPEG / PNG，最大 500KB</span>
            </div>
            <input ref={fileInput} type="file" accept="image/*" onChange={handleAvatar} hidden />
          </div>
        </section>

        {/* 用户名 */}
        <section className={styles.section}>
          <h2 className={styles.sectionTitle}>用户名</h2>
          <div className={styles.field}>
            <label className={styles.label} htmlFor="set-username">
              登录用户名
            </label>
            <div className={styles.row}>
              <input
                id="set-username"
                className={styles.input}
                type="text"
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                placeholder="用户名"
              />
              <button className={styles.btn} onClick={handleUsername} disabled={loading || !username.trim()}>
                {loading ? '保存中…' : '保存'}
              </button>
            </div>
          </div>
        </section>

        {/* 密码 */}
        <section className={styles.section}>
          <h2 className={styles.sectionTitle}>修改密码</h2>
          <div className={styles.fieldStack}>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="set-oldpw">
                当前密码
              </label>
              <input
                id="set-oldpw"
                className={styles.input}
                type="password"
                value={oldPw}
                autoComplete="current-password"
                onChange={(e) => setOldPw(e.target.value)}
                placeholder="输入当前密码"
              />
            </div>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="set-newpw">
                新密码
              </label>
              <input
                id="set-newpw"
                className={styles.input}
                type="password"
                value={newPw}
                autoComplete="new-password"
                onChange={(e) => setNewPw(e.target.value)}
                placeholder="至少 4 个字符"
              />
            </div>
            <button className={styles.btn} onClick={handlePassword} disabled={loading || !oldPw || !newPw}>
              {loading ? '保存中…' : '修改密码'}
            </button>
          </div>
        </section>
      </div>
    </div>
  );
}
