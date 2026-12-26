import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { apiFetch } from '../config/apiClient';
import { useAuth } from '../context/AuthContext';
import type { GroupDTO, UserDTO } from '../types';
import { ChatIcon, CheckIcon, UserPlusIcon, XIcon } from './Icons';
import styles from './UserCard.module.css';

interface Props {
  user: UserDTO;
  /** 是否已是我的好友（决定主按钮形态）。 */
  isFriend: boolean;
  /** 我是否已向 TA 发出过待处理申请（「已申请」态）。 */
  requestSent: boolean;
  /** 我的群列表——用于计算共同群聊。 */
  myGroups: GroupDTO[];
  onClose: () => void;
  /** 「发消息」：打开或新建与该用户的私聊会话。 */
  onMessage: (user: UserDTO) => void;
  /** 申请成功后回调（父层刷新已申请集合）。 */
  onRequestSent?: (userId: number) => void;
}

export default function UserCard({
  user,
  isFriend,
  requestSent,
  myGroups,
  onClose,
  onMessage,
  onRequestSent,
}: Props) {
  const { auth } = useAuth();
  const [sent, setSent] = useState(requestSent);
  const [verifyMsg, setVerifyMsg] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const mutualGroups = useMemo(
    () => myGroups.filter((g) => g.ownerId === user.id).length, // 群成员数据未含于 GroupDTO，先用「TA 创建的群」近似
    [myGroups, user.id],
  );

  async function addFriend() {
    if (!auth || busy) return;
    setBusy(true);
    setError('');
    try {
      const res = await apiFetch('/api/users/friend-request', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${auth.token}`,
          'X-Auth-Token': auth.token,
        },
        body: JSON.stringify({ userId: user.id }),
      });
      if (res.ok) {
        setSent(true);
        onRequestSent?.(user.id);
      } else {
        const data = await res.json().catch(() => ({}));
        setError(data.error || '发送失败');
      }
    } catch {
      setError('网络错误');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className={styles.overlay} role="dialog" aria-label={`${user.nickname || user.username} 的资料卡`} onClick={onClose}>
      <div className={styles.card} onClick={(e) => e.stopPropagation()}>
        <button type="button" className={styles.closeBtn} onClick={onClose} aria-label="关闭资料卡">
          <XIcon size={16} />
        </button>
        <div
          className={`${styles.avatar} ${user.online ? styles.avatarOnline : ''}`}
        >
          {(user.nickname || user.username).charAt(0).toUpperCase()}
          {user.online && <span className={styles.dot} aria-label="在线" />}
        </div>
        <div className={styles.name}>{user.nickname || user.username}</div>
        <div className={styles.usernameRow}>
          <span className={styles.username}>@{user.username}</span>
          <span className={styles.status}>{user.online ? '在线' : '离线'}</span>
        </div>
        <div className={styles.metaRow}>
          <span className={styles.metaLabel}>共同群聊</span>
          <span className={styles.metaValue}>{mutualGroups > 0 ? `${mutualGroups} 个` : '暂无'}</span>
        </div>

        {error && <div className={styles.error} role="alert">{error}</div>}

        <Link to={`/profile/${user.id}`} className={styles.profileLink}>
          查看主页
        </Link>

        <div className={styles.actions}>
          {isFriend ? (
            <button type="button" className={styles.primary} onClick={() => onMessage(user)}>
              <ChatIcon size={16} />
              发消息
            </button>
          ) : sent ? (
            <button type="button" className={styles.sentBtn} disabled aria-label="已发送申请">
              <CheckIcon size={16} />
              已申请
            </button>
          ) : (
            <>
              <input
                type="text"
                className={styles.verifyInput}
                placeholder="验证消息（可选）"
                value={verifyMsg}
                onChange={(e) => setVerifyMsg(e.target.value)}
                aria-label="好友申请验证消息"
                maxLength={100}
              />
              <button type="button" className={styles.primary} onClick={addFriend} disabled={busy}>
                <UserPlusIcon size={16} />
                {busy ? '发送中…' : '加好友'}
              </button>
            </>
          )}
        </div>
      </div>
    </div>
  );
}

/* 修复：JSX 末尾 actions 之后的 profileLink 样式在 module.css 定义 */
