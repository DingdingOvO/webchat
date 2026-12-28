import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams, useNavigate } from 'react-router-dom';
import { hueIndex } from '../components/avatarHue';
import ChatInfoPanel, { loadConvPrefs, saveConvPrefs, type ConvPrefs } from '../components/ChatInfoPanel';
import UserCard from '../components/UserCard';
import CreateGroupModal from '../components/CreateGroupModal';
import { buildContacts, buildConversations } from '../components/conversations';
import {
  AddIcon,
  ArrowLeftIcon,
  BellIcon,
  BellOffIcon,
  ChatIcon,
  CheckmarkIcon,
  DismissIcon,
  ImageIcon,
  MoreHorizontalIcon,
  PinIcon,
  SearchIcon,
  SendIcon,
  SignOutIcon,
} from '../components/Icons';
import { MessageList } from '../components/MessageList';
import MessageSearchPanel from '../components/MessageSearchPanel';
import ThemeToggle from '../components/ThemeToggle';
import { formatTime, toMillis } from '../components/time';
import { apiFetch } from '../config/apiClient';
import { useAuth } from '../context/AuthContext';
import { useE2ee } from '../context/E2eeContext';
import { useWs } from '../context/WebSocketContext';
import { useE2eeDecrypt } from '../hooks/useE2eeDecrypt';
import { useIsMobile } from '../hooks/useIsMobile';
import type { Contact, GroupDTO, MessageDTO, UserDTO } from '../types';

import styles from './ChatPage.module.css';

/* ============ Inner (with WebSocket) ============ */

interface PendingRequest {
  id: number;
  fromUserId: number;
  fromNickname?: string;
  fromUsername?: string;
  status: string;
}

function ChatPageInner() {
  const navigate = useNavigate();
  const { auth, logout } = useAuth();
  const { connected, connectionEpoch, subscribe, send: wsSend } = useWs();
  const userId = auth?.userId ?? 0;
  const isMobile = useIsMobile();

  /* state */
  const [friends, setFriends] = useState<UserDTO[]>([]);
  const [groups, setGroups] = useState<GroupDTO[]>([]);
  const [contacts, setContacts] = useState<Contact[]>([]);
  const [convMessages, setConvMessages] = useState<Map<string, MessageDTO[]>>(new Map());
  const [unreadMap, setUnreadMap] = useState<Map<string, number>>(new Map());
  const [pendingRequests, setPendingRequests] = useState<PendingRequest[]>([]);
  const [tab, setTab] = useState<'消息' | '联系人'>('消息');
  const [searchQuery, setSearchQuery] = useState('');
  const [searchResults, setSearchResults] = useState<UserDTO[]>([]);
  const [searchError, setSearchError] = useState('');
  const [showGroupModal, setShowGroupModal] = useState(false);
  const [activeConvKey, setActiveConvKey] = useState<string | null>(null);
  const [inputText, setInputText] = useState('');
  /* 图片上传中：composer 显示上传态，输入/发送冻结。 */
  const [imageUploading, setImageUploading] = useState(false);
  /* 编辑中：进入编辑态（气泡变输入框）的消息 id */
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingText, setEditingText] = useState('');
  /* 聊天详情（···）：移动端全屏 / 桌面右侧栏 */
  const [showInfo, setShowInfo] = useState(false);
  /* 会话本地偏好（免打扰/置顶）与群成员（头部统计与详情面板共用一次拉取） */
  const [convPrefsMap, setConvPrefsMap] = useState<Map<string, ConvPrefs>>(new Map());
  const [groupMembers, setGroupMembers] = useState<UserDTO[] | null>(null);
  const [groupMembersError, setGroupMembersError] = useState('');
  /* 资料卡（点群成员/私聊会话头像弹出）与我已发出的申请集合（卡上显示「已申请」） */
  const [cardUser, setCardUser] = useState<UserDTO | null>(null);
  const [sentRequestIds, setSentRequestIds] = useState<Set<number>>(new Set());
  /* @ 提及：composer 候选面板（群聊输入 @ 触发）与「有人@我」聚合面板 */
  const [mentionPicker, setMentionPicker] = useState<{ query: string; index: number } | null>(null);
  const [mentionPanel, setMentionPanel] = useState(false);
  const [mentionMsgs, setMentionMsgs] = useState<MessageDTO[]>([]);
  const [showChat, setShowChat] = useState(false);
  /* 会话内消息搜索面板开关 */
  const [showMessageSearch, setShowMessageSearch] = useState(false);
  const [dataLoading, setDataLoading] = useState(true);
  const [messageLoading, setMessageLoading] = useState(false);
  /* 正在输入的会话键集合：由 typing 帧驱动，各自独立超时。
     旧实现是单槽位 string——两个会话同时输入时互相覆盖，只显示最后那个。 */
  const [typingConvs, setTypingConvs] = useState<Set<string>>(new Set());
  const typingTimers = useRef<Map<string, ReturnType<typeof setTimeout>>>(new Map());
  const lastTypingSent = useRef(0);
  /* 搜索防抖：300ms 内的连续击键只发最后一次；过期请求用递增序号丢弃，避免旧响应覆盖新结果。 */
  const searchDebounce = useRef<ReturnType<typeof setTimeout> | null>(null);
  const searchSeq = useRef(0);
  /* 图片选择 input（隐藏，点按钮触发） */
  const imageInputRef = useRef<HTMLInputElement>(null);
  /* 文件选择 input（隐藏，点按钮触发） */
  const fileInputRef = useRef<HTMLInputElement>(null);

  /* ---- load initial data ---- */
  useEffect(() => {
    if (!auth) return;
    (async () => {
      setDataLoading(true);
      try {
        const [fRes, gRes, pRes] = await Promise.all([
          apiFetch('/api/users/friends', {
            headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
          }),
          apiFetch('/api/groups', { headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token } }),
          apiFetch('/api/users/friend-requests/pending', {
            headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
          }),
        ]);
        if (!fRes.ok || !gRes.ok) return;
        const fData: UserDTO[] = await fRes.json();
        const gData: GroupDTO[] = await gRes.json();
        const pData: PendingRequest[] = await (pRes.ok ? pRes.json() : []);
        setFriends(fData);
        setGroups(gData);
        setPendingRequests(pData);
        setContacts(buildContacts(fData, gData, userId));
      } catch (_err) {
        /* 首屏加载失败时保持空列表，不阻塞界面 */
      } finally {
        setDataLoading(false);
      }
    })();
  }, [auth, userId]);

  /* ---- 挂载时拉「我发出的申请」——资料卡的「已申请」态与新的朋友页共用 ---- */
  useEffect(() => {
    if (!auth) return;
    (async () => {
      try {
        const res = await apiFetch('/api/users/friend-requests/sent', {
          headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
        });
        if (!res.ok) return;
        const data: { toUserId?: number; fromUserId?: number }[] = await res.json();
        setSentRequestIds(new Set(data.map((r) => r.toUserId ?? r.fromUserId ?? 0)));
      } catch {
        /* 拉不到就当无发出申请（卡上仍可点加好友） */
      }
    })();
  }, [auth]);

  /* ---- 挂载时拉一次 @我聚合（「有人@我」入口仅在有内容时出现） ---- */
  useEffect(() => {
    void fetchMentions();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 挂载一次
  }, [auth?.token]);

  /* ---- 挂载时从服务端回填未读徽标 ----
     此前徽标是纯前端会话态，刷新页面即全丢，而服务端 Redis 里的计数仍在累积。 */
  useEffect(() => {
    if (!auth) return;
    (async () => {
      try {
        const res = await apiFetch('/api/chat/unread', {
          headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
        });
        if (!res.ok) return;
        const counts: Record<string, number> = await res.json();
        setUnreadMap((prev) => {
          const n = new Map(prev);
          for (const [key, count] of Object.entries(counts)) n.set(key, count);
          return n;
        });
      } catch {
        /* 回填失败不阻塞 */
      }
    })();
  }, [auth]);

  /* ---- prefetch conversation list ----
     会话列表由「已加载消息」派生，但初始不会预取任何历史消息，
     导致进入应用后「消息」标签始终为空（联系人/群组明明存在）。
     这里在拿到联系人与群组后，批量拉取各会话最近消息，填充列表。
     依赖用「会话键拼接串」而非 contacts 数组引用：presence 帧会不断替换 contacts 引用，
     若依赖引用，任一好友上线/下线都会把全部会话历史重拉一遍（N 个请求的风暴）。 */
  const contactKeys = contacts.map((c) => c.key).join('|');
  useEffect(() => {
    if (!auth || contactKeys === '') return;
    let cancelled = false;
    (async () => {
      const results = await Promise.all(
        contacts.map(async (c) => {
          try {
            const res = await apiFetch(`/api/chat/messages?convKey=${encodeURIComponent(c.key)}`, {
              headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
            });
            if (!res.ok) return [c.key, [] as MessageDTO[]] as const;
            const data: MessageDTO[] = await res.json();
            return [c.key, data] as const;
          } catch {
            return [c.key, [] as MessageDTO[]] as const;
          }
        }),
      );
      if (cancelled) return;
      setConvMessages((prev) => {
        const n = new Map(prev);
        for (const [key, fetched] of results) {
          if (fetched.length === 0) continue;
          const existing = n.get(key) || [];
          /* 按 id 去重合并，再按时间排序。
             旧写法用 `msgs.length >= existing.length` 做门槛并直接把 fetched 放前面，
             有两个问题：
             1) 若期间 WebSocket 已推来更多消息（existing 更长），整个合并会被跳过，
                拉到的历史被丢弃；
             2) 拼接顺序不保证时间序，可能出现较新消息排在较旧消息之前。 */
          const byId = new Map<string, MessageDTO>();
          for (const m of fetched) if (m?.id) byId.set(m.id, m);
          for (const m of existing) if (m?.id) byId.set(m.id, m);
          const merged = [...byId.values()].sort((a, b) => toMillis(a.createdAt) - toMillis(b.createdAt));
          n.set(key, merged);
        }
        return n;
      });
    })();
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 依赖是稳定原语（键串），contacts 经闭包读取
  }, [auth, contactKeys]);

  /* ---- load messages ---- */
  const loadMessages = useCallback(
    async (convKey: string) => {
      if (!auth) return;
      setMessageLoading(true);
      try {
        const res = await apiFetch(`/api/chat/messages?convKey=${encodeURIComponent(convKey)}`, {
          headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
        });
        if (!res.ok) {
          return;
        }
        const text = await res.text();
        let data: MessageDTO[];
        try {
          data = JSON.parse(text);
        } catch {
          return;
        }
        setConvMessages((prev) => {
          const n = new Map(prev);
          /* 同样按 id 合并而不是直接覆盖：
             拉取期间 WebSocket 可能已推来新消息，直接 set 会把它们冲掉。 */
          const existing = n.get(convKey) || [];
          const byId = new Map<string, MessageDTO>();
          for (const m of data) if (m?.id) byId.set(m.id, m);
          for (const m of existing) if (m?.id) byId.set(m.id, m);
          n.set(
            convKey,
            [...byId.values()].sort((a, b) => toMillis(a.createdAt) - toMillis(b.createdAt)),
          );
          return n;
        });
      } catch (_err) {
        /* 拉取失败保持原内容 */
      } finally {
        setMessageLoading(false);
      }
    },
    [auth],
  );

  useEffect(() => {
    if (activeConvKey) {
      loadMessages(activeConvKey);
      setUnreadMap((prev) => {
        const n = new Map(prev);
        n.set(activeConvKey, 0);
        return n;
      });
      wsSend({ type: 'read', conversationKey: activeConvKey });
      // 会话偏好（免打扰/置顶）与本地缓存合并
      setConvPrefsMap((prev) => {
        if (prev.has(activeConvKey)) return prev;
        const n = new Map(prev);
        n.set(activeConvKey, loadConvPrefs(activeConvKey));
        return n;
      });
    }
  }, [activeConvKey, loadMessages, wsSend]);

  /* 群会话的成员列表（头部「N 人 · M 在线」与详情面板共用一次拉取，按群缓存） */
  const groupMembersCache = useRef<Map<number, UserDTO[]>>(new Map());
  useEffect(() => {
    if (!auth || !activeConvKey || !activeConvKey.startsWith('group:')) return;
    const gid = parseInt(activeConvKey.replace('group:', ''), 10);
    if (groupMembersCache.current.has(gid)) {
      setGroupMembers(groupMembersCache.current.get(gid) ?? null);
      setGroupMembersError('');
      return;
    }
    let cancelled = false;
    (async () => {
      try {
        const res = await apiFetch(`/api/groups/${gid}/members`, {
          headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
        });
        if (!res.ok) {
          if (!cancelled) setGroupMembersError(res.status === 403 ? '仅群成员可查看' : `加载失败 ${res.status}`);
          return;
        }
        const data: UserDTO[] = await res.json();
        if (!cancelled) {
          groupMembersCache.current.set(gid, data);
          setGroupMembers(data);
          setGroupMembersError('');
        }
      } catch {
        if (!cancelled) setGroupMembersError('网络错误');
      }
    })();
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 成员按群缓存
  }, [activeConvKey, auth?.token]);

  /* Esc 关闭聊天详情（桌面侧栏/移动全屏） */
  useEffect(() => {
    if (!showInfo) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setShowInfo(false);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [showInfo]);

  const activePrefs: ConvPrefs = activeConvKey
    ? convPrefsMap.get(activeConvKey) ?? { muted: false, pinned: false }
    : { muted: false, pinned: false };

  function handlePrefsChange(next: ConvPrefs) {
    if (!activeConvKey) return;
    saveConvPrefs(activeConvKey, next);
    setConvPrefsMap((prev) => {
      const n = new Map(prev);
      n.set(activeConvKey, next);
      return n;
    });
  }

  function handleClearHistory() {
    if (!activeConvKey) return;
    setConvMessages((prev) => {
      const n = new Map(prev);
      n.delete(activeConvKey);
      return n;
    });
    setUnreadMap((prev) => {
      const n = new Map(prev);
      n.delete(activeConvKey);
      return n;
    });
  }

  function handleDeleteConversation() {
    handleClearHistory();
    setShowInfo(false);
    if (isMobile) goBack();
    setActiveConvKey(null);
  }

  /* ---- 断线重连后重拉当前会话 ----
     断线窗口内服务端不会补推消息，若不主动重拉，窗口内的消息要等刷新/切会话才出现。 */
  useEffect(() => {
    if (connectionEpoch > 1 && activeConvKey) {
      loadMessages(activeConvKey);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 仅在 epoch 变化时补偿
  }, [connectionEpoch]);

  /* ---- WebSocket subscriptions ---- */
  useEffect(() => {
    const unsub1 = subscribe('message', (msg) => {
      try {
        const data = (msg as { data?: MessageDTO }).data;
        if (!data || typeof data.senderId !== 'number') return;
        const convKey =
          data.type === 'P2P'
            ? `p2p:${Math.min(data.senderId, data.receiverId!)}:${Math.max(data.senderId, data.receiverId!)}`
            : `group:${data.receiverId}`;
        setConvMessages((prev) => {
          const n = new Map(prev);
          const list = n.get(convKey) || [];
          if (!list.some((m) => m.id === data.id)) n.set(convKey, [...list, data]);
          return n;
        });
        if (convKey !== activeConvKey && data.senderId !== userId) {
          setUnreadMap((prev) => {
            const n = new Map(prev);
            n.set(convKey, (n.get(convKey) || 0) + 1);
            return n;
          });
        } else if (convKey === activeConvKey && data.senderId !== userId) {
          /* 正在看着这个会话时收到新消息：立即发已读回执，服务端未读与对方状态保持同步。
             此前 read 只在「切换会话」时发出，盯着屏幕聊天时未读数永远不更新。 */
          wsSend({ type: 'read', conversationKey: convKey });
        }
        /* 收到陌生群的消息：别人建的群本地还没加载（群组列表只在首屏拉），
           会话列表会显示成裸键「group:34」。发现即补拉群组列表。 */
        if (convKey.startsWith('group:') && !contacts.some((c) => c.key === convKey)) {
          const token = auth?.token;
          if (!token) return;
          apiFetch('/api/groups', {
            headers: { Authorization: `Bearer ${token}`, 'X-Auth-Token': token },
          })
            .then((res) => (res.ok ? res.json() : null))
            .then((gData: GroupDTO[] | null) => {
              if (gData) {
                setGroups(gData);
                setContacts((prev) => {
                  /* 只补缺失的群：已有的 p2p/群不重建引用（presence 更新会即时丢失）。 */
                  const knownKeys = new Set(prev.map((c) => c.key));
                  const missing = gData.filter((g) => !knownKeys.has(`group:${g.id}`));
                  return missing.length ? [...prev, ...buildContacts([], missing, userId)] : prev;
                });
              }
            })
            .catch(() => {});
        }
      } catch (_err) {
        /* 忽略格式异常的消息 */
      }
    });

    const unsubRead = subscribe('message-read', (msg) => {
      try {
        const data = (msg as { data?: { userId: number; conversationKey: string } }).data;
        if (!data || data.userId !== userId || !data.conversationKey) return;
        /* 多端同步：自己另一端已读 → 本端徽标同步清零（事件来自 user: 自己频道） */
        setUnreadMap((prev) => {
          if (!prev.has(data.conversationKey)) return prev;
          const n = new Map(prev);
          n.delete(data.conversationKey);
          return n;
        });
      } catch {
        /* 忽略格式异常 */
      }
    });

    const unsubEdit = subscribe('message-edited', (msg) => {
      try {
        const data = (msg as { data?: { id: string; conversationKey: string; content: string } }).data;
        if (!data || !data.id || !data.conversationKey) return;
        setConvMessages((prev) => {
          const n = new Map(prev);
          const list = n.get(data.conversationKey) || [];
          n.set(
            data.conversationKey,
            list.map((m) => (m.id === data.id ? { ...m, content: data.content, edited: true } : m)),
          );
          return n;
        });
      } catch {
        /* 忽略格式异常 */
      }
    });

    const unsubRecall = subscribe('message-recalled', (msg) => {
      try {
        const data = (msg as { data?: { id: string; conversationKey: string } }).data;
        if (!data || !data.id || !data.conversationKey) return;
        setConvMessages((prev) => {
          const n = new Map(prev);
          const list = n.get(data.conversationKey) || [];
          n.set(
            data.conversationKey,
            list.map((m) => (m.id === data.id ? { ...m, recalled: true, content: '' } : m)),
          );
          return n;
        });
      } catch {
        /* 忽略格式异常 */
      }
    });

    const unsub2 = subscribe('presence', (msg) => {
      const data = msg.data as { userId: number; online: boolean };
      if (!data) return;
      setFriends((prev) => prev.map((f) => (f.id === data.userId ? { ...f, online: data.online } : f)));
      /* 聊天头部显示的是 activeContact.user.online（来自 contacts），
         它是首屏从 friends 复制出来的独立对象。只更新 friends 不会同步到这里，
         导致对方上线/离线时顶部状态一直是旧的。这里一并同步。 */
      setContacts((prev) =>
        prev.map((c) =>
          c.type === 'p2p' && c.user?.id === data.userId ? { ...c, user: { ...c.user, online: data.online } } : c,
        ),
      );
    });

    const unsub3 = subscribe('typing', (msg) => {
      const data = msg.data as { conversationKey: string; userId: number };
      if (!data || data.userId === userId || !data.conversationKey) return;
      const conv = data.conversationKey;
      setTypingConvs((prev) => {
        const n = new Set(prev);
        n.add(conv);
        return n;
      });
      // 每个会话独立的 5 秒超时（后端 Redis 键 TTL 为 10 秒，前端取一半更跟手）。
      const oldTimer = typingTimers.current.get(conv);
      if (oldTimer) clearTimeout(oldTimer);
      typingTimers.current.set(
        conv,
        setTimeout(() => {
          setTypingConvs((prev) => {
            const n = new Set(prev);
            n.delete(conv);
            return n;
          });
          typingTimers.current.delete(conv);
        }, 5000),
      );
    });

    return () => {
      unsub1();
      unsubRead();
      unsubEdit();
      unsubRecall();
      unsub2();
      unsub3();
      typingTimers.current.forEach((t) => clearTimeout(t));
      typingTimers.current.clear();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- wsSend 稳定；activeConvKey 需要最新值而非重订阅
  }, [subscribe, activeConvKey, userId, wsSend]);

  /* ---- actions ---- */
  /* 搜索输入直接驱动请求会每键一发：300ms 防抖合并击键，过期响应按序号丢弃
     （快速输入 ab→abc 时 ab 的迟到响应不得覆盖 abc 的结果）。 */
  function handleSearch(q: string) {
    setSearchQuery(q);
    setSearchError('');
    if (searchDebounce.current) clearTimeout(searchDebounce.current);
    if (!q.trim() || !auth) {
      setSearchResults([]);
      return;
    }
    searchDebounce.current = setTimeout(async () => {
      const seq = ++searchSeq.current;
      try {
        const res = await apiFetch(`/api/users/search?q=${encodeURIComponent(q.trim())}`, {
          headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
        });
        if (seq !== searchSeq.current) return; // 已有更新的输入，丢弃过期响应
        if (!res.ok) {
          setSearchResults([]);
          return;
        }
        const data: UserDTO[] = await res.json();
        if (seq !== searchSeq.current) return;
        setSearchResults(data.filter((u) => u.id !== userId));
      } catch {
        if (seq === searchSeq.current) setSearchResults([]);
      }
    }, 300);
  }

  async function addFriend(id: number) {
    if (!auth) return;
    try {
      const res = await apiFetch('/api/users/friend-request', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${auth.token}`,
          'X-Auth-Token': auth.token,
        },
        body: JSON.stringify({ userId: id }),
      });
      if (res.ok) {
        setSearchResults((prev) => prev.filter((u) => u.id !== id));
      } else {
        const data = await res.json().catch(() => ({}));
        setSearchError(data.error || '添加失败');
      }
    } catch {
      setSearchError('网络错误');
    }
  }

  async function handleRequestAction(id: number, action: 'accept' | 'reject') {
    if (!auth) return;
    try {
      const res = await apiFetch(`/api/users/friend-requests/${id}/${action}`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
      });
      if (res.ok) {
        setPendingRequests((prev) => prev.filter((r) => r.id !== id));
        const fRes = await apiFetch('/api/users/friends', {
          headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
        });
        if (fRes.ok) {
          const updated: UserDTO[] = await fRes.json();
          setFriends(updated);
          /* 接受好友后必须重建 contacts：消息 tab 的会话入口与点开聊天都以它为准。
             旧写法只更新 friends，导致新好友要刷新页面才出现在消息列表里。 */
          setContacts(buildContacts(updated, groups, userId));
        }
      }
    } catch (_err) {
      /* 忽略 */
    }
  }

  /* ---- 发送文件消息：multipart 上传本体 → 元数据发 /messages/file ---- */
  async function handleSendFile(file: File) {
    if (!auth || !activeConvKey) return;
    if (file.size > 2 * 1024 * 1024) {
      setSearchError('文件过大（2MB 以内）');
      setTimeout(() => setSearchError(''), 4000);
      return;
    }
    const isGroup = activeConvKey.startsWith('group:');
    const receiverId = isGroup
      ? parseInt(activeConvKey.replace('group:', ''), 10)
      : activeConvKey
          .replace('p2p:', '')
          .split(':')
          .map(Number)
          .find((id) => id !== userId)!;

    setImageUploading(true);
    try {
      const form = new FormData();
      form.append('file', file);
      const upRes = await apiFetch('/api/chat/files', {
        method: 'POST',
        headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
        body: form,
      });
      if (!upRes.ok) {
        const data = await upRes.json().catch(() => ({}));
        setSearchError(data.error || '文件上传失败');
        setTimeout(() => setSearchError(''), 4000);
        return;
      }
      const meta = (await upRes.json()) as { name: string; size: number; mime: string; storedName: string };
      const msgRes = await apiFetch('/api/chat/messages/file', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${auth.token}`,
          'X-Auth-Token': auth.token,
        },
        body: JSON.stringify({
          receiverId,
          type: isGroup ? 'group' : 'p2p',
          content: JSON.stringify({
            kind: 'file',
            name: meta.name,
            size: meta.size,
            mime: meta.mime,
            storedName: meta.storedName,
          }),
        }),
      });
      if (!msgRes.ok) {
        const data = await msgRes.json().catch(() => ({}));
        setSearchError(data.error || '文件消息发送失败');
        setTimeout(() => setSearchError(''), 4000);
      }
    } catch {
      setSearchError('网络错误，文件未发送');
      setTimeout(() => setSearchError(''), 4000);
    } finally {
      setImageUploading(false);
    }
  }

  /* ---- 编辑消息（HTTP PUT；与撤回同窗口，归属由后端校验） ---- */
  async function handleEditSave(messageId: string) {
    if (!auth) return;
    const trimmed = editingText.trim();
    if (!trimmed) {
      setSearchError('编辑内容不能为空');
      setTimeout(() => setSearchError(''), 3000);
      return;
    }
    try {
      const res = await apiFetch(`/api/chat/messages/${encodeURIComponent(messageId)}`, {
        method: 'PUT',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${auth.token}`,
          'X-Auth-Token': auth.token,
        },
        body: JSON.stringify({ content: trimmed }),
      });
      if (res.ok) {
        setEditingId(null);
        // message-edited 事件会经推送总线回来，本地列表自动更新
      } else {
        const data = await res.json().catch(() => ({}));
        setSearchError(data.error || '编辑失败');
        setTimeout(() => setSearchError(''), 4000);
      }
    } catch {
      setSearchError('网络错误，编辑未保存');
      setTimeout(() => setSearchError(''), 4000);
    }
  }

  function startEdit(m: { id: string | null; content: string }) {
    if (!m.id) return;
    setEditingId(m.id);
    setEditingText(m.content);
  }

  /* ---- 撤回消息（HTTP DELETE；窗口与归属由后端校验） ---- */
  async function handleRecall(messageId: string) {
    if (!auth) return;
    try {
      const res = await apiFetch(`/api/chat/messages/${encodeURIComponent(messageId)}`, {
        method: 'DELETE',
        headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
      });
      if (!res.ok) {
        const data = await res.json().catch(() => ({}));
        setSearchError(data.error || '撤回失败');
        setTimeout(() => setSearchError(''), 4000);
      }
      // 成功路径：message-recalled 事件会经推送总线回来，本地列表自动更新
    } catch {
      setSearchError('网络错误，撤回未完成');
      setTimeout(() => setSearchError(''), 4000);
    }
  }

  /* ---- 发送图片消息（HTTP 路径：~700KB base64 塞不进 64KB WS 帧） ---- */
  async function handleSendImage(file: File) {
    if (!auth || !activeConvKey) return;
    const isGroup = activeConvKey.startsWith('group:');
    const receiverId = isGroup
      ? parseInt(activeConvKey.replace('group:', ''), 10)
      : activeConvKey
          .replace('p2p:', '')
          .split(':')
          .map(Number)
          .find((id) => id !== userId)!;
    if (file.size > 512_000) {
      setSearchError('图片过大（512KB 以内），请压缩后发送');
      setTimeout(() => setSearchError(''), 4000);
      return;
    }
    const dataUrl = await new Promise<string>((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(reader.result as string);
      reader.onerror = () => reject(reader.error);
      reader.readAsDataURL(file);
    }).catch(() => null);
    if (!dataUrl) {
      setSearchError('读取图片失败，请重试');
      setTimeout(() => setSearchError(''), 4000);
      return;
    }
    setImageUploading(true);
    try {
      const res = await apiFetch('/api/chat/messages/image', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${auth.token}`,
          'X-Auth-Token': auth.token,
        },
        body: JSON.stringify({ receiverId, type: isGroup ? 'group' : 'p2p', content: dataUrl }),
      });
      if (!res.ok) {
        const data = await res.json().catch(() => ({}));
        setSearchError(data.error || '图片发送失败');
        setTimeout(() => setSearchError(''), 4000);
      }
      // 成功路径：message 事件会经推送总线回来，本地列表自动更新（与 WS 文本同构）
    } catch {
      setSearchError('网络错误，图片未发送');
      setTimeout(() => setSearchError(''), 4000);
    } finally {
      setImageUploading(false);
    }
  }

  /* ---- send message ---- */
  async function handleSend() {
    const trimmed = inputText.trim();
    if (!trimmed || !auth || !activeConvKey) return;
    const isGroup = activeConvKey.startsWith('group:');
    const receiverId = isGroup
      ? parseInt(activeConvKey.replace('group:', ''), 10)
      : activeConvKey
          .replace('p2p:', '')
          .split(':')
          .map(Number)
          .find((id) => id !== userId)!;

    /* E2EE：私聊若本地已建立加密会话，则发送密文（服务端只见信封）。
       群聊暂不加密（Signal 群聊需 Sender Keys，超出当前范围）。
       会话未建立时保持明文，保证向后兼容。 */
    let wireContent = trimmed;
    if (!isGroup && e2eeManager.hasSession(activeConvKey)) {
      try {
        wireContent = await e2eeManager.encryptMessage(activeConvKey, trimmed);
      } catch {
        /* 加密失败回退明文，不让用户消息丢失 */
      }
    }

    /* 断线时 send 返回 false：保留输入内容并提示，而不是清空后无声丢失。 */
    /* @ 提及解析：文本中出现的 @成员名 → mentions id 列表；@全体成员（群主）→ mentionAll */
    let mentions: number[] | undefined;
    let mentionAll = false;
    if (isGroup && groupMembers) {
      if (trimmed.includes('@全体成员') && amOwner) {
        mentionAll = true;
      } else {
        mentions = groupMembers
          .filter((m) => trimmed.includes(`@${m.nickname || m.username}`))
          .map((m) => m.id);
      }
    }
    const sent = wsSend({
      type: isGroup ? 'group' : 'p2p',
      receiverId,
      content: wireContent,
      mentions: mentions && mentions.length > 0 ? mentions : undefined,
      mentionAll: mentionAll || undefined,
    });
    if (!sent) {
      setSearchError('当前未连接服务器，消息未发送，已保留在输入框中');
      setTimeout(() => setSearchError(''), 4000);
      return;
    }
    setInputText('');
  }

  /* ---- derived ---- */
  const conversations = useMemo(
    () => buildConversations(convMessages, contacts, unreadMap),
    [convMessages, contacts, unreadMap],
  );

  /* 未读总数 → document.title 角标；页面失焦时发系统通知。
     通知只在「页面不可见」时发——看着聊天界面还弹通知是骚扰不是提醒。 */
  const totalUnread = useMemo(() => conversations.reduce((sum, c) => sum + c.unread, 0), [conversations]);
  useEffect(() => {
    document.title = totalUnread > 0 ? `(${totalUnread}) WebChat` : 'WebChat';
  }, [totalUnread]);

  useEffect(() => {
    const notify = (title: string, body: string) => {
      if (document.visibilityState === 'visible') return; // 看着界面时不打扰
      if (!('Notification' in window)) return;
      if (Notification.permission === 'granted') {
        try {
          new Notification(title, { body, icon: '/icons/icon-192.png' });
        } catch {
          /* 通知构造失败（SW 环境差异）不影响主流程 */
        }
      }
    };
    const onMessage = (msg: Record<string, unknown>) => {
      try {
        const data = (msg as { data?: MessageDTO }).data;
        if (!data || typeof data.senderId !== 'number' || data.senderId === userId) return;
        notify(`新消息 · ${data.senderName}`, data.type === 'P2P' ? String(data.content).slice(0, 40) : '群消息');
      } catch {
        /* 忽略 */
      }
    };
    const unsub = subscribe('message', onMessage);
    return unsub;
    // eslint-disable-next-line react-hooks/exhaustive-deps -- subscribe 稳定引用
  }, [subscribe, userId]);

  /* @ 候选集：@全体成员（群主）+ 按昵称/用户名过滤的成员 */
  function mentionCandidates(
    members: UserDTO[] | null,
    query: string,
    owner: boolean,
  ): { id: number | 'ALL'; name: string }[] {
    const out: { id: number | 'ALL'; name: string }[] = [];
    if (owner) out.push({ id: 'ALL', name: '全体成员' });
    const q = (query || '').toLowerCase();
    for (const m of members ?? []) {
      const name = m.nickname || m.username;
      if (!q || name.toLowerCase().includes(q) || m.username.toLowerCase().includes(q)) {
        out.push({ id: m.id, name });
      }
    }
    return out.slice(0, 8);
  }

  /* 插入所选 @：把末段的 @query 替换为 @name + 空格，关候选 */
  function pickMention(candidate: { id: number | 'ALL'; name: string } | undefined) {
    if (!candidate) return;
    setInputText((prev) => {
      const parts = prev.split(/[\s]/);
      parts[parts.length - 1] = `@${candidate.name} `;
      return parts.join(' ');
    });
    setMentionPicker(null);
  }

  /* 会话是否存在未读的 @我 消息（有未读 + 该会话消息里 mentions 含我） */
  function hasAtMe(convKey: string): boolean {
    const msgs = convMessages.get(convKey) || [];
    return msgs.some((m) => m.mentions && m.mentions.includes(userId));
  }

  /* 拉取「@我」聚合（挂载一次供入口判断；打开面板时刷新）。 */
  async function fetchMentions() {
    if (!auth) return;
    try {
      const res = await apiFetch('/api/chat/mentions/me', {
        headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
      });
      if (res.ok) setMentionMsgs(await res.json());
    } catch {
      /* 网络错误：入口不出现（静默） */
    }
  }

  async function openMentionPanel() {
    setMentionPanel(true);
    await fetchMentions();
  }

  /* 从详情面板主动开启 E2EE：拉对端公钥并协商（结果反映在 hasSession）。 */
  async function handleInitE2ee(convKey: string) {
    if (!auth || convKey.startsWith('group:')) return;
    if (e2eeManager.hasSession(convKey)) return;
    const peerId = convKey
      .replace('p2p:', '')
      .split(':')
      .map(Number)
      .find((id) => id !== userId);
    if (!peerId) return;
    try {
      const r = await apiFetch(`/api/keys/${peerId}/bundle`, {
        headers: { 'X-Auth-Token': auth.token } },
      );
      const bundle = r.ok ? await r.json() : null;
      if (bundle?.identityKey && bundle?.signedPreKey) {
        await e2eeManager.initiate(convKey, bundle);
      }
    } catch {
      /* 网络错误：保持明文，不阻塞界面 */
    }
  }

  /* 个人主页「发消息」入口：/app/chat?to={userId} → 打开对应私聊。
     仅当该用户已是联系人（好友）时生效——非好友没有会话数据，走加好友路径。 */
  const searchTo = useSearchParams()[0].get('to');
  useEffect(() => {
    const toId = searchTo ? parseInt(searchTo, 10) : NaN;
    const key = !Number.isNaN(toId) && toId > 0
      ? `p2p:${Math.min(userId, toId)}:${Math.max(userId, toId)}`
      : null;
    if (key && contacts.some((c) => c.key === key) && !activeConvKey) {
      selectConv(key);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 仅入口参数驱动
  }, [searchTo, contacts.length]);

  const activeContact = contacts.find((c) => c.key === activeConvKey);

  /* 群成员 id→显示名（@ 高亮解析）；群主标记（@全体成员候选） */
  const memberNames = useMemo(() => {
    const m = new Map<number, string>();
    if (groupMembers) {
      for (const u of groupMembers) m.set(u.id, u.nickname || u.username);
    }
    return m;
  }, [groupMembers]);
  const amOwner =
    activeContact?.type === 'group' && !!auth && activeContact.group?.ownerId === auth.userId;
  const rawMessages = activeConvKey ? convMessages.get(activeConvKey) || [] : [];
  /* E2EE：把密文消息透明解密后渲染（原始密文仍存在 convMessages 中） */
  const activeMessages = useE2eeDecrypt(rawMessages, activeConvKey);
  const { manager: e2eeManager } = useE2ee();

  /* 消息滚动容器 ref：搜索结果点击后定位到对应气泡 */
  const messagesRef = useRef<HTMLDivElement | null>(null);

  function selectConv(key: string) {
    setActiveConvKey(key);
    setShowMessageSearch(false);
    if (isMobile) setShowChat(true);
    /* E2EE：私聊对端若已发布公钥且本地尚未建立会话，则异步协商加密会话。
       失败（对方未启用加密 / 网络错误）静默忽略，保持明文兼容。 */
    if (!key.startsWith('group:') && auth && !e2eeManager.hasSession(key)) {
      const peerId = key
        .replace('p2p:', '')
        .split(':')
        .map(Number)
        .find((id) => id !== userId);
      if (peerId) {
        apiFetch(`/api/keys/${peerId}/bundle`, { headers: { 'X-Auth-Token': auth.token } })
          .then((r) => (r.ok ? r.json() : null))
          .then((bundle) => {
            if (bundle?.identityKey && bundle?.signedPreKey) {
              return e2eeManager.initiate(key, bundle);
            }
            return undefined;
          })
          .catch(() => undefined);
      }
    }
  }

  function goBack() {
    setShowChat(false);
  }

  /* 搜索命中：滚动到对应消息气泡并短暂高亮。
     消息气泡带 data-message-id 锚点（见 MessageList）。若目标尚未加载（历史未拉全），
     给出温和提示而不是静默失败。 */
  function jumpToMessage(messageId: string) {
    const container = messagesRef.current;
    if (!container) return;
    const el = container.querySelector<HTMLElement>(`[data-message-id="${CSS.escape(messageId)}"]`);
    if (!el) return;
    const highlightClass = styles.msgHighlight;
    if (!highlightClass) return;
    el.scrollIntoView({ behavior: 'smooth', block: 'center' });
    el.classList.add(highlightClass);
    setTimeout(() => el.classList.remove(highlightClass), 1600);
  }

  /* 新好友请求到达提示（首屏加载的历史请求不提示——只提示「新到达」） */
  const knownRequestIds = useRef<Set<number>>(new Set());
  const [requestToast, setRequestToast] = useState<string | null>(null);
  useEffect(() => {
    const fresh = pendingRequests.filter((r) => !knownRequestIds.current.has(r.id));
    for (const r of pendingRequests) knownRequestIds.current.add(r.id);
    if (fresh.length > 0 && knownRequestIds.current.size > fresh.length) {
      const r = fresh[0];
      if (r) {
        setRequestToast(`${r.fromNickname || r.fromUsername || '新用户'} 请求加你为好友`);
        const t = setTimeout(() => setRequestToast(null), 5000);
        return () => clearTimeout(t);
      }
    }
    return undefined;
  }, [pendingRequests]);

  /* 显示名 helper 必须声明在 sortedFriends 之前：sort 比较器在 useMemo 工厂里
     立即执行，好友 ≥2 时会当场访问 friendName——声明在后即 TDZ 崩溃。
     （此前所有 E2E 场景只有 1 个好友，sort 不调比较器，bug 一直静默。） */
  const friendName = (f: UserDTO) => f.nickname || f.username;

  const sortedFriends = useMemo(() => {
    /* 按显示名排序：用户看到的是 nickname，按 username 排序会让列表顺序与标签不符。 */
    return [...friends].sort((a, b) => friendName(a).localeCompare(friendName(b)));
  }, [friends]);

  /* 按对象取稳定色相：同一个人在任何列表、任何时间都是同一个颜色 */
  const hueClass = (id: number | string) => styles[`hue${hueIndex(id)}` as keyof typeof styles] ?? '';

  /* ---- render ---- */
  return (
    <div className={styles.layout}>
      {/* ================= 侧栏 ================= */}
      <aside className={`${styles.sidebar} ${isMobile && showChat ? styles.sidebarHidden : ''}`}>
        <div className={styles.sidebarHeader}>
          <div className={styles.meRow}>
            <div
              className={styles.me}
              onClick={() => navigate('/app/settings')}
              onKeyDown={(e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                  e.preventDefault();
                  navigate('/app/settings');
                }
              }}
              role="button"
              tabIndex={0}
            >
              <div className={styles.meAvatar}>{auth?.nickname?.charAt(0).toUpperCase() || 'U'}</div>
              <div className={styles.meText}>
                <span className={styles.meName}>{auth?.nickname || auth?.username}</span>
                <span className={`${styles.meStatus} ${!connected ? styles.meStatusOffline : ''}`}>
                  {connected ? '在线' : connectionEpoch === 0 ? '连接中…' : '连接已断开'}
                </span>
              </div>
            </div>

            <div className={styles.tools}>
              <button
                className={styles.toolBtn}
                onClick={() => setShowGroupModal(true)}
                title="创建群组"
                aria-label="创建群组"
              >
                <AddIcon />
              </button>
              <ThemeToggle className={styles.toolBtn} />
              <button
                className={styles.toolBtn}
                onClick={() => {
                  logout();
                  navigate('/');
                }}
                title="退出登录"
                aria-label="退出登录"
              >
                <SignOutIcon />
              </button>
            </div>
          </div>

          {/* 搜索常驻：高频动作不该藏在图标后面 */}
          <div className={styles.searchBar}>
            <SearchIcon size={16} />
            <input
              className={styles.searchBarInput}
              type="text"
              placeholder="搜索用户"
              value={searchQuery}
              onChange={(e) => handleSearch(e.target.value)}
            />
          </div>
        </div>

        {!connected && (
          <div className={styles.offlineBar}>
            {connectionEpoch === 0 ? '正在连接服务器…' : '连接已断开，正在自动重连…'}
          </div>
        )}

        {requestToast && (
          <div className={styles.requestToast}>
            <BellIcon size={14} />
            <span>{requestToast}</span>
          </div>
        )}

        {pendingRequests.length > 0 && (
          <button
            type="button"
            className={styles.friendsEntryBtn}
            onClick={() => navigate('/app/friends')}
            aria-label={`${pendingRequests.length} 条好友申请`}
            title="好友申请"
          >
            {pendingRequests.length} 条好友申请
          </button>
        )}

        {mentionMsgs.length > 0 && !mentionPanel && (
          <button
            type="button"
            className={styles.friendsEntryBtn}
            onClick={openMentionPanel}
            aria-label={`${mentionMsgs.length} 条 @我的消息`}
            title="有人@我"
          >
            有人@我（{mentionMsgs.length}）
          </button>
        )}

{mentionPanel && (
          <div className={styles.mentionPanel} role="dialog" aria-label="提到我的消息">
            <div className={styles.mentionPanelHead}>
              <span className={styles.mentionPanelTitle}>有人@我</span>
              <button type="button" onClick={() => setMentionPanel(false)} aria-label="关闭">×</button>
            </div>
            {mentionMsgs.length === 0 ? (
              <div className={styles.mentionEmpty}>还没有被 @ 的消息</div>
            ) : (
              mentionMsgs.map((m) => (
                <button
                  type="button"
                  key={m.id}
                  className={styles.mentionRow}
                  onClick={() => {
                    setMentionPanel(false);
                    if (m.type === 'GROUP' && m.receiverId) selectConv(`group:${m.receiverId}`);
                  }}
                >
                  <span className={styles.mentionRowMeta}>{m.senderName}</span>
                  <span className={styles.mentionRowContent}>
                    {(m.content || '').slice(0, 30)}
                  </span>
                </button>
              ))
            )}
          </div>
        )}

        {mentionPanel && (
          <div className={styles.mentionPanel} role="dialog" aria-label="提到我的消息">
            <div className={styles.mentionPanelHead}>
              <span className={styles.mentionPanelTitle}>有人@我</span>
              <button type="button" onClick={() => setMentionPanel(false)} aria-label="关闭">×</button>
            </div>
            {mentionMsgs.length === 0 ? (
              <div className={styles.mentionEmpty}>还没有被 @ 的消息</div>
            ) : (
              mentionMsgs.map((m) => (
                <button
                  type="button"
                  key={m.id}
                  className={styles.mentionRow}
                  onClick={() => {
                    setMentionPanel(false);
                    if (m.type === 'GROUP' && m.receiverId) selectConv(`group:${m.receiverId}`);
                  }}
                >
                  <span className={styles.mentionRowMeta}>{m.senderName}</span>
                  <span className={styles.mentionRowContent}>
                    {(m.content || '').slice(0, 30)}
                  </span>
                </button>
              ))
            )}
          </div>
        )}

        {pendingRequests.length > 0 && (
          <div className={styles.requests}>
            <div className={styles.requestsTitle}>{pendingRequests.length} 条好友请求</div>
            {pendingRequests.map((r) => (
              <div key={r.id} className={styles.requestRow}>
                <span className={styles.requestName}>
                  {r.fromNickname || r.fromUsername || `用户 #${r.fromUserId}`}
                </span>
                <button
                  className={styles.acceptBtn}
                  onClick={() => handleRequestAction(r.id, 'accept')}
                  title="接受"
                  aria-label="接受"
                >
                  <CheckmarkIcon size={14} />
                </button>
                <button
                  className={styles.rejectBtn}
                  onClick={() => handleRequestAction(r.id, 'reject')}
                  title="拒绝"
                  aria-label="拒绝"
                >
                  <DismissIcon size={14} />
                </button>
              </div>
            ))}
          </div>
        )}

        <div className={styles.tabs}>
          <button className={`${styles.tab} ${tab === '消息' ? styles.tabActive : ''}`} onClick={() => setTab('消息')}>
            消息
            {totalUnread > 0 && <span className={styles.tabBadge}>{totalUnread > 99 ? '99+' : totalUnread}</span>}
          </button>
          <button
            className={`${styles.tab} ${tab === '联系人' ? styles.tabActive : ''}`}
            onClick={() => setTab('联系人')}
          >
            联系人
          </button>
        </div>

        {searchQuery.trim() !== '' && (
          <div className={styles.searchArea}>
            {searchError && <p className={styles.searchError}>{searchError}</p>}
            {searchResults.length > 0 && (
              <div className={styles.results}>
                {searchResults.map((u) => (
                  <div key={u.id} className={styles.resultRow}>
                    <span className={styles.resultAvatar}>{friendName(u).charAt(0).toUpperCase()}</span>
                    <span className={styles.resultName}>{friendName(u)}</span>
                    <button className={styles.addBtn} onClick={() => addFriend(u.id)}>
                      加好友
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {dataLoading ? (
          <div className={styles.placeholder}>加载中…</div>
        ) : (
          <div className={styles.list}>
            {tab === '消息' &&
              (conversations.length === 0 ? (
                <div className={styles.placeholder}>
                  <ChatIcon size={44} className={styles.emptyIcon} />
                  <span className={styles.emptyTitle}>还没有会话</span>
                  <span className={styles.emptyHint}>添加好友或创建群组，开始第一段对话。</span>
                  <button type="button" className={styles.emptyAction} onClick={() => setTab('联系人')}>
                    去添加联系人
                  </button>
                </div>
              ) : (
                /* 置顶会话排最前（组内仍按最近活跃）；免打扰显示图标（列表仍保留未读数字） */
                [...conversations]
                  .sort((a, b) => {
                    const pa = convPrefsMap.get(a.key)?.pinned ? 1 : 0;
                    const pb = convPrefsMap.get(b.key)?.pinned ? 1 : 0;
                    return pb - pa;
                  })
                  .map((conv) => (
                  <div
                    key={conv.key}
                    className={`${styles.row} ${conv.key === activeConvKey ? styles.rowActive : ''}`}
                    onClick={() => selectConv(conv.key)}
                  >
                    <div
                      className={`${styles.rowAvatar} ${
                        conv.type === 'group' ? styles.rowAvatarGroup : hueClass(conv.key)
                      }`}
                    >
                      {conv.name.charAt(0).toUpperCase()}
                    </div>
                    <div className={styles.rowBody}>
                      <div className={styles.rowTop}>
                        <span className={styles.rowName}>{conv.name}</span>
                        {convPrefsMap.get(conv.key)?.pinned && (
                          <PinIcon size={12} className={styles.rowFlag} aria-label="已置顶" />
                        )}
                        {convPrefsMap.get(conv.key)?.muted && (
                          <BellOffIcon size={12} className={styles.rowFlag} aria-label="免打扰" />
                        )}
                        <span className={styles.rowTime}>{formatTime(conv.lastTime)}</span>
                      </div>
                      <div className={styles.rowBottom}>
                        <span className={styles.rowPreview}>{conv.lastMessage}</span>
                        {conv.unread > 0 && hasAtMe(conv.key) && (
                          <span className={styles.atMeBadge}>有人@我</span>
                        )}
                        {conv.unread > 0 && (
                          <span className={styles.badge}>{conv.unread > 99 ? '99+' : conv.unread}</span>
                        )}
                      </div>
                    </div>
                  </div>
                ))
              ))}

            {tab === '联系人' && (
              <>
                {sortedFriends.length > 0 && (
                  <>
                    <div className={styles.sectionLabel}>好友</div>
                    {sortedFriends.map((f) => {
                      const ck = `p2p:${Math.min(userId, f.id)}:${Math.max(userId, f.id)}`;
                      return (
                        <div
                          key={f.id}
                          className={`${styles.row} ${ck === activeConvKey ? styles.rowActive : ''}`}
                          onClick={() => selectConv(ck)}
                        >
                          <div className={`${styles.rowAvatar} ${hueClass(f.id)}`}>
                            {friendName(f).charAt(0).toUpperCase()}
                            <span
                              className={`${styles.presence} ${f.online ? styles.presenceOnline : styles.presenceOffline}`}
                            />
                          </div>
                          <div className={styles.rowBody}>
                            <span className={styles.rowName}>{friendName(f)}</span>
                          </div>
                        </div>
                      );
                    })}
                  </>
                )}

                {groups.length > 0 && (
                  <>
                    <div className={styles.sectionLabel}>群组</div>
                    {groups.map((g) => {
                      const ck = `group:${g.id}`;
                      return (
                        <div
                          key={g.id}
                          className={`${styles.row} ${ck === activeConvKey ? styles.rowActive : ''}`}
                          onClick={() => selectConv(ck)}
                        >
                          <div className={`${styles.rowAvatar} ${styles.rowAvatarGroup}`}>
                            {g.name.charAt(0).toUpperCase()}
                          </div>
                          <div className={styles.rowBody}>
                            <span className={styles.rowName}>{g.name}</span>
                            <span className={styles.rowPreview}>{g.memberCount} 人</span>
                          </div>
                        </div>
                      );
                    })}
                  </>
                )}

                {friends.length === 0 && groups.length === 0 && <div className={styles.placeholder}>还没有联系人</div>}
              </>
            )}
          </div>
        )}
      </aside>

      {/* ================= 会话区 ================= */}
      <main className={`${styles.main} ${isMobile && !showChat ? styles.mainHidden : ''}`}>
        {activeContact ? (
          <>
            <header className={styles.chatHeader}>
              {isMobile && (
                <button className={styles.backBtn} onClick={goBack} aria-label="返回">
                  <ArrowLeftIcon size={20} />
                </button>
              )}
              <div
                className={`${styles.chatAvatar} ${
                  activeContact.type === 'group' ? styles.chatAvatarGroup : hueClass(activeContact.key)
                }`}
              >
                {activeContact.name.charAt(0).toUpperCase()}
                {activeContact.type === 'p2p' && activeContact.user?.online && (
                  <span className={styles.chatAvatarDot} aria-label="在线" />
                )}
              </div>
              <div className={styles.chatMeta}>
                <div className={styles.chatName}>{activeContact.name}</div>
                <div className={styles.chatSub}>
                  {activeConvKey && typingConvs.has(activeConvKey) ? (
                    <>
                      <span>正在输入</span>
                      <span className={styles.typingDots} aria-hidden="true">
                        <i />
                        <i />
                        <i />
                      </span>
                    </>
                  ) : activeContact.type === 'p2p' ? (
                    activeContact.user?.online ? (
                      '在线'
                    ) : (
                      '离线'
                    )
                  ) : groupMembers ? (
                    `${groupMembers.length} 人 · ${groupMembers.filter((m) => m.online).length} 人在线`
                  ) : (
                    `${activeContact.group?.memberCount ?? '?'} 人`
                  )}
                </div>
              </div>
              <div className={styles.headerActions}>
                <button
                  className={styles.headerIconBtn}
                  onClick={() => setShowMessageSearch((v) => !v)}
                  aria-label="搜索消息"
                  title="搜索消息"
                >
                  <SearchIcon size={18} />
                </button>
                <button
                  className={styles.headerIconBtn}
                  onClick={() => setShowInfo((v) => !v)}
                  aria-label="聊天详情"
                  aria-expanded={showInfo}
                  title="聊天详情"
                >
                  <MoreHorizontalIcon size={18} />
                </button>
              </div>
            </header>

            {showMessageSearch && activeConvKey && (
              <MessageSearchPanel
                convKey={activeConvKey}
                convName={activeContact.name}
                onClose={() => setShowMessageSearch(false)}
                onJump={jumpToMessage}
              />
            )}

            <div className={styles.messages} ref={messagesRef}>
              <div className={styles.messagesInner}>
                {messageLoading && activeMessages.length === 0 ? (
                  <div className={styles.placeholder}>加载消息中…</div>
                ) : (
                  <MessageList
                    messages={activeMessages}
                    userId={userId}
                    contactType={activeContact.type}
                    onRecall={handleRecall}
                    onEdit={(m) => startEdit(m)}
                    memberNames={memberNames}
                    onOpenProfile={(uid) => {
                      const u = groupMembers?.find((m) => m.id === uid);
                      if (u) setCardUser(u);
                    }}
                  />
                )}
              </div>
            </div>

            {editingId && (
              <div className={styles.editingBar}>
                <span className={styles.editingLabel}>正在编辑</span>
                <input
                  className={styles.editingInput}
                  value={editingText}
                  onChange={(e) => setEditingText(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter' && !e.shiftKey) {
                      e.preventDefault();
                      handleEditSave(editingId);
                    }
                    if (e.key === 'Escape') setEditingId(null);
                  }}
                  aria-label="编辑内容"
                />
                <button
                  type="button"
                  className={styles.editingSave}
                  onClick={() => handleEditSave(editingId)}
                  disabled={!editingText.trim()}
                >
                  保存
                </button>
                <button type="button" className={styles.editingCancel} onClick={() => setEditingId(null)}>
                  取消
                </button>
              </div>
            )}
            <div className={styles.composer}>
              <div className={styles.composerInner}>
                <input
                  ref={imageInputRef}
                  type="file"
                  accept="image/*"
                  className={styles.imageInput}
                  onChange={(e) => {
                    const file = e.target.files?.[0];
                    e.target.value = ''; // 同一文件可重复选择
                    if (file) handleSendImage(file);
                  }}
                />
                <input
                  ref={fileInputRef}
                  type="file"
                  className={styles.imageInput}
                  onChange={(e) => {
                    const file = e.target.files?.[0];
                    e.target.value = '';
                    if (file) handleSendFile(file);
                  }}
                />
                <button
                  type="button"
                  className={styles.imageBtn}
                  onClick={() => imageInputRef.current?.click()}
                  disabled={imageUploading}
                  title="发送图片"
                  aria-label="发送图片"
                >
                  <ImageIcon size={18} />
                </button>
                <button
                  type="button"
                  className={styles.imageBtn}
                  onClick={() => fileInputRef.current?.click()}
                  disabled={imageUploading}
                  title="发送文件"
                  aria-label="发送文件"
                >
                  <span style={{ fontSize: 15, lineHeight: '34px' }}>📎</span>
                </button>
                <input
                  className={styles.composerField}
                  type="text"
                  placeholder={imageUploading ? '图片发送中…' : '输入消息…'}
                  disabled={imageUploading}
                  value={inputText}
                  onPaste={(e) => {
                    /* 粘贴图片直接发送——聊天场景高频路径 */
                    const file = Array.from(e.clipboardData?.files || [])[0];
                    if (file && file.type.startsWith('image/')) {
                      e.preventDefault();
                      handleSendImage(file);
                    }
                  }}
                  onChange={(e) => {
                    setInputText(e.target.value);
                    /* @ 候选：群聊中输入以 @ 起始的末段 → 打开候选（@ 后缀做过滤） */
                    if (activeConvKey?.startsWith('group:') && groupMembers) {
                      const seg = e.target.value.split(/[\s]/).pop() ?? '';
                      if (seg.startsWith('@') && seg.length >= 1) {
                        setMentionPicker({ query: seg.slice(1), index: 0 });
                      } else if (mentionPicker) {
                        setMentionPicker(null);
                      }
                    }
                    // 输入中提示：仅 P2P 会话有效（后端 typing 按 p2p 会话键分发），3 秒节流避免刷屏。
                    if (!e.target.value || !activeConvKey || !activeConvKey.startsWith('p2p:')) return;
                    const now = Date.now();
                    if (now - lastTypingSent.current < 3000) return;
                    lastTypingSent.current = now;
                    /* 与 handleSend 保持一致：必须先去掉 'p2p:' 前缀再取数字。
                       旧写法在 ['p2p','5','10'] 上 find 第一个非 userId 项会命中 'p2p'，
                       Number('p2p') = NaN → if 为 false → typing 帧从未发出，
                       表现为「对方永远看不到正在输入」。 */
                    const receiverId = activeConvKey
                      .replace('p2p:', '')
                      .split(':')
                      .map(Number)
                      .find((id) => id !== userId);
                    if (receiverId) wsSend({ type: 'typing', receiverId });
                  }}
                  onKeyDown={(e) => {
                    /* @ 候选键盘导航：↑↓ 移动，Enter 插入所选（不发送消息） */
                    if (mentionPicker) {
                      const candidates = mentionCandidates(groupMembers, mentionPicker.query, amOwner);
                      if (e.key === 'ArrowDown') {
                        e.preventDefault();
                        setMentionPicker({ ...mentionPicker, index: (mentionPicker.index + 1) % candidates.length });
                        return;
                      }
                      if (e.key === 'ArrowUp') {
                        e.preventDefault();
                        setMentionPicker({
                          ...mentionPicker,
                          index: (mentionPicker.index - 1 + candidates.length) % candidates.length,
                        });
                        return;
                      }
                      if (e.key === 'Enter' && !e.shiftKey) {
                        e.preventDefault();
                        pickMention(candidates[mentionPicker.index]);
                        return;
                      }
                      if (e.key === 'Escape') {
                        setMentionPicker(null);
                        return;
                      }
                    }
                    if (e.key === 'Enter' && !e.shiftKey) {
                      e.preventDefault();
                      handleSend();
                    }
                  }}
                />
                {mentionPicker && groupMembers && (
                  <div className={styles.mentionList} role="listbox" aria-label="@ 提及候选">
                    {mentionCandidates(groupMembers, mentionPicker.query, amOwner).map((c, i) => (
                      <button
                        type="button"
                        key={String(c.id)}
                        className={`${styles.mentionItem} ${i === mentionPicker.index ? styles.mentionItemActive : ''}`}
                        role="option"
                        aria-selected={i === mentionPicker.index}
                        onClick={() => pickMention(c)}
                      >
                        {c.id === 'ALL' ? '@全体成员' : `@${c.name}`}
                      </button>
                    ))}
                  </div>
                )}
                <button className={styles.sendBtn} onClick={handleSend} disabled={!inputText.trim()} aria-label="发送">
                  <SendIcon size={18} />
                </button>
              </div>
            </div>
          </>
        ) : (
          <div className={styles.empty}>
            <ChatIcon size={44} className={styles.emptyIcon} />
            <span className={styles.emptyTitle}>选择一个会话</span>
            <span className={styles.emptyHint}>从左侧选择好友或群组，开始你的对话。</span>
          </div>
        )}
      </main>

      {showInfo && activeContact && activeConvKey && (
        <ChatInfoPanel
          variant={isMobile ? 'mobile' : 'desktop'}
          contact={activeContact}
          convKey={activeConvKey}
          onClose={() => setShowInfo(false)}
          onSearchRecords={() => {
            setShowInfo(isMobile ? false : true);
            setShowMessageSearch(true);
          }}
          onClearHistory={handleClearHistory}
          onDeleteConversation={handleDeleteConversation}
          e2eeActive={activeConvKey.startsWith('p2p:') && e2eeManager.hasSession(activeConvKey)}
          onToggleE2ee={() => {
            if (activeConvKey.startsWith('p2p:')) void handleInitE2ee(activeConvKey);
          }}
          onMentionAll={() => {
            setInputText((prev) => `${prev}@全体成员 `);
            if (isMobile) setShowInfo(false);
          }}
          prefs={activePrefs}
          onPrefsChange={handlePrefsChange}
          members={groupMembers}
          membersError={groupMembersError}
          onMemberClick={(m) => setCardUser(m)}
        />
      )}

      {cardUser && auth && (
        <UserCard
          user={cardUser}
          isFriend={friends.some((f) => f.id === cardUser.id)}
          requestSent={sentRequestIds.has(cardUser.id)}
          myGroups={groups}
          onClose={() => setCardUser(null)}
          onMessage={(u) => {
            setCardUser(null);
            selectConv(`p2p:${Math.min(userId, u.id)}:${Math.max(userId, u.id)}`);
          }}
          onRequestSent={(uid) => setSentRequestIds((prev) => new Set(prev).add(uid))}
        />
      )}

      {showGroupModal && (
        <CreateGroupModal
          friends={friends}
          onClose={() => setShowGroupModal(false)}
          onCreated={(g) => {
            /* 先算 next 再分别 setState：setState 更新器必须保持纯函数，
               在更新器里嵌套另一个 setState 会破坏 StrictMode 双调用语义。 */
            const next = [...groups, g];
            setGroups(next);
            setContacts(buildContacts(friends, next, userId));
          }}
        />
      )}
    </div>
  );
}

/* ============ Outer ============ */

/* WebSocketProvider 已提升到 App 路由层：聊天页卸载（如去设置页）不再拆除长连接。 */
export default function ChatPage() {
  const { auth } = useAuth();
  if (!auth) return null;
  return <ChatPageInner />;
}
