package com.webchat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 编辑消息请求体：新内容非空且限长（与发送口径一致）。 */
public record EditMessageRequest(@NotBlank @Size(max = 4000) String content) {}
