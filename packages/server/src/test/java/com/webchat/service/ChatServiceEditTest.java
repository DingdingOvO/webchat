package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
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
 * 消息编辑的行为约定（与撤回同构：2 分钟窗口、仅发送者本人）。
 *
 * <p>编辑与撤回是「改口」的两条路径：撤回是删除（隐私优先），编辑是修正（保留历史语义）。
 * 用户可见行为：改后的内容实时同步到双方，气泡带「已编辑」标记（诚实呈现，不伪装成新消息）。
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceEditTest {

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

    private static MessageDoc fresh(String id, long senderId, String convKey, String content) {
        MessageDoc doc = new MessageDoc(senderId, "Sender", 2L, convKey, "P2P", content);
        doc.setId(id);
        doc.setCreatedAt(Instant.now());
        return doc;
    }

    @Test
    @DisplayName("发送者本人编辑：内容更新、edited 标记、推送编辑事件")
    void senderEditsOwnMessage() throws Exception {
        MessageDoc doc = fresh("m1", 1L, "p2p:1:2", "原文");
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));
        when(msgRepo.save(any(MessageDoc.class))).thenAnswer(inv -> inv.getArgument(0));

        var dto = service.editMessage("m1", 1L, "改后的内容");

        assertThat(doc.getContent()).isEqualTo("改后的内容");
        assertThat(Boolean.TRUE.equals(doc.getEdited())).isTrue();
        assertThat(dto.edited()).isEqualTo(Boolean.TRUE);
        // p2p 双频道推送编辑事件
        verify(stateStore, org.mockito.Mockito.times(2)).publish(anyString(), anyString());
    }

    @Test
    @DisplayName("编辑事件帧：action=message-edited，data 含新内容")
    void editEventFrameShape() throws Exception {
        MessageDoc doc = fresh("m1", 1L, "p2p:1:2", "原文");
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));
        when(msgRepo.save(any(MessageDoc.class))).thenAnswer(inv -> inv.getArgument(0));

        service.editMessage("m1", 1L, "新内容");

        var captor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(stateStore).publish(org.mockito.ArgumentMatchers.eq("user:2"), captor.capture());
        Map<?, ?> frame = mapper.readValue(captor.getValue(), Map.class);
        assertThat(frame.get("action")).isEqualTo("message-edited");
        Map<?, ?> data = (Map<?, ?>) frame.get("data");
        assertThat(data.get("id")).isEqualTo("m1");
        assertThat(data.get("content")).isEqualTo("新内容");
    }

    @Test
    @DisplayName("非发送者编辑被拒绝（越权 403）且不改内容")
    void strangerCannotEdit() {
        MessageDoc doc = fresh("m1", 1L, "p2p:1:2", "原文");
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.editMessage("m1", 3L, "篡改"))
                .isInstanceOf(ForbiddenException.class);
        assertThat(doc.getContent()).isEqualTo("原文");
        verify(msgRepo, never()).save(any());
    }

    @Test
    @DisplayName("超过 2 分钟窗口不能编辑")
    void staleEditRejected() {
        MessageDoc doc = fresh("m1", 1L, "p2p:1:2", "原文");
        doc.setCreatedAt(Instant.now().minusSeconds(180));
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.editMessage("m1", 1L, "改"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("编辑");
    }

    @Test
    @DisplayName("已撤回的消息不能编辑（撤回是终结态）")
    void recalledCannotBeEdited() {
        MessageDoc doc = fresh("m1", 1L, "p2p:1:2", "");
        doc.setRecalled(true);
        when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.editMessage("m1", 1L, "改"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("撤回");
    }

    @Test
    @DisplayName("空内容编辑被拒绝（编辑不是删除，删除走撤回）")
    void blankEditRejected() {
        MessageDoc doc = fresh("m1", 1L, "p2p:1:2", "原文");
        org.mockito.Mockito.lenient().when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.editMessage("m1", 1L, "   "))
                .isInstanceOf(BusinessException.class);
        verify(msgRepo, never()).save(any());
    }

    @Test
    @DisplayName("编辑长度上限与发送一致（4000 字符）")
    void oversizeEditRejected() {
        MessageDoc doc = fresh("m1", 1L, "p2p:1:2", "原文");
        org.mockito.Mockito.lenient().when(msgRepo.findById("m1")).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.editMessage("m1", 1L, "x".repeat(4001)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("过长");
    }

    @Test
    @DisplayName("历史读取带出 edited 标记")
    void historyCarriesEditedFlag() {
        MessageDoc edited = fresh("m1", 1L, "p2p:1:2", "改后");
        edited.setEdited(true);
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc("p2p:1:2"))
                .thenReturn(java.util.List.of(edited));
        when(stateStore.getHotMessages(anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(java.util.List.of());

        var result = service.getMessages("p2p:1:2", 1L);

        assertThat(Boolean.TRUE.equals(result.get(0).edited())).isTrue();
    }
}
