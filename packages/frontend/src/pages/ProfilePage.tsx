import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ArrowLeftIcon, CheckIcon, EditIcon, LockIcon, ChatIcon, UserPlusIcon } from '../components/Icons';
import { apiFetch } from '../config/apiClient';
import { useAuth } from '../context/AuthContext';
import type { GroupDTO, UserDTO } from '../types';
import styles from './ProfilePage.module.css';

interface PublicProfile {
  id: number;
  nickname: string | null;
  avatar: string | null;
  signature: string | null;
  online: boolean;
}

export default function ProfilePage() {
  const { userId } = useParams();
  const { auth } = useAuth();
  const navigate = useNavigate();
  const [profile, setProfile] = useState<PublicProfile | null>(null);
  const [error, setError] = useState('');
  const [friends, setFriends] = useState<UserDTO[]>([]);
  const [groups, setGroups] = useState<GroupDTO[]>([]);
  const [editingSig, setEditingSig] = useState(false);
  const [sigDraft, setSigDraft] = useState('');
  const [saveMsg, setSaveMsg] = useState('');

  const isMe = auth && String(auth.userId) === userId;
  const headers = auth
    ? { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token }
    : undefined;

  useEffect(() => {
    if (!userId || !auth) return;
    let cancelled = false;
    (async () => {
      try {
        const [pRes, fRes, gRes] = await Promise.all([
          apiFetch(`/api/users/${userId}/profile`, { headers }),
          apiFetch('/api/users/friends', { headers }),
          apiFetch('/api/groups', { headers }),
        ]);
        if (cancelled) return;
        if (pRes.ok) setProfile(await pRes.json());
        else setError((await pRes.json().catch(() => ({}))).error || '资料加载失败');
        if (fRes.ok) setFriends(await fRes.json());
        if (gRes.ok) setGroups(await gRes.json());
      } catch {
        if (!cancelled) setError('网络错误');
      }
    })();
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 按 userId 加载
  }, [userId, auth?.token]);

  async function saveSignature() {
    if (!auth || !userId) return;
    try {
      const res = await apiFetch(`/api/users/${userId}/signature`, {
        method: 'PUT',
        headers: { ...headers, 'Content-Type': 'application/json' },
        body: JSON.stringify({ signature: sigDraft.trim() || null }),
      });
      if (res.ok) {
        setProfile((prev) => (prev ? { ...prev, signature: sigDraft.trim() || null } : prev));
        setEditingSig(false);
        setSaveMsg('已保存');
        setTimeout(() => setSaveMsg(''), 2000);
      } else {
        setSaveMsg((await res.json().catch(() => ({}))).error || '保存失败');
      }
    } catch {
      setSaveMsg('网络错误');
    }
  }

  const mutualGroups = profile ? groups.filter((g) => g.ownerId === profile.id) : [];
  const isFriend = profile ? friends.some((f) => f.id === profile.id) : false;

  if (error && !profile) {
    return (
      <div className={styles.page}>
        <button type="button" className={styles.back} onClick={() => navigate(-1)}>
          <ArrowLeftIcon size={18} />
        </button>
        <div className={styles.errorState}>{error}</div>
      </div>
    );
  }

  return (
    <div className={styles.page}>
      <header className={styles.topbar}>
        <button type="button" className={styles.back} onClick={() => navigate(-1)} aria-label="返回">
          <ArrowLeftIcon size={18} />
        </button>
        <h1 className={styles.title}>{isMe ? '我的主页' : '个人主页'}</h1>
      </header>

      {profile && (
        <div className={styles.body}>
          <div className={styles.hero}>
            {profile.avatar ? (
              <img className={styles.avatarImg} src={profile.avatar} alt="头像" />
            ) : (
              <span className={styles.avatarFallback}>
                {(profile.nickname || `用户${profile.id}`).charAt(0).toUpperCase()}
              </span>
            )}
            <span className={`${styles.presence} ${profile.online ? styles.presenceOn : ''}`} aria-label={profile.online ? '在线' : '离线'} />
            <div className={styles.heroMeta}>
              <div className={styles.nickname}>{profile.nickname || `用户 ${profile.id}`}</div>
              <div className={styles.presenceText}>{profile.online ? '在线' : '离线'}</div>
            </div>
          </div>

          <section className={styles.section}>
            <div className={styles.sectionHead}>
              <h2 className={styles.sectionTitle}>个性签名</h2>
              {isMe && !editingSig && (
                <button type="button" className={styles.smallBtn} onClick={() => { setSigDraft(profile.signature ?? ''); setEditingSig(true); }} aria-label="编辑签名">
                  <EditIcon size={14} />
                </button>
              )}
            </div>
            {editingSig ? (
              <div className={styles.sigEdit}>
                <input
                  className={styles.sigInput}
                  value={sigDraft}
                  onChange={(e) => setSigDraft(e.target.value)}
                  maxLength={60}
                  placeholder="写点什么介绍自己（60 字内）"
                  aria-label="个性签名"
                />
                <button type="button" className={styles.saveBtn} onClick={saveSignature}>
                  <CheckIcon size={14} /> 保存
                </button>
                <button type="button" className={styles.cancelBtn} onClick={() => setEditingSig(false)}>
                  取消
                </button>
              </div>
            ) : (
              <p className={styles.signature}>{profile.signature || '还没有签名'}</p>
            )}
            {saveMsg && <span className={styles.saveMsg}>{saveMsg}</span>}
          </section>

          <section className={styles.section}>
            <h2 className={styles.sectionTitle}>共同群聊</h2>
            {mutualGroups.length > 0 ? (
              mutualGroups.map((g) => (
                <div key={g.id} className={styles.groupRow}>
                  <span className={styles.groupAvatar}>{g.name.charAt(0).toUpperCase()}</span>
                  <span className={styles.groupName}>{g.name}</span>
                  <span className={styles.groupCount}>{g.memberCount} 人</span>
                </div>
              ))
            ) : (
              <p className={styles.emptyRow}>暂无共同群聊</p>
            )}
          </section>

          <section className={styles.section}>
            <h2 className={styles.sectionTitle}>操作</h2>
            {isMe ? (
              <div className={styles.actionList}>
                <Link to="/app/settings" className={styles.actionRow}>
                  <EditIcon size={16} /> 编辑资料（昵称 / 头像 / 密码）
                </Link>
                <div className={styles.actionRow}>
                  <LockIcon size={16} /> 端到端加密密钥在设备本地（详见设置页安全区）
                </div>
              </div>
            ) : (
              <div className={styles.actionList}>
                {isFriend ? (
                  <button
                    type="button"
                    className={styles.primaryAction}
                    onClick={() => navigate(`/app/chat?to=${profile.id}`)}
                  >
                    <ChatIcon size={16} /> 发消息
                  </button>
                ) : (
                  <button type="button" className={styles.primaryAction} onClick={() => navigate('/app/friends')}>
                    <UserPlusIcon size={16} /> 去加好友
                  </button>
                )}
              </div>
            )}
          </section>
        </div>
      )}
    </div>
  );
}
