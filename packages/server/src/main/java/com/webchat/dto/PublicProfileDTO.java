package com.webchat.dto;

/** 他人可见的公开资料：只含展示字段——用户名/邮箱等账号字段不外泄。 */
public record PublicProfileDTO(
        Long id, String nickname, String avatar, String signature, Boolean online) {}
