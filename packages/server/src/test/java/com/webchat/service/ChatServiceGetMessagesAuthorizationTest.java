package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.webchat.document.MessageDoc;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.repository.MessageRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.util.ForbiddenException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * {@link ChatService#getMessages(String, Long)} 的会话归属校验测试。
 *
 * <p>会话历史是参与方的私密数据。convKey 规则公开且可枚举（p2p:1:2 / group:5），若读取时不校验
 * 「当前用户是不是这条会话的参与方」，任何持有效 token 的用户都能读到其他两个人的完整聊天记录——
 * 这是越权读取（IDOR），且在界面上完全无声。测试从「预期行为」出发钉住它：
 *
 * <ul>
 *   <li>p2p 会话：只有两个参与方本人能读；
 *   <li>群会话：只有群成员能读；
 *   <li>非参与方读任何会话都必须被拒绝（403 语义），无论会话里有没有消息。
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceGetMessagesAuthorizationTest {

    private static final String P2P = "p2p:1:2";
    private static final String GROUP = "group:5";

    @Mock private MessageRepository msgRepo;
    @Mock private UserRepository userRepo;
    @Mock private GroupService groupService;
    @Mock private RedisStateStore stateStore;

    private ChatService service;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new ChatService(msgRepo, userRepo, groupService, stateStore, mapper);
    }

    /**
     * 预置一份历史消息。用 lenient 桩：在「被拒绝」的用例里鉴权先于查询执行，仓储根本不会被调用——
     * 桩代表的是「会话里确实有数据」这个前提，而不是「会被读取到」这个预期。
     */
    private void historyOf(String convKey, String content) {
        MessageDoc doc = new MessageDoc(1L, "Alice", 2L, convKey, "P2P", content);
        doc.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        org.mockito.Mockito.lenient()
                .when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(convKey))
                .thenReturn(List.of(doc));
        org.mockito.Mockito.lenient()
                .when(stateStore.getHotMessages(anyString(), anyInt()))
                .thenReturn(List.of());
    }

    @Test
    @DisplayName("p2p 参与方本人可以读取会话历史")
    void participantCanReadP2PHistory() {
        historyOf(P2P, "hello");

        assertThat(service.getMessages(P2P, 1L)).hasSize(1);
        assertThat(service.getMessages(P2P, 2L)).hasSize(1);
    }

    @Test
    @DisplayName("p2p 键的任意一方 id 都算参与方（键内顺序无关）")
    void participantRecognizedRegardlessOfKeyOrder() {
        historyOf(P2P, "hello");

        // conversationKey 归一化为小 id 在前，但权限判断不应依赖键内顺序。
        assertThat(service.getMessages("p2p:2:1", 2L)).isNotEmpty();
    }

    @Test
    @DisplayName("第三方用户读取 p2p 会话被拒绝（IDOR）")
    void strangerIsRejectedForP2P() {
        // 会话里确实有消息——被拒绝不是因为「没有数据」，而是「没有权限」。
        historyOf(P2P, "secret");

        assertThatThrownBy(() -> service.getMessages(P2P, 3L))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("无权");
    }

    @Test
    @DisplayName("第三方读取空会话同样被拒绝，不因会话为空而放行")
    void strangerRejectedEvenForEmptyConversation() {
        org.mockito.Mockito.lenient()
                .when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(P2P))
                .thenReturn(List.of());
        org.mockito.Mockito.lenient()
                .when(stateStore.getHotMessages(anyString(), anyInt()))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.getMessages(P2P, 3L))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("群成员可以读取群会话历史")
    void groupMemberCanReadGroupHistory() {
        when(groupService.getGroupMemberIds(5L)).thenReturn(List.of(1L, 2L, 7L));
        historyOf(GROUP, "群消息");

        assertThat(service.getMessages(GROUP, 7L)).hasSize(1);
    }

    @Test
    @DisplayName("非群成员读取群会话被拒绝")
    void nonGroupMemberIsRejected() {
        when(groupService.getGroupMemberIds(5L)).thenReturn(List.of(1L, 2L));
        historyOf(GROUP, "群消息");

        assertThatThrownBy(() -> service.getMessages(GROUP, 3L))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("不存在的群（成员列表为空）读取请求被拒绝，不泄漏群是否存在")
    void unknownGroupIsRejectedWithoutLeakingExistence() {
        when(groupService.getGroupMemberIds(99L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.getMessages("group:99", 3L))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("格式非法的 convKey 返回参数错误，而不是放行或内部错误")
    void malformedConvKeyIsRejectedAsBadRequest() {
        for (String bad :
                new String[] {
                    "", "garbage", "P2P:1-2", "p2p:1", "p2p:1:2:3", "p2p:", "group:", "group:abc"
                }) {
            assertThatThrownBy(() -> service.getMessages(bad, 1L))
                    .as("convKey='%s' 应判为参数非法", bad)
                    .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    @DisplayName("鉴权在查询之前执行：非参与方不会触发任何仓储/缓存查询")
    void authorizationHappensBeforeAnyQuery() {
        // 若校验在查询之后（先查再判），空结果可能被误当成「校验通过」。这里验证根本不发生查询。
        when(groupService.getGroupMemberIds(5L)).thenReturn(List.of(1L, 2L));

        assertThatThrownBy(() -> service.getMessages(GROUP, 3L))
                .isInstanceOf(ForbiddenException.class);
        org.mockito.Mockito.verifyNoInteractions(msgRepo, stateStore);
    }
}
