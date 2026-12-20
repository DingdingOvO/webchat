package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.webchat.document.MessageDoc;
import com.webchat.dto.MessageDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.User;
import com.webchat.repository.MessageRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** {@link ChatService#sendMessage} 写路径测试：落库、热缓存、未读计数与群成员校验。 */
@ExtendWith(MockitoExtension.class)
class ChatServiceSendMessageTest {

    @Mock private MessageRepository msgRepo;
    @Mock private UserRepository userRepo;
    @Mock private GroupService groupService;
    @Mock private RedisStateStore stateStore;

    private ObjectMapper mapper;
    private ChatService service;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new ChatService(msgRepo, userRepo, groupService, stateStore, mapper);
    }

    private User user(Long id, String name) {
        User u = new User(name, "pw", name);
        u.setId(id);
        return u;
    }

    /** 让 msgRepo.save 回写 id 与 createdAt，模拟真实仓储行为。 */
    private void stubSave() {
        when(msgRepo.save(any(MessageDoc.class)))
                .thenAnswer(
                        inv -> {
                            MessageDoc d = inv.getArgument(0);
                            d.setId("generated-id");
                            d.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
                            return d;
                        });
    }

    @Test
    @DisplayName("P2P 消息落库后返回带 id 的 DTO，并写入热缓存")
    void p2pMessageIsPersistedAndCached() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(user(1L, "alice")));
        stubSave();

        MessageDTO dto = service.sendMessage(1L, 2L, "P2P", "hello");

        assertThat(dto.id()).isEqualTo("generated-id");
        assertThat(dto.senderId()).isEqualTo(1L);
        assertThat(dto.receiverId()).isEqualTo(2L);
        assertThat(dto.content()).isEqualTo("hello");
        assertThat(dto.type()).isEqualTo("P2P");
        verify(stateStore).pushHotMessage(eq("p2p:1:2"), anyString());
    }

    @Test
    @DisplayName("P2P 只给接收方加未读，发送方自己不加")
    void p2pUnreadOnlyForReceiver() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(user(1L, "alice")));
        stubSave();

        service.sendMessage(1L, 2L, "P2P", "hello");

        verify(stateStore).incrementUnread(2L, "p2p:1:2");
        verify(stateStore, never()).incrementUnread(1L, "p2p:1:2");
    }

    @Test
    @DisplayName("P2P 会话键与发送方向无关（A→B 与 B→A 同一键）")
    void p2pConversationKeyIsDirectionAgnostic() {
        when(userRepo.findById(9L)).thenReturn(Optional.of(user(9L, "alice")));
        stubSave();

        MessageDTO dto = service.sendMessage(9L, 3L, "P2P", "hey");

        // 9 > 3，归一化后应为 p2p:3:9
        verify(stateStore).pushHotMessage(eq("p2p:3:9"), anyString());
        assertThat(dto.receiverId()).isEqualTo(3L);
    }

    @Test
    @DisplayName("群消息给除发送者外的所有成员加未读")
    void groupUnreadForOtherMembersOnly() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(user(1L, "alice")));
        when(groupService.getGroupMemberIds(77L)).thenReturn(List.of(1L, 2L, 3L));
        stubSave();

        service.sendMessage(1L, 77L, "GROUP", "hi all");

        verify(stateStore).incrementUnread(2L, "group:77");
        verify(stateStore).incrementUnread(3L, "group:77");
        verify(stateStore, never()).incrementUnread(1L, "group:77");
        verify(stateStore).pushHotMessage(eq("group:77"), anyString());
    }

    @Test
    @DisplayName("非群成员发群消息被拒绝，且不落库")
    void nonMemberCannotPostToGroup() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(user(1L, "alice")));
        when(groupService.getGroupMemberIds(77L)).thenReturn(List.of(2L, 3L));

        assertThatThrownBy(() -> service.sendMessage(1L, 77L, "GROUP", "intruder"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不是该群成员");

        verify(msgRepo, never()).save(any(MessageDoc.class));
        verify(stateStore, never()).pushHotMessage(anyString(), anyString());
    }

    @Test
    @DisplayName("发送方的最近联系人也会被更新")
    void senderContactIsTouched() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(user(1L, "alice")));
        stubSave();

        service.sendMessage(1L, 2L, "P2P", "hello");

        verify(stateStore).touchContact(1L, "p2p:1:2");
        verify(stateStore).touchContact(2L, "p2p:1:2");
    }

    @Test
    @DisplayName("落库的 MessageDoc 携带正确的会话键与类型")
    void persistedDocCarriesConversationKey() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(user(1L, "alice")));
        stubSave();
        ArgumentCaptor<MessageDoc> captor = ArgumentCaptor.forClass(MessageDoc.class);

        service.sendMessage(1L, 2L, "P2P", "hello");

        verify(msgRepo).save(captor.capture());
        MessageDoc saved = captor.getValue();
        assertThat(saved.getConversationKey()).isEqualTo("p2p:1:2");
        assertThat(saved.getType()).isEqualTo("P2P");
        assertThat(saved.getSenderName()).isEqualTo("alice");
    }

    @Test
    @DisplayName("超过 4000 字符的消息被拒绝为参数错误，不落库")
    void oversizedContentIsRejected() {
        when(userRepo.findById(1L)).thenReturn(java.util.Optional.of(user(1L, "Alice")));

        assertThatThrownBy(
                        () -> service.sendMessage(1L, 2L, "P2P", "x".repeat(4001)))
                .isInstanceOf(com.webchat.util.BusinessException.class)
                .hasMessageContaining("过长");

        verify(msgRepo, never()).save(any());
    }
}
