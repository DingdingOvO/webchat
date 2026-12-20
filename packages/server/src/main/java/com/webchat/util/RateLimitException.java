package com.webchat.util;

/**
 * 限流异常：短时间内尝试次数过多（如连续登录失败）。
 *
 * <p>与 400（参数错）/401（凭证无效）区分：客户端应停止重试并等待窗口过期，应答 429。
 */
public class RateLimitException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RateLimitException(String message) {
        super(message);
    }
}
