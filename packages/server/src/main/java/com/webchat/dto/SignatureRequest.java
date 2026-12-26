package com.webchat.dto;

import jakarta.validation.constraints.Size;

/** 修改个性签名请求体（null=清空；长度上限 60 与服务层一致）。 */
public record SignatureRequest(@Size(max = 60) String signature) {}
