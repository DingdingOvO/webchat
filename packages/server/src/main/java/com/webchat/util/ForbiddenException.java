package com.webchat.util;

/**
 * 越权异常：已登录用户试图访问不属于自己的资源。
 *
 * <p>与 {@link UnauthorizedException}（未登录/凭证无效，401）和 {@link BusinessException}（业务参数
 * 问题，400）区分开：请求方身份是合法的，但对目标资源没有权限，应答 403。 若复用 400，客户端会把
 * 「自己没权限」误判为「请求写错了」；若复用 401，会被引导去重新登录——两者都把 排查方向带偏。
 */
public class ForbiddenException extends RuntimeException {

    /** 显式声明，避免序列化/反序列化时因 JVM 自动生成值不同而抛 InvalidClassException */
    private static final long serialVersionUID = 1L;

    public ForbiddenException(String message) {
        super(message);
    }
}
