package com.webchat.kvstore;

import com.webchat.document.MessageDoc;
import java.util.List;
import java.util.Optional;

/**
 * 消息存储抽象（受限托管的内嵌形态核心）。
 *
 * <p>正常部署走 Mongo（MessageRepository）；受限托管（只读 FS/无外网）没有 Mongo，
 * 走内嵌实现（H2 表）。ChatService 只依赖此接口，两个实现按 profile 切换。
 *
 * <p>方法集合 = ChatService 实际用到的 MessageRepository 方法面 + 关键字搜索。
 */
public interface MessageStore {

    MessageDoc save(MessageDoc doc);

    Optional<MessageDoc> findById(String id);

    /** 按会话取全量历史（升序）。 */
    List<MessageDoc> findByConversationKeyOrderByCreatedAtAsc(String conversationKey);

    /** 会话内关键词搜索（大小写不敏感；撤回的不出现；带分页上限）。 */
    List<MessageDoc> searchByKeywordAndConversation(
            String keyword, String conversationKey, int limit);

    /** @我的聚合：mentions 含 userId（倒序最新在前）。 */
    List<MessageDoc> findByMentionsContaining(Long userId);
}
