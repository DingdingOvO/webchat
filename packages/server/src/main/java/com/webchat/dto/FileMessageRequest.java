package com.webchat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 文件消息请求体：接收方 + 会话类型 + 文件元数据 JSON。 */
public record FileMessageRequest(
        @NotNull @Positive Long receiverId,
        @NotBlank String type,
        @NotBlank String content) {}
