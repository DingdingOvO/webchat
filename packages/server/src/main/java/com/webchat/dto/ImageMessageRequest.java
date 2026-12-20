package com.webchat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 图片消息请求体：接收方 + 会话类型 + base64 Data URL 内容。 */
public record ImageMessageRequest(
        @NotNull @Positive Long receiverId,
        @NotBlank String type,
        @NotBlank String content) {}
