package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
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
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 消息撤回的行为约定。
 *
 * <p>撤回是 IM 的基本承诺：发出去的消息在短时间内可以反悔。用户可见行为：
 *
 * <ul>
 *   <li>只有发送者本人能撤回（他人撤回我的消息 = 越权）；
 *   <li>超过时间窗口（2 分钟）后不能撤回（「撤回」不是「编辑历史」）；
 *   <li>撤回后双方看到「已撤回」占位——原内容不可再读（隐私上等于删除）；
 *   <li>撤回事件实时推送到会话双方（与消息推送同构）。
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceRecallTest {

    @Mock private MessageRepository msgRepo;
    @Mock private UserRepository userRepo;
    @Mock private GroupService groupService;
    @Mock private RedisStateStore stateStore;

    private ChatService service;
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @BeforeEach
    void setUp() {
        service = new ChatService(msgRepo, userRepo, groupService, stateStore, mapper);
    }

    private static MessageDoc freshMessage(String id, long senderId, String convKey) {
        MessageDoc doc = new MessageDoc(senderId, "Sender", 2L, convKey, "P2P", "原文内容");
        doc.setId(id);
        doc.setCreatedAt(Instant.now());
        return doc;
    }

    @Test
    @DisplayName("发送者本人撤回：置 recalled、清空原文、推送撤回事件")
    void senderCanRecallOwnMessage() {
        MessageDoc doc = freshMessage("m1", 1L, "p2p:1:2");
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));
        when(msgRepo.save(any(MessageDoc.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        service.recallMessage("m1", 1L);

        assertThat(doc.getRecalled()).isTrue();
        assertThat(doc.getContent()).isEmpty(); // 原文不可再读（隐私等价于删除）
        // 事件实时推送：p2p 会话两个 user 频道都收到（与消息推送同构）= 两次 publish
        verify(stateStore, org.mockito.Mockito.times(2)).publish(anyString(), anyString());
    }

    @Test
    @DisplayName("非发送者撤回被拒绝（越权）且不修改消息")
    void strangerCannotRecallOthersMessage() {
        MessageDoc doc = freshMessage("m1", 1L, "p2p:1:2");
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.recallMessage("m1", 3L))
                .isInstanceOf(ForbiddenException.class);
        assertThat(doc.getRecalled()).isNull(); // 未被改动
        verify(msgRepo, org.mockito.Mockito.never()).save(any());
    }

    @Test
    @DisplayName("超过 2 分钟的消息不能撤回")
    void staleMessageCannotBeRecalled() {
        MessageDoc doc = freshMessage("m1", 1L, "p2p:1:2");
        doc.setCreatedAt(Instant.now().minusSeconds(180)); // 3 分钟前
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.recallMessage("m1", 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("撤回");
    }

    @Test
    @DisplayName("已撤回的消息再次撤回被拒绝（幂等保护）")
    void alreadyRecalledCannotBeRecalledAgain() {
        MessageDoc doc = freshMessage("m1", 1L, "p2p:1:2");
        doc.setRecalled(true);
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.recallMessage("m1", 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已撤回");
    }

    @Test
    @DisplayName("不存在的消息撤回报参数错误")
    void unknownMessageRecallFails() {
        when(msgRepo.findById("nope")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.recallMessage("nope", 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不存在");
    }

    @Test
    @DisplayName("群消息撤回走 group 频道推送")
    void groupRecallPublishesToGroupChannel() {
        MessageDoc doc = freshMessage("m1", 1L, "group:5");
        doc.setReceiverId(5L); // 群消息的 receiverId 即群 ID（真实写入约定）
        doc.setType("GROUP");
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));
        when(msgRepo.save(any(MessageDoc.class))).thenAnswer(inv -> inv.getArgument(0));

        service.recallMessage("m1", 1L);

        verify(stateStore).publish(org.mockito.ArgumentMatchers.eq("group:5"), anyString());
    }

    @Test
    @DisplayName("撤回事件帧结构：action=message-recalled，data 含 id 与会话键")
    void recallEventFrameShape() throws Exception {
        MessageDoc doc = freshMessage("m1", 1L, "p2p:1:2");
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));
        when(msgRepo.save(any(MessageDoc.class))).thenAnswer(inv -> inv.getArgument(0));

        service.recallMessage("m1", 1L);

        org.mockito.ArgumentCaptor<String> captor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(stateStore)
                .publish(org.mockito.ArgumentMatchers.eq("user:2"), captor.capture());
        Map<?, ?> frame = mapper.readValue(captor.getValue(), Map.class);
        assertThat(frame.get("action")).isEqualTo("message-recalled");
        assertThat(((Map<?, ?>) frame.get("data")).get("id")).isEqualTo("m1");
        assertThat(((Map<?, ?>) frame.get("data")).get("conversationKey")).isEqualTo("p2p:1:2");
    }

    @Test
    @DisplayName("历史读取：已撤回消息返回 recalled 标记且不泄漏原文")
    void historyHidesRecalledContent() {
        MessageDoc recalledDoc = freshMessage("m1", 1L, "p2p:1:2");
        recalledDoc.setRecalled(true);
        recalledDoc.setContent(""); // 撤回即清空
        MessageDoc normal = freshMessage("m2", 2L, "p2p:1:2");
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc("p2p:1:2"))
                .thenReturn(java.util.List.of(recalledDoc, normal));
        when(stateStore.getHotMessages(anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(java.util.List.of());

        var result = service.getMessages("p2p:1:2", 1L);

        assertThat(result).hasSize(2);
        assertThat(Boolean.TRUE.equals(result.get(0).recalled())).isTrue();
        assertThat(result.get(0).content()).isEmpty();
        assertThat(Boolean.TRUE.equals(result.get(1).recalled())).isFalse();
    }
}
