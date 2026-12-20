package com.webchat.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 创建群组的请求体：名称必填且限长（ChatGroup.name 列宽 VARCHAR(100)）；成员 id 列表可为空。 */
public record CreateGroupRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 100) List<Long> memberIds) {}
