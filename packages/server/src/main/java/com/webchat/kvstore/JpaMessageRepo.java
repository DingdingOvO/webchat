package com.webchat.kvstore;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 内嵌消息 JPA 仓库（H2）。 */
public interface JpaMessageRepo extends JpaRepository<MessageEntity, Long> {
    List<MessageEntity> findByConversationKeyOrderByCreatedAtAsc(String conversationKey);

    boolean existsByDocId(String docId);

    java.util.Optional<MessageEntity> findByDocId(String docId);

    /** 关键词搜索：content 是长文本列（H2 可能映射为 CLOB，不能套 LOWER），
     * 写入时维护 contentLower 小写副本，查询用 LOCATE。 */
    @Query(
            "SELECT m FROM EmbeddedMessage m WHERE m.conversationKey = :convKey"
                    + " AND LOCATE(:kw, m.contentLower) > 0"
                    + " AND (m.recalled IS NULL OR m.recalled = false)")
    List<MessageEntity> searchByKeyword(
            @Param("kw") String kw, @Param("convKey") String convKey, int limit);
}
