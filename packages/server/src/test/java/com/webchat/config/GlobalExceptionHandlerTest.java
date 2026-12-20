package com.webchat.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.webchat.util.BusinessException;
import com.webchat.util.UnauthorizedException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常映射的测试。
 *
 * <p>这里曾有一个真实问题：{@code NoResourceFoundException}（路径不存在） 落到了
 * {@code @ExceptionHandler(Exception.class)} 的兜底分支， 被报成 500「服务器内部错误」并打 ERROR 日志。
 *
 * <p>危害是误导排查方向：前端调了一个拼错的或尚未实现的接口， 表现却是「后端崩了」，于是去查服务端故障，而真实原因只是路由不存在。
 *
 * <p>测试锁死「路径不存在 → 404」这一映射。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("路径不存在必须返回 404，不能伪装成 500")
    void missingResourceMapsTo404() {
        ResponseEntity<?> res =
                handler.handleNotFound(
                        new NoResourceFoundException(
                                org.springframework.http.HttpMethod.GET, "/api/health"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).isInstanceOf(Map.class);
    }

    @Test
    @DisplayName("未授权必须是 401")
    void unauthorizedMapsTo401() {
        ResponseEntity<?> res = handler.handleUnauthorized(new UnauthorizedException("未授权"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("业务异常必须是 400，并保留原始消息")
    void businessExceptionMapsTo400WithMessage() {
        ResponseEntity<?> res = handler.handleBusiness(new BusinessException("用户名已存在"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(res.getBody())).contains("用户名已存在");
    }

    @Test
    @DisplayName("真·未知异常仍然是 500 —— 不要把兜底也改没了")
    void genuineUnexpectedErrorStillMapsTo500() {
        ResponseEntity<?> res = handler.handleGeneric(new IllegalStateException("boom"));

        assertThat(res.getStatusCode())
                .as("修复 404 的同时不能把真正的服务端错误也变成 404")
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("未预期 RuntimeException → 500 + 通用文案，不泄漏内部异常消息")
    void runtimeExceptionIs500WithGenericMessage() {
        // 模拟 DB 约束冲突：异常消息含 SQL 片段，绝不能原样回传给客户端
        RuntimeException dbError =
                new RuntimeException("Data too long for column 'avatar' SQL was: INSERT INTO ...");

        ResponseEntity<?> res = handler.handleRuntime(dbError);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(String.valueOf(res.getBody()))
                .contains("服务器内部错误")
                .doesNotContain("Data too long")
                .doesNotContain("INSERT INTO");
    }

    @Test
    @DisplayName("401 由类型化异常决定，不靠异常消息字符串嗅探")
    void unauthorizedRoutingIsTypeBased() {
        // 消息里碰巧含「未授权」的普通 RuntimeException 也走 500，不伪装成 401
        RuntimeException misleading = new RuntimeException("用户说未授权但其实数据库挂了");

        ResponseEntity<?> res = handler.handleRuntime(misleading);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("非法参数异常按 400 对待")
    void illegalArgumentMapsTo400() {
        ResponseEntity<?> res = handler.handleIllegalArgument(new IllegalArgumentException("bad"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("请求体不可读按 400 对待（不是 500）")
    void unreadableBodyMapsTo400() {
        ResponseEntity<?> res =
                handler.handleUnreadable(mockHttpMessageNotReadable());

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("路径参数类型错误按 400 对待")
    void typeMismatchMapsTo400() {
        ResponseEntity<?> res =
                handler.handleTypeMismatch(mockTypeMismatch());

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("限流异常返回 429")
    void rateLimitMapsTo429() {
        ResponseEntity<?> res =
                handler.handleRateLimit(new com.webchat.util.RateLimitException("尝试过于频繁"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    @DisplayName("越权异常返回 403")
    void forbiddenMapsTo403() {
        ResponseEntity<?> res =
                handler.handleForbidden(new com.webchat.util.ForbiddenException("无权访问"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private static org.springframework.http.converter.HttpMessageNotReadableException
            mockHttpMessageNotReadable() {
        return new org.springframework.http.converter.HttpMessageNotReadableException(
                "bad json", (org.springframework.http.HttpInputMessage) null);
    }

    private static org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
            mockTypeMismatch() {
        return new org.springframework.web.method.annotation.MethodArgumentTypeMismatchException(
                "abc", String.class, "id", null, null);
    }
}
