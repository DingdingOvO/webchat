package com.webchat.config;

import com.webchat.websocket.ChatWebSocketHandler;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    /** 单个文本帧的容器缓冲上限。默认 8KB 会把稍长的消息直接以 1009 断线，聊天场景必须放大。 */
    private static final int TEXT_BUFFER_LIMIT = 64 * 1024;

    private final ChatWebSocketHandler chatWebSocketHandler;
    /** 与 CorsConfig 同源的来源白名单：逗号分隔；默认 * 仅面向本地开发。 */
    private final List<String> allowedOrigins;

    public WebSocketConfig(
            ChatWebSocketHandler chatWebSocketHandler,
            @Value("${webchat.allowed-origins:*}") String allowedOrigins) {
        this.chatWebSocketHandler = chatWebSocketHandler;
        this.allowedOrigins = List.of(allowedOrigins.split(","));
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry
                .addHandler(chatWebSocketHandler, "/ws/chat")
                .setAllowedOrigins(allowedOrigins.toArray(new String[0]));
    }

    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(TEXT_BUFFER_LIMIT);
        container.setMaxBinaryMessageBufferSize(TEXT_BUFFER_LIMIT);
        return container;
    }
}
