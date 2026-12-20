package com.webchat.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.webchat.dto.MessageDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.User;
import com.webchat.service.AuthService;
import com.webchat.service.ChatService;
import com.webchat.util.BusinessException;
import java.time.Instant;
import java.util.HashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * WebSocket 帧级协议行为测试。
 *
 * <p>这一层对用户的承诺是：
 *
 * <ul>
 *   <li>一帧坏消息只让这一帧失败（收到 error 回执），绝不杀整条连接——其他功能不受牵连；
 *   <li>首帧 auth 成功才登记会话、广播上线；
 *   <li>所有推送（p2p / typing / presence）都走 Redis 频道跨实例路由，单/多实例行为一致；
 *   <li>心跳帧刷新在线 TTL 并回 pong。
 * </ul>
 */
class ChatWebSocketHandlerTest {

    private AuthService authService;
    private ChatService chatService;
    private WebSocketSessionManager sessionManager;
    private RedisStateStore stateStore;
    private ChatWebSocketHandler handler;
    private WebSocketSession session;
    private HashMap<String, Object> attributes;

    @BeforeEach
    void setUp() throws Exception {
        authService = mock(AuthService.class);
        chatService = mock(ChatService.class);
        sessionManager = mock(WebSocketSessionManager.class);
        stateStore = mock(RedisStateStore.class);
        var webPushService = mock(com.webchat.push.WebPushService.class);
        var groupService = mock(com.webchat.service.GroupService.class);
        org.mockito.Mockito.lenient()
                .when(groupService.getGroupMemberIds(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(java.util.List.of());
        handler =
                new ChatWebSocketHandler(
                        authService,
                        chatService,
                        sessionManager,
                        stateStore,
                        new ObjectMapper().registerModule(new JavaTimeModule()),
                        webPushService,
                        groupService);

        session = mock(WebSocketSession.class);
        attributes = new HashMap<>();
        when(session.getAttributes()).thenReturn(attributes);
        when(session.getId()).thenReturn("test-session");
        when(session.isOpen()).thenReturn(true);
    }

    private void send(String json) throws Exception {
        handler.handleTextMessage(session, new TextMessage(json));
    }

    private TextMessage capturedSend() throws Exception {
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(captor.capture());
        return captor.getValue();
    }

    private void authenticateAs(long userId, String nickname) throws Exception {
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        when(user.getNickname()).thenReturn(nickname);
        when(authService.validateToken("good-token")).thenReturn(user);
        send("{\"type\":\"auth\",\"token\":\"good-token\"}");
    }

    // ---------- 首帧认证 ----------

    @Test
    @DisplayName("认证成功：登记会话 + 置在线 + presence 走 Redis 频道")
    void authRegistersSessionAndPublishesPresence() throws Exception {
        authenticateAs(1L, "Alice");

        verify(sessionManager).add(eq(1L), eq("test-session"), eq(session));
        verify(stateStore).setOnline(1L);
        verify(stateStore).publish(eq("presence"), contains("Alice"));
    }

    @Test
    @DisplayName("认证失败：连接以 4001 关闭，不登记会话")
    void failedAuthClosesWith4001() throws Exception {
        when(authService.validateToken(anyString())).thenThrow(new BusinessException("无效 token"));
        send("{\"type\":\"auth\",\"token\":\"bad\"}");

        ArgumentCaptor<CloseStatus> closeCaptor = ArgumentCaptor.forClass(CloseStatus.class);
        verify(session).close(closeCaptor.capture());
        assertThat(closeCaptor.getValue().getCode()).isEqualTo(4001);
        verify(sessionManager, never()).add(anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("未认证连接发业务帧：拒绝并关闭，不得进入业务处理")
    void businessFrameBeforeAuthIsRejected() throws Exception {
        send("{\"type\":\"p2p\",\"receiverId\":2,\"content\":\"hi\"}");

        verify(session).close(any(CloseStatus.class));
        verify(chatService, never()).sendMessage(anyLong(), anyLong(), anyString(), anyString());
    }

    // ---------- 帧级容错 ----------

    @Test
    @DisplayName("缺 receiverId 的帧：收到 error 回执，连接保持存活")
    void missingReceiverIdYieldsErrorFrameAndKeepsConnection() throws Exception {
        authenticateAs(1L, "Alice");
        send("{\"type\":\"p2p\",\"content\":\"hi\"}");

        assertThat(capturedSend().getPayload()).contains("error").contains("receiverId");
        verify(session, never()).close(any(CloseStatus.class));
    }

    @Test
    @DisplayName("receiverId 非数字：error 回执指明格式问题，连接不断")
    void nonNumericReceiverIdYieldsErrorFrame() throws Exception {
        authenticateAs(1L, "Alice");
        send("{\"type\":\"p2p\",\"receiverId\":\"abc\",\"content\":\"hi\"}");

        assertThat(capturedSend().getPayload()).contains("消息格式错误");
        verify(session, never()).close(any(CloseStatus.class));
    }

    @Test
    @DisplayName("业务拒绝（非群成员发群消息）：error 回执带业务原因，连接保持")
    void businessRejectionKeepsConnectionAlive() throws Exception {
        authenticateAs(1L, "Alice");
        when(chatService.sendMessage(anyLong(), anyLong(), anyString(), anyString()))
                .thenThrow(new BusinessException("你不是该群成员，无法发送消息"));
        send("{\"type\":\"group\",\"receiverId\":5,\"content\":\"hi\"}");

        assertThat(capturedSend().getPayload()).contains("error").contains("不是该群成员");
        verify(session, never()).close(any(CloseStatus.class));
    }

    // ---------- 推送路由 ----------

    @Test
    @DisplayName("p2p 消息推送走 user: 频道（跨实例路由），不再直接本地投递")
    void p2pDeliveryIsRoutedViaRedisChannels() throws Exception {
        authenticateAs(1L, "Alice");
        when(chatService.sendMessage(1L, 2L, "P2P", "hi"))
                .thenReturn(new MessageDTO("m1", 1L, "Alice", 2L, "P2P", "hi", Instant.now()));

        send("{\"type\":\"p2p\",\"receiverId\":2,\"content\":\"hi\"}");

        verify(stateStore).publish(eq("user:2"), contains("hi"));
        verify(stateStore).publish(eq("user:1"), contains("hi"));
        verify(sessionManager, never()).sendToUser(anyLong(), anyString());
    }

    @Test
    @DisplayName("群消息推送走 group: 频道")
    void groupDeliveryIsRoutedViaRedisChannel() throws Exception {
        authenticateAs(1L, "Alice");
        when(chatService.sendMessage(1L, 5L, "GROUP", "hi"))
                .thenReturn(new MessageDTO("m1", 1L, "Alice", 5L, "GROUP", "hi", Instant.now()));

        send("{\"type\":\"group\",\"receiverId\":5,\"content\":\"hi\"}");

        verify(stateStore).publish(eq("group:5"), contains("hi"));
    }

    @Test
    @DisplayName("typing 提示走 user: 频道（跨实例），且带会话键")
    void typingIsRoutedViaRedisChannel() throws Exception {
        authenticateAs(1L, "Alice");
        send("{\"type\":\"typing\",\"receiverId\":2}");

        verify(stateStore).publish(eq("user:2"), contains("typing"));
        verify(stateStore).setTyping(eq(1L), eq("p2p:1:2"));
    }

    // ---------- 心跳 ----------

    @Test
    @DisplayName("ping 帧：刷新在线 TTL 并回 pong")
    void pingRefreshesOnlineTtlAndRepliesPong() throws Exception {
        authenticateAs(1L, "Alice");
        send("{\"type\":\"ping\"}");

        // auth 时 setOnline 一次 + ping 刷新 TTL 一次 = 共两次
        verify(stateStore, org.mockito.Mockito.times(2)).setOnline(1L);
        assertThat(capturedSend().getPayload()).contains("pong");
    }

    // ---------- 已读 ----------

    @Test
    @DisplayName("read 帧按会话键清零未读")
    void readFrameResetsUnread() throws Exception {
        authenticateAs(1L, "Alice");
        send("{\"type\":\"read\",\"conversationKey\":\"p2p:1:2\"}");

        verify(stateStore).resetUnread(1L, "p2p:1:2");
    }

    // ---------- 断开 ----------

    @Test
    @DisplayName("最后一个会话断开：置离线 + presence 广播；还有其他会话则保持在线")
    void disconnectPublishesOfflineOnlyWhenLastSessionGone() throws Exception {
        authenticateAs(1L, "Alice");
        when(sessionManager.hasSession(1L)).thenReturn(false);
        handler.afterConnectionClosed(session, new CloseStatus(1000, "normal"));

        verify(sessionManager).remove(1L, "test-session");
        verify(stateStore).setOffline(1L);
        verify(stateStore).publish(eq("presence"), contains("\"online\":false"));

        // 另一端还在线：不应置离线（此前只有最后一次断开调过一次 setOffline）
        when(sessionManager.hasSession(1L)).thenReturn(true);
        handler.afterConnectionClosed(session, new CloseStatus(1000, "normal"));
        verify(stateStore, org.mockito.Mockito.times(1)).setOffline(anyLong());
    }

    // ---------- 多端未读同步 ----------

    @Test
    @DisplayName("read 帧清未读后向 user: 频道广播 message-read 事件（其他端同步）")
    void readFrameBroadcastsToOwnDevices() throws Exception {
        authenticateAs(1L, "Alice");
        send("{\"type\":\"read\",\"conversationKey\":\"p2p:1:2\"}");

        verify(stateStore).resetUnread(1L, "p2p:1:2");
        verify(stateStore).publish(eq("user:1"), contains("message-read"));
    }

    @Test
    @DisplayName("read 帧缺 conversationKey：不广播不报错")
    void readFrameWithoutKeyIsIgnored() throws Exception {
        authenticateAs(1L, "Alice");
        send("{\"type\":\"read\"}");

        // auth 阶段的 presence 发布不算——只验证不出现 message-read 事件
        verify(stateStore, org.mockito.Mockito.never())
                .publish(org.mockito.ArgumentMatchers.anyString(), contains("message-read"));
    }
}
