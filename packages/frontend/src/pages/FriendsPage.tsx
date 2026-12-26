import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { ArrowLeftIcon, CheckIcon, DismissIcon } from '../components/Icons';
import { apiFetch } from '../config/apiClient';
import { useAuth } from '../context/AuthContext';
import type { UserDTO } from '../types';
import styles from './FriendsPage.module.css';

interface PendingRequest {
  id: number;
  fromUserId: number;
  fromUsername?: string;
  fromNickname?: string;
  createdAt?: string;
}

interface Props {
  /** 供「发消息」从资料卡/好友页直接开私聊（由 ChatPage 注入时使用）。 */
  onOpenChat?: (user: UserDTO) => void;
}

export default function FriendsPage({ onOpenChat }: Props) {
  const { auth } = useAuth();
  const navigate = useNavigate();
  const [tab, setTab] = useState<'收到' | '发出'>('收到');
  const [received, setReceived] = useState<PendingRequest[]>([]);
  const [sent, setSent] = useState<PendingRequest[]>([]);
  const [friends, setFriends] = useState<UserDTO[]>([]);
  const [error, setError] = useState('');

  const headers = useCallback(() => {
    const token = auth?.token;
    if (!token) return null;
    return { Authorization: `Bearer ${token}`, 'X-Auth-Token': token };
  }, [auth?.token]);

  const refresh = useCallback(async () => {
    const h = headers();
    if (!h) return;
    try {
      const [rRec, rSent, rFriends] = await Promise.all([
        apiFetch('/api/users/friend-requests/pending', { headers: h }),
        apiFetch('/api/users/friend-requests/sent', { headers: h }),
        apiFetch('/api/users/friends', { headers: h }),
      ]);
      if (rRec.ok) setReceived(await rRec.json());
      if (rSent.ok) setSent(await rSent.json());
      if (rFriends.ok) setFriends(await rFriends.json());
    } catch {
      setError('加载失败，请重试');
    }
  }, [headers]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  async function act(id: number, action: 'accept' | 'reject') {
    const h = headers();
    if (!h) return;
    try {
      const res = await apiFetch(`/api/users/friend-requests/${id}/${action}`, {
        method: 'POST',
        headers: h,
      });
      if (res.ok) await refresh();
      else setError((await res.json().catch(() => ({}))).error || '操作失败');
    } catch {
      setError('网络错误');
    }
  }

  function startChat(f: UserDTO) {
    if (onOpenChat) onOpenChat(f);
    else navigate('/app/chat');
  }

  const nameOf = (r: PendingRequest) => r.fromNickname || r.fromUsername || `用户 #${r.fromUserId}`;

  return (
    <div className={styles.page}>
      <header className={styles.topbar}>
        <button type="button" className={styles.backBtn} onClick={() => navigate('/app/chat')} aria-label="返回聊天">
          <ArrowLeftIcon size={18} />
        </button>
        <h1 className={styles.title}>新的朋友</h1>
      </header>

      {error && <div className={styles.error} role="alert">{error}</div>}

      <div className={styles.tabs} role="tablist" aria-label="好友申请类型">
        <button
          type="button"
          role="tab"
          aria-selected={tab === '收到'}
          className={`${styles.tab} ${tab === '收到' ? styles.tabActive : ''}`}
          onClick={() => setTab('收到')}
        >
          收到的申请{received.length > 0 && <span className={styles.count}>{received.length}</span>}
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === '发出'}
          className={`${styles.tab} ${tab === '发出' ? styles.tabActive : ''}`}
          onClick={() => setTab('发出')}
        >
          我发出的{sent.length > 0 && <span className={styles.count}>{sent.length}</span>}
        </button>
      </div>

      <div className={styles.list}>
        {tab === '收到' && (
          received.length === 0 ? (
            <div className={styles.empty}>暂无待处理的好友申请</div>
          ) : (
            received.map((r) => (
              <div key={r.id} className={styles.row}>
                <span className={styles.avatar}>{nameOf(r).charAt(0).toUpperCase()}</span>
                <div className={styles.rowBody}>
                  <span className={styles.rowName}>{nameOf(r)}</span>
                  <span className={styles.rowSub}>请求加你为好友</span>
                </div>
                <button type="button" className={styles.accept} onClick={() => act(r.id, 'accept')} aria-label={`接受 ${nameOf(r)}`}>
                  <CheckIcon size={16} />
                  同意
                </button>
                <button type="button" className={styles.reject} onClick={() => act(r.id, 'reject')} aria-label={`拒绝 ${nameOf(r)}`}>
                  <DismissIcon size={16} />
                  拒绝
                </button>
              </div>
            ))
          )
        )}

        {tab === '发出' && (
          sent.length === 0 ? (
            <div className={styles.empty}>没有待处理的发出申请</div>
          ) : (
            sent.map((r) => (
              <div key={r.id} className={styles.row}>
                <span className={styles.avatar}>{nameOf(r).charAt(0).toUpperCase()}</span>
                <div className={styles.rowBody}>
                  <span className={styles.rowName}>{nameOf(r)}</span>
                  <span className={styles.rowSub}>等待对方处理</span>
                </div>
                <span className={styles.pendingBadge}>待验证</span>
              </div>
            ))
          )
        )}
      </div>

      {tab === '收到' && friends.length > 0 && (
        <div className={styles.friendsSection}>
          <h2 className={styles.sectionTitle}>我的好友（{friends.length}）</h2>
          {friends.map((f) => (
            <button type="button" key={f.id} className={styles.friendRow} onClick={() => startChat(f)}>
              <span className={styles.avatar}>
                {(f.nickname || f.username).charAt(0).toUpperCase()}
                {f.online && <span className={styles.dot} aria-label="在线" />}
              </span>
              <span className={styles.rowName}>{f.nickname || f.username}</span>
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
