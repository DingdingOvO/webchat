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
        Boolean recalled,
        Boolean edited,
        java.util.List<Long> mentions) {

    /** 兼容旧调用（未撤回/未编辑）：标记按 null 处理。 */
    public MessageDTO(
            String id,
            Long senderId,
            String senderName,
            Long receiverId,
            String type,
            String content,
            Instant createdAt,
            Boolean recalled) {
        this(id, senderId, senderName, receiverId, type, content, createdAt, recalled, null, null);
    }

    /** 最初的 7 参构造（兼容历史调用点）。 */
    public MessageDTO(
            String id,
            Long senderId,
            String senderName,
            Long receiverId,
            String type,
            String content,
            Instant createdAt) {
        this(id, senderId, senderName, receiverId, type, content, createdAt, null, null, null);
    }
}