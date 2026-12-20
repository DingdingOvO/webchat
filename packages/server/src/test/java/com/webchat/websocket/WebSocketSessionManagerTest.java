package com.webchat.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * 会话管理器并发语义测试。
 *
 * <p>真实场景是「网络闪断 → 指数退避重连」的交错：旧会话的清理与新会话的注册并发执行。
 * 若 remove() 无条件把用户的整个会话 map 删掉，重连用户的新会话就会被「误杀」——
 * 表现为消息静默丢失、在线状态抖动。测试从「预期行为」出发钉住不变量：
 * 断开旧会话绝不影响同用户其他会话的存活与投递。
 */
class WebSocketSessionManagerTest {

    private static WebSocketSession mockSession(String id) throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        when(session.getAttributes()).thenReturn(new java.util.HashMap<>());
        return session;
    }

    @Test
    @DisplayName("同用户多端在线：断开其中一个，另一端仍然可投递")
    void removingOneSessionKeepsOthers() throws Exception {
        WebSocketSessionManager manager = new WebSocketSessionManager();
        WebSocketSession deviceA = mockSession("deviceA");
        WebSocketSession deviceB = mockSession("deviceB");
        manager.add(1L, "deviceA", deviceA);
        manager.add(1L, "deviceB", deviceB);

        manager.remove(1L, "deviceA");

        assertThat(manager.hasSession(1L)).as("另一端仍在线").isTrue();
        assertThat(manager.getSession(1L)).as("另一端仍可投递").isEqualTo(deviceB);
    }

    @Test
    @DisplayName("全部会话断开后用户不在线")
    void removingAllSessionsMarksOffline() throws Exception {
        WebSocketSessionManager manager = new WebSocketSessionManager();
        WebSocketSession deviceA = mockSession("deviceA");
        manager.add(1L, "deviceA", deviceA);

        manager.remove(1L, "deviceA");

        assertThat(manager.hasSession(1L)).isFalse();
        assertThat(manager.getSession(1L)).isNull();
    }

    @Test
    @DisplayName("并发压力不变量：任意交错后，在线会话数与存活断开数守恒（无误杀）")
    void concurrentConnectDisconnectNeverLosesLiveSessions() throws Exception {
        WebSocketSessionManager manager = new WebSocketSessionManager();
        int users = 32;
        int rounds = 200;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean failure = new AtomicBoolean(false);
        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();

        for (int u = 1; u <= users; u++) {
            final long userId = u;
            futures.add(
                    pool.submit(
                            () -> {
                                try {
                                    start.await();
                                    for (int r = 0; r < rounds; r++) {
                                        // 模拟「旧会话断开 + 新会话重连」交错。
                                        String oldId = "u" + userId + "-old-" + r;
                                        String newId = "u" + userId + "-new-" + r;
                                        manager.add(userId, oldId, mockSession(oldId));
                                        manager.add(userId, newId, mockSession(newId));
                                        manager.remove(userId, oldId);
                                        if (!manager.hasSession(userId)) {
                                            failure.set(true);
                                        }
                                        manager.remove(userId, newId);
                                    }
                                } catch (Exception ex) {
                                    failure.set(true);
                                }
                            }));
        }
        start.countDown();
        for (java.util.concurrent.Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(failure.get())
                .as("并发清理不得误杀同用户刚重连的会话")
                .isFalse();
        for (long u = 1; u <= users; u++) {
            assertThat(manager.hasSession(u)).as("user %s 全部断开后应离线", u).isFalse();
        }
    }

    @Test
    @DisplayName("同用户多端：sendToUser 投递全部在线会话（此前只投第一个）")
    void sendToUserDeliversToAllSessions() throws Exception {
        WebSocketSessionManager manager = new WebSocketSessionManager();
        WebSocketSession deviceA = mockSession("deviceA");
        WebSocketSession deviceB = mockSession("deviceB");
        manager.add(1L, "deviceA", deviceA);
        manager.add(1L, "deviceB", deviceB);

        manager.sendToUser(1L, "hello");

        org.mockito.Mockito.verify(deviceA).sendMessage(org.mockito.ArgumentMatchers.any(TextMessage.class));
        org.mockito.Mockito.verify(deviceB).sendMessage(org.mockito.ArgumentMatchers.any(TextMessage.class));
    }

    @Test
    @DisplayName("一端投递失败不阻断另一端（尽力而为）")
    void deliveryFailureOnOneDeviceDoesNotStopOthers() throws Exception {
        WebSocketSessionManager manager = new WebSocketSessionManager();
        WebSocketSession bad = mock(org.springframework.web.socket.WebSocketSession.class);
        when(bad.getId()).thenReturn("bad");
        when(bad.isOpen()).thenReturn(true);
        when(bad.getAttributes()).thenReturn(new java.util.HashMap<>());
        org.mockito.Mockito.doThrow(new java.io.IOException("broken pipe"))
                .when(bad).sendMessage(org.mockito.ArgumentMatchers.any(TextMessage.class));
        WebSocketSession good = mockSession("good");
        manager.add(1L, "bad", bad);
        manager.add(1L, "good", good);

        manager.sendToUser(1L, "hello");

        org.mockito.Mockito.verify(good).sendMessage(org.mockito.ArgumentMatchers.any(TextMessage.class));
    }
}
