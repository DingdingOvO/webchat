package com.webchat.kvstore;

import com.webchat.document.MessageDoc;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Component;

/**
 * 受限托管（webchat.embedded=true）的消息存储：H2/JPA。
 *
 * <p>表结构与 MessageDoc 字段一一对应；mentions 用 CSV 存（逗号分隔 userId），
 * 读取时解析——简单且够用（单实例小规模）。
 */
@Component
@ConditionalOnProperty(name = "webchat.embedded", havingValue = "true")
public class JpaMessageStore implements MessageStore {


    /** Spring Data JPA 仓库（H2）。 */

    private final JpaMessageRepo repo;

    public JpaMessageStore(JpaMessageRepo repo) {
        this.repo = repo;
    }

    private static MessageDoc toDoc(MessageEntity e) {
        MessageDoc d =
                new MessageDoc(
                        e.senderId,
                        e.senderName,
                        e.receiverId,
                        e.conversationKey,
                        e.type,
                        e.content);
        d.setId(e.docId);
        d.setRecalled(e.recalled);
        d.setEdited(e.edited);
        d.setMentions(parseCsv(e.mentionsCsv));
        d.setCreatedAt(e.createdAt);
        return d;
    }

    private static MessageEntity toEntity(MessageDoc d, MessageEntity existing) {
        MessageEntity e = existing == null ? new MessageEntity() : existing;
        e.docId = d.getId() != null ? d.getId() : newId();
        e.senderId = d.getSenderId();
        e.senderName = d.getSenderName();
        e.receiverId = d.getReceiverId();
        e.conversationKey = d.getConversationKey();
        e.type = d.getType();
        e.content = d.getContent();
        e.contentLower = d.getContent() == null ? null : d.getContent().toLowerCase();
        e.recalled = d.getRecalled();
        e.edited = d.getEdited();
        e.mentionsCsv = toCsv(d.getMentions());
        e.createdAt = d.getCreatedAt();
        return e;
    }

    private static String newId() {
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }

    private static String toCsv(List<Long> mentions) {
        if (mentions == null || mentions.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Long m : mentions) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(m);
        }
        return sb.toString();
    }

    private static List<Long> parseCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        List<Long> out = new ArrayList<>();
        for (String part : csv.split(",")) {
            try {
                out.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ex) {
                /* 脏数据跳过 */
            }
        }
        return out;
    }

    @Override
    public MessageDoc save(MessageDoc doc) {
        MessageEntity existing = null;
        if (doc.getId() != null) {
            existing = repo.findByDocId(doc.getId()).orElse(null);
        }
        MessageEntity saved = repo.save(toEntity(doc, existing));
        // 回填生成的 id（新消息）
        if (doc.getId() == null) {
            doc.setId(saved.docId);
        }
        return doc;
    }

    @Override
    public Optional<MessageDoc> findById(String id) {
        return repo.findByDocId(id).map(JpaMessageStore::toDoc);
    }

    @Override
    public List<MessageDoc> findByConversationKeyOrderByCreatedAtAsc(String conversationKey) {
        return repo.findByConversationKeyOrderByCreatedAtAsc(conversationKey).stream()
                .map(JpaMessageStore::toDoc)
                .toList();
    }

    @Override
    public List<MessageDoc> searchByKeywordAndConversation(
            String keyword, String conversationKey, int limit) {
        String kw = keyword == null ? "" : keyword.toLowerCase();
        List<MessageEntity> hits = repo.searchByKeyword(kw, conversationKey, limit);
        return hits.stream().map(JpaMessageStore::toDoc)
                .sorted(Comparator.comparing(
                        MessageDoc::getCreatedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    @Override
    public List<MessageDoc> findByMentionsContaining(Long userId) {
        // CSV 成员性查询（单实例数据量小，全表扫描可接受）。
        return repo.findAll().stream()
                .filter(
                        e ->
                                e.mentionsCsv != null
                                        && ("," + e.mentionsCsv + ",").contains("," + userId + ","))
                .sorted(Comparator.comparing(
                        e -> e.createdAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(200)
                .map(JpaMessageStore::toDoc)
                .toList();
    }

}
