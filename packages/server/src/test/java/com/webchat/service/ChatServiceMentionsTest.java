package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.webchat.document.MessageDoc;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.User;
import com.webchat.repository.MessageRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.util.ForbiddenException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 群 @ 提及的行为约定：
 *
 * <ul>
 *   <li>只有群消息可以携带 mentions；被 @ 者必须是群成员（防借 mentions 注入任意提醒）；
 *   <li>@全体成员（mentionAll）仅群主可用，服务端展开为全部成员 id；
 *   <li>mentions 持久化并随消息返回（前端据此渲染高亮与「有人@我」）。
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceMentionsTest {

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

    private void senderAndMembers(List<Long> members) {
        User u = new User("anna", "pw", "Anna");
        u.setId(1L);
        org.mockito.Mockito.lenient().when(userRepo.findById(1L)).thenReturn(Optional.of(u));
        org.mockito.Mockito.lenient().when(groupService.getGroupMemberIds(7L)).thenReturn(members);
    }

    private void persisting() {
        when(msgRepo.save(any(MessageDoc.class)))
                .thenAnswer(
                        inv -> {
                            MessageDoc d = inv.getArgument(0);
                            d.setId("m1");
                            return d;
                        });
    }

    @Test
    @DisplayName("群消息携带合法 mentions：校验通过、持久化、随 DTO 返回")
    void groupMessageCarriesMentions() {
        senderAndMembers(List.of(1L, 2L, 3L));
        persisting();

        var dto = service.sendMessageWithMentions(1L, 7L, "GROUP", "@Bob 开会了", List.of(2L));

        assertThat(dto.mentions()).containsExactly(2L);
    }

    @Test
    @DisplayName("被 @ 的非群成员被拒绝（防任意提醒注入）")
    void mentionNonMemberRejected() {
        senderAndMembers(List.of(1L, 2L));

        assertThatThrownBy(() -> service.sendMessageWithMentions(1L, 7L, "GROUP", "@x", List.of(99L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不在群内");
        verify(msgRepo, never()).save(any());
    }

    @Test
    @DisplayName("@全体成员：仅群主可用，展开为除发送者外的全部成员")
    void mentionAllOnlyOwnerAndExpands() {
        senderAndMembers(List.of(1L, 2L, 3L)); // 群主 1
        org.mockito.Mockito.lenient().when(groupService.isOwner(7L, 1L)).thenReturn(true);
        persisting();

        var dto = service.sendMessageWithMentions(1L, 7L, "GROUP", "@全体成员 开会", List.of(), true);

        assertThat(dto.mentions()).containsExactlyInAnyOrder(2L, 3L); // 不含发送者
    }

    @Test
    @DisplayName("@全体成员：非群主被拒（403 语义）")
    void mentionAllNonOwnerForbidden() {
        // 群主是 9，发送者是 2（普通成员）
        User u = new User("bob", "pw", "Bob");
        u.setId(2L);
        org.mockito.Mockito.lenient().when(userRepo.findById(2L)).thenReturn(Optional.of(u));
        org.mockito.Mockito.lenient().when(groupService.getGroupMemberIds(7L)).thenReturn(List.of(9L, 2L, 3L));
        org.mockito.Mockito.lenient().when(groupService.isOwner(7L, 2L)).thenReturn(false);

        assertThatThrownBy(() -> service.sendMessageWithMentions(2L, 7L, "GROUP", "@全体成员", List.of(), true))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("私聊消息不允许携带 mentions（@ 是群场景语义）")
    void p2pCannotMention() {
        senderAndMembers(List.of(1L, 2L));

        assertThatThrownBy(() -> service.sendMessageWithMentions(1L, 2L, "P2P", "@x", List.of(2L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("群");
    }

    @Test
    @DisplayName("历史读取带出 mentions 字段")
    void historyCarriesMentions() {
        MessageDoc doc = new MessageDoc(1L, "Anna", 7L, "group:7", "GROUP", "@Bob");
        doc.setId("m2");
        doc.setMentions(List.of(2L));
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc("group:7")).thenReturn(List.of(doc));
        when(stateStore.getHotMessages(anyString(), anyInt())).thenReturn(List.of());
        when(groupService.getGroupMemberIds(7L)).thenReturn(List.of(1L, 2L));

        var result = service.getMessages("group:7", 1L);

        assertThat(result.get(0).mentions()).containsExactly(2L);
    }
}
