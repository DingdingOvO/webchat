package com.webchat.repository;

import com.webchat.document.MessageDoc;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MessageRepository extends MongoRepository<MessageDoc, String> {
    List<MessageDoc> findByConversationKeyOrderByCreatedAtAsc(String conversationKey);

    List<MessageDoc> findByConversationKeyAndCreatedAtAfterOrderByCreatedAtAsc(
            String conversationKey, java.time.Instant after);

    /**
     * 会话内关键词搜索（大小写不敏感）。
     *
     * <p>{@code keyword} 由调用方做正则转义后再传入（见 ChatService.escapeRegex）， 这里用 {@code $regex} + {@code
     * $options: 'i'} 做匹配。分页由 Pageable 约束， 避免一次查询拖出整个会话，既是性能也是防拖库。
     *
     * <p>过滤条件 {@code recalled: {$ne: true}} 让撤回消息（隐私等价于删除）不出现在结果里。
     */
    @Query(
            "{ 'conversationKey': :convKey, 'content': { $regex: :keyword, $options: 'i' },"
                    + " 'recalled': { $ne: true } }")
    List<MessageDoc> searchByKeywordAndConversation(
            @Param("keyword") String keyword, @Param("convKey") String convKey, Pageable pageable);

    /** 提到我的消息（@我的聚合）：mentions 数组包含 userId。 */
    List<MessageDoc> findByMentionsContaining(Long userId);

    org.springframework.data.domain.Page<MessageDoc> findByMentionsContaining(
            Long userId, org.springframework.data.domain.Pageable pageable);
}
