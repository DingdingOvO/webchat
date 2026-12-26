package com.webchat.kvstore;

import com.webchat.document.MessageDoc;
import com.webchat.repository.MessageRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/** 正常部署的消息存储实现：Mongo（MessageRepository + Template）。 */
@Component
@ConditionalOnProperty(name = "webchat.embedded", havingValue = "false", matchIfMissing = true)
public class MongoMessageStore implements MessageStore {

    private final MessageRepository repo;
    private final MongoTemplate mongo;

    public MongoMessageStore(@Lazy MessageRepository repo, MongoTemplate mongo) {
        this.repo = repo;
        this.mongo = mongo;
    }

    @Override
    public MessageDoc save(MessageDoc doc) {
        return repo.save(doc);
    }

    @Override
    public Optional<MessageDoc> findById(String id) {
        return repo.findById(id);
    }

    @Override
    public List<MessageDoc> findByConversationKeyOrderByCreatedAtAsc(String conversationKey) {
        return repo.findByConversationKeyOrderByCreatedAtAsc(conversationKey);
    }

    @Override
    public List<MessageDoc> searchByKeywordAndConversation(
            String keyword, String conversationKey, int limit) {
        // 关键词经 ChatService 转义后走 regex；等价原 @Query 的语义（撤回的过滤掉）。
        Query q = new Query(
                        new Criteria("conversationKey")
                                .is(conversationKey)
                                .and("content")
                                .regex(keyword, "i")
                                .and("recalled")
                                .ne(true))
                .with(Sort.by(Sort.Direction.ASC, "createdAt"))
                .limit(limit);
        return mongo.find(q, MessageDoc.class);
    }

    @Override
    public List<MessageDoc> findByMentionsContaining(Long userId) {
        return repo.findByMentionsContaining(userId, PageRequest.of(0, 200)).getContent();
    }
}
