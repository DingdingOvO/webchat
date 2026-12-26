import { useMemo, useState } from 'react';
import {
  AtIcon,
  BellOffIcon,
  CheckIcon,
  ChevronRightIcon,
  LockIcon,
  MegaphoneIcon,
  PinIcon,
  SearchIcon,
  ShieldIcon,
  TrashIcon,
  XIcon,
} from './Icons';
import { useAuth } from '../context/AuthContext';
import type { Contact, UserDTO } from '../types';
import styles from './ChatInfoPanel.module.css';

/** 会话本地偏好（免打扰/置顶），localStorage 持久化。 */
export interface ConvPrefs {
  muted: boolean;
  pinned: boolean;
}

export function loadConvPrefs(convKey: string): ConvPrefs {
  try {
    const raw = localStorage.getItem(`webchat_pref:${convKey}`);
    if (raw) return { muted: false, pinned: false, ...JSON.parse(raw) };
  } catch {
    /* 隐私模式等 localStorage 不可用：回落默认 */
  }
  return { muted: false, pinned: false };
}

export function saveConvPrefs(convKey: string, prefs: ConvPrefs) {
  try {
    localStorage.setItem(`webchat_pref:${convKey}`, JSON.stringify(prefs));
  } catch {
    /* 存不了就只影响本次会话 */
  }
}

interface Props {
  /** 移动端全屏形态；桌面端为侧栏（宽度由外层控制）。 */
  variant: 'mobile' | 'desktop';
  contact: Contact;
  convKey: string;
  onClose: () => void;
  onSearchRecords: () => void;
  onClearHistory: () => void;
  onDeleteConversation: () => void;
  /** E2EE 会话是否已建立（私聊显示加密状态行）。 */
  e2eeActive: boolean;
  onToggleE2ee: () => void;
  /** @ 全体成员（群聊，仅群主可用时由调用方控制）。 */
  onMentionAll: () => void;
  prefs: ConvPrefs;
  onPrefsChange: (prefs: ConvPrefs) => void;
  /** 群成员数据（由 ChatPage 统一拉取，头部统计与面板共用；null=加载中）。 */
  members: UserDTO[] | null;
  membersError: string;
  /** 点击成员行 → 弹资料卡（加好友/发消息闭环）。 */
  onMemberClick?: (member: UserDTO) => void;
}

export default function ChatInfoPanel({
  variant,
  contact,
  convKey,
  onClose,
  onSearchRecords,
  onClearHistory,
  onDeleteConversation,
  e2eeActive,
  onToggleE2ee,
  onMentionAll,
  prefs,
  onPrefsChange,
  members,
  membersError,
  onMemberClick,
}: Props) {
  const { auth } = useAuth();
  void convKey; // 会话键暂不在面板内直接使用（父层已绑定）
  const [memberQuery, setMemberQuery] = useState('');
  const [confirming, setConfirming] = useState<null | 'clear' | 'delete'>(null);

  const isGroup = contact.type === 'group';
  const ownerId = isGroup ? contact.group?.ownerId : null;

  const onlineCount = useMemo(
    () => (members ?? []).filter((m) => m.online).length,
    [members],
  );

  const filteredMembers = useMemo(() => {
    if (!members) return null;
    const q = memberQuery.trim().toLowerCase();
    if (!q) return members;
    return members.filter(
      (m) =>
        (m.nickname || m.username).toLowerCase().includes(q) ||
        m.username.toLowerCase().includes(q),
    );
  }, [members, memberQuery]);

  function toggle(pref: 'muted' | 'pinned') {
    onPrefsChange({ ...prefs, [pref]: !prefs[pref] });
  }

  return (
    <aside
      className={`${styles.panel} ${variant === 'mobile' ? styles.mobile : styles.desktop}`}
      role="dialog"
      aria-label={`${contact.name} 聊天详情`}
    >
      <header className={styles.head}>
        <div
          className={`${styles.headAvatar} ${
            isGroup ? styles.headAvatarGroup : styles.headAvatarP2p
          }`}
        >
          {contact.name.charAt(0).toUpperCase()}
          {!isGroup && contact.user?.online && <span className={styles.headDot} />}
        </div>
        <div className={styles.headMeta}>
          <div className={styles.headName}>{contact.name}</div>
          <div className={styles.headSub}>
            {isGroup
              ? `${members ? members.length : (contact.group?.memberCount ?? '?')} 人${members ? ` · ${onlineCount} 人在线` : ''}`
              : contact.user?.online
                ? '在线'
                : '离线'}
          </div>
        </div>
        <button type="button" className={styles.closeBtn} onClick={onClose} aria-label="关闭详情" title="关闭（Esc）">
          <XIcon size={18} />
        </button>
      </header>

      <div className={styles.body}>
        {/* ===== 通用偏好 ===== */}
        <section className={styles.section}>
          <h3 className={styles.sectionTitle}>会话设置</h3>
          <button type="button" className={styles.row} onClick={() => toggle('muted')} aria-pressed={prefs.muted}>
            <BellOffIcon size={18} className={styles.rowIcon} />
            <span className={styles.rowLabel}>消息免打扰</span>
            <span className={styles.rowValue}>{prefs.muted ? '已开启' : '关闭'}</span>
            <span className={`${styles.switch} ${prefs.muted ? styles.switchOn : ''}`} aria-hidden="true">
              {prefs.muted && <CheckIcon size={12} />}
            </span>
          </button>
          <button type="button" className={styles.row} onClick={() => toggle('pinned')} aria-pressed={prefs.pinned}>
            <PinIcon size={18} className={styles.rowIcon} />
            <span className={styles.rowLabel}>置顶聊天</span>
            <span className={styles.rowValue}>{prefs.pinned ? '已置顶' : '未置顶'}</span>
            <span className={`${styles.switch} ${prefs.pinned ? styles.switchOn : ''}`} aria-hidden="true">
              {prefs.pinned && <CheckIcon size={12} />}
            </span>
          </button>
          <button type="button" className={styles.row} onClick={onSearchRecords}>
            <SearchIcon size={18} className={styles.rowIcon} />
            <span className={styles.rowLabel}>查找聊天记录</span>
            <ChevronRightIcon size={16} className={styles.rowChevron} />
          </button>
        </section>

        {/* ===== 私聊专属 ===== */}
        {!isGroup && (
          <section className={styles.section}>
            <h3 className={styles.sectionTitle}>加密与隐私</h3>
            <button type="button" className={styles.row} onClick={onToggleE2ee} aria-pressed={e2eeActive}>
              {e2eeActive ? <LockIcon size={18} className={styles.rowIcon} /> : <ShieldIcon size={18} className={styles.rowIcon} />}
              <span className={styles.rowLabel}>端到端加密</span>
              <span className={styles.rowValue}>{e2eeActive ? '已加密' : '未开启'}</span>
              <span className={`${styles.switch} ${e2eeActive ? styles.switchOn : ''}`} aria-hidden="true">
                {e2eeActive && <CheckIcon size={12} />}
              </span>
            </button>
          </section>
        )}

        {/* ===== 群聊专属 ===== */}
        {isGroup && (
          <section className={styles.section}>
            <h3 className={styles.sectionTitle}>群信息</h3>
            <div className={styles.rowStatic}>
              <span className={styles.rowLabel}>群主</span>
              <span className={styles.rowValue}>
                {members?.find((m) => m.id === ownerId)?.nickname ?? ownerId ?? '—'}
              </span>
            </div>
            {auth && ownerId === auth.userId && (
              <button type="button" className={styles.row} onClick={onMentionAll}>
                <MegaphoneIcon size={18} className={styles.rowIcon} />
                <span className={styles.rowLabel}>@全体成员</span>
                <AtIcon size={15} className={styles.rowChevron} />
              </button>
            )}
            <div className={styles.memberSearch}>
              <SearchIcon size={15} />
              <input
                type="text"
                placeholder="搜索成员"
                value={memberQuery}
                onChange={(e) => setMemberQuery(e.target.value)}
                aria-label="搜索群成员"
                className={styles.memberSearchInput}
              />
            </div>
            <div className={styles.memberList} role="list" aria-label="群成员">
              {membersError && <div className={styles.memberEmpty}>{membersError}</div>}
              {filteredMembers?.map((m) => (
                <button
                  type="button"
                  key={m.id}
                  className={styles.memberRow}
                  role="listitem"
                  onClick={() => onMemberClick?.(m)}
                  aria-label={`查看 ${m.nickname || m.username} 的资料卡`}
                >
                  <span className={styles.memberAvatar}>
                    {(m.nickname || m.username).charAt(0).toUpperCase()}
                    {m.online && <span className={styles.memberDot} />}
                  </span>
                  <span className={styles.memberName}>{m.nickname || m.username}</span>
                  {m.id === ownerId && <span className={styles.ownerBadge}>群主</span>}
                </button>
              ))}
              {filteredMembers && filteredMembers.length === 0 && !membersError && (
                <div className={styles.memberEmpty}>没有匹配的成员</div>
              )}
              {members === null && !membersError && <div className={styles.memberEmpty}>加载成员中…</div>}
            </div>
          </section>
        )}

        {/* ===== 危险区 ===== */}
        <section className={`${styles.section} ${styles.dangerSection}`}>
          <h3 className={styles.sectionTitle}>危险操作</h3>
          <button type="button" className={`${styles.row} ${styles.danger}`} onClick={() => setConfirming('clear')}>
            <TrashIcon size={18} className={styles.rowIcon} />
            <span className={styles.rowLabel}>清空聊天记录</span>
          </button>
          <button type="button" className={`${styles.row} ${styles.danger}`} onClick={() => setConfirming('delete')}>
            <XIcon size={18} className={styles.rowIcon} />
            <span className={styles.rowLabel}>删除会话</span>
          </button>
        </section>
      </div>

      {confirming && (
        <div className={styles.confirm} role="alertdialog" aria-modal="true" aria-label="确认危险操作">
          <div className={styles.confirmCard}>
            <p className={styles.confirmText}>
              {confirming === 'clear'
                ? `确定清空与「${contact.name}」的本地聊天记录？此操作不可恢复。`
                : `确定删除与「${contact.name}」的会话？本地记录与未读将一并清除。`}
            </p>
            <div className={styles.confirmActions}>
              <button type="button" className={styles.confirmCancel} onClick={() => setConfirming(null)}>
                取消
              </button>
              <button
                type="button"
                className={styles.confirmDanger}
                onClick={() => {
                  if (confirming === 'clear') onClearHistory();
                  else onDeleteConversation();
                  setConfirming(null);
                }}
              >
                {confirming === 'clear' ? '清空' : '删除'}
              </button>
            </div>
          </div>
        </div>
      )}
    </aside>
  );
}
