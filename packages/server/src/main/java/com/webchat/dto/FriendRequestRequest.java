package com.webchat.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 发送好友请求的请求体：userId 必填且为正数。 */
public record FriendRequestRequest(@NotNull @Positive Long userId) {}
