package com.webchat.kvstore;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 内嵌消息 JPA 实体（H2 表 messages；受限托管 webchat.embedded=true 时启用）。 */
    /** JPA 实体（H2 表 messages）。 */
@Entity(name = "EmbeddedMessage")
@Table(name = "messages")
public class MessageEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long pk;

    /** 对齐 Mongo 文档 id（字符串对外暴露）。 */
    @Column(name = "doc_id", unique = true)
    public String docId;

    public Long senderId;
    public String senderName;
    public Long receiverId;
    @Column(name = "conversation_key", length = 64)
    public String conversationKey;
    public String type;
    @Column(length = 65535)
    public String content;

    /** content 的小写副本（搜索专用；content 可能被 H2 映射为 CLOB 不能套 LOWER）。 */
    @Column(length = 65535)
    public String contentLower;
    public Boolean recalled;
    public Boolean edited;
    /** mentions 的 CSV（userId 逗号分隔）。 */
    @Column(name = "mentions_csv", length = 2000)
    public String mentionsCsv;
    public Instant createdAt;
}

