package com.webchat.dto;

import java.time.Instant;

public record MessageDTO(
        String id,
        Long senderId,
        String senderName,
        Long receiverId,
        String type,
        String content,
        Instant createdAt,
        Boolean recalled) {

    /** 兼容旧调用（未撤回）：recalled 默认 null（读取方按 false 处理）。 */
    public MessageDTO(
            String id,
            Long senderId,
            String senderName,
            Long receiverId,
            String type,
            String content,
            Instant createdAt) {
        this(id, senderId, senderName, receiverId, type, content, createdAt, null);
    }
}