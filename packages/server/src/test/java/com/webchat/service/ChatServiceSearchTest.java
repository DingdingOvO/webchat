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
import com.webchat.kvstore.MessageStore;
import com.webchat.repository.UserRepository;
import com.webchat.util.ForbiddenException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

/**
 * 消息搜索的行为测试（TDD）。
 *
 * <p>搜索是隐私敏感操作：必须复用会话归属校验，绝不能让 A 搜到 B 的私聊内容。 这些测试先于实现编写，钉住「越权不可见 / 撤回不可见 / 关键词转义」三条底线。
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceSearchTest {

    private static final String CONV = "p2p:1:2";

    @Mock private MessageStore msgRepo;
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

    private MessageDoc doc(String id, String content, boolean recalled) {
        MessageDoc d = new MessageDoc(1L, "Alice", 2L, CONV, "P2P", content);
        d.setId(id);
        d.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        d.setRecalled(recalled);
        return d;
    }

    @Test
    @DisplayName("会话内搜索：有权用户在指定会话里搜到匹配消息")
    void searchWithinConversationReturnsMatches() {
        when(msgRepo.searchByKeywordAndConversation(anyString(), anyString(), anyInt()))
                .thenReturn(List.of(doc("m1", "明天开会讨论方案", false)));

        var result = service.searchMessages("开会", 1L, CONV, 50);

        assertThat(result).extracting("content").containsExactly("明天开会讨论方案");
    }

    @Test
    @DisplayName("越权搜索：非会话参与者被拒绝，且不查询数据库")
    void searchRejectsNonParticipant() {
        String alienConv = "p2p:8:9";

        assertThatThrownBy(() -> service.searchMessages("关键词", 1L, alienConv, 50))
                .isInstanceOf(ForbiddenException.class);

        verify(msgRepo, never()).searchByKeywordAndConversation(anyString(), anyString(), anyInt());
    }

    @Test
    @DisplayName("群会话搜索：非群成员被拒绝")
    void searchRejectsNonGroupMember() {
        when(groupService.getGroupMemberIds(99L)).thenReturn(List.of(5L, 6L));

        assertThatThrownBy(() -> service.searchMessages("关键词", 1L, "group:99", 50))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("群会话搜索：群成员可搜索")
    void searchAllowsGroupMember() {
        when(groupService.getGroupMemberIds(99L)).thenReturn(List.of(1L, 6L));
        when(msgRepo.searchByKeywordAndConversation(anyString(), anyString(), anyInt()))
                .thenReturn(List.of());

        var result = service.searchMessages("关键词", 1L, "group:99", 50);

        assertThat(result).isEmpty();
        verify(msgRepo).searchByKeywordAndConversation(anyString(), anyString(), anyInt());
    }

    @Test
    @DisplayName("空关键词返回空列表，不触发数据库查询")
    void blankKeywordReturnsEmpty() {
        var result = service.searchMessages("   ", 1L, CONV, 50);

        assertThat(result).isEmpty();
        verify(msgRepo, never()).searchByKeywordAndConversation(anyString(), anyString(), anyInt());
    }

    @Test
    @DisplayName("已撤回消息不出现在搜索结果中")
    void recalledMessagesAreExcluded() {
        when(msgRepo.searchByKeywordAndConversation(anyString(), anyString(), anyInt()))
                .thenReturn(List.of(doc("m1", "撤回的敏感内容", true)));

        var result = service.searchMessages("敏感", 1L, CONV, 50);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("结果条数受上限约束（防拖库）")
    void resultLimitIsCapped() {
        when(msgRepo.searchByKeywordAndConversation(anyString(), anyString(), anyInt()))
                .thenReturn(List.of());

        service.searchMessages("关键词", 1L, CONV, 100000);

        org.mockito.ArgumentCaptor<Integer> captor =
                org.mockito.ArgumentCaptor.forClass(Integer.class);
        verify(msgRepo).searchByKeywordAndConversation(anyString(), anyString(), captor.capture());
        assertThat(captor.getValue()).isLessThanOrEqualTo(100);
    }

    @Test
    @DisplayName("关键词中的正则元字符被转义，不当作正则执行")
    void regexMetaCharactersAreEscaped() {
        when(msgRepo.searchByKeywordAndConversation(anyString(), anyString(), anyInt()))
                .thenReturn(List.of());

        service.searchMessages(".*", 1L, CONV, 50);

        org.mockito.ArgumentCaptor<String> captor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(msgRepo).searchByKeywordAndConversation(captor.capture(), anyString(), anyInt());
        assertThat(captor.getValue()).doesNotContain(".*").contains("\\.");
    }
}
