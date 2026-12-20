package com.webchat.dto;

import java.time.LocalDateTime;

/** 好友请求的对外视图：带发送方用户名/昵称，前端不必再显示「用户 #123」这类原始 id。 */
public record FriendRequestDTO(
        Long id, Long fromUserId, String fromUsername, String fromNickname, LocalDateTime createdAt) {}
