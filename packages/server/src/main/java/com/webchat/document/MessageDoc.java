package com.webchat.document;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "messages")
@CompoundIndex(name = "conv_time_idx", def = "{'conversationKey': 1, 'createdAt': -1}")
public class MessageDoc {

    @Id private String id;

    @Indexed private Long senderId;

    private String senderName;

    /** 接收方 ID（P2P 为用户 ID，GROUP 为群组 ID） */
    private Long receiverId;

    /** 会话键：P2P 格式 "p2p:{uid1}:{uid2}"（uid1 < uid2），GROUP 格式 "group:{groupId}" */
    @Indexed private String conversationKey;

    /** P2P / GROUP */
    private String type;

    private String content;

    /** 撤回标记：true 时原文已清空，读取方渲染「已撤回」占位。旧文档无此字段 = 未撤回。 */
    private Boolean recalled;

    /** 编辑标记：true 时 content 为编辑后版本，读取方渲染「已编辑」角标。 */
    private Boolean edited;

    /** @ 提及的用户 id 列表（群消息；全体成员已展开）。 */
    private java.util.List<Long> mentions;

    @Indexed private Instant createdAt;

    public MessageDoc() {}

    public MessageDoc(
            Long senderId,
            String senderName,
            Long receiverId,
            String conversationKey,
            String type,
            String content) {
        this.senderId = senderId;
        this.senderName = senderName;
        this.receiverId = receiverId;
        this.conversationKey = conversationKey;
        this.type = type;
        this.content = content;
        this.createdAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Long getSenderId() {
        return senderId;
    }

    public void setSenderId(Long senderId) {
        this.senderId = senderId;
    }

    public String getSenderName() {
        return senderName;
    }

    public void setSenderName(String senderName) {
        this.senderName = senderName;
    }

    public Long getReceiverId() {
        return receiverId;
    }

    public void setReceiverId(Long receiverId) {
        this.receiverId = receiverId;
    }

    public String getConversationKey() {
        return conversationKey;
    }

    public void setConversationKey(String conversationKey) {
        this.conversationKey = conversationKey;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Boolean getRecalled() {
        return recalled;
    }

    public void setRecalled(Boolean recalled) {
        this.recalled = recalled;
    }

    public Boolean getEdited() {
        return edited;
    }

    public void setEdited(Boolean edited) {
        this.edited = edited;
    }

    public java.util.List<Long> getMentions() {
        return mentions;
    }

    public void setMentions(java.util.List<Long> mentions) {
        this.mentions = mentions;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
