package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 文件消息的行为约定（图片之外：PDF/压缩包等）。
 *
 * <p>用户可见行为：文件以「文件卡」呈现（名称/大小/下载），接收方点击可下载；
 * 下载与历史读取同权限（会话成员——防 IDOR 直链遍历）；上限 2MB。
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceFileTest {

    private static final String FILE_JSON =
            "{\"kind\":\"file\",\"name\":\"报告.pdf\",\"size\":12345,\"mime\":\"application/pdf\"}";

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

    private void senderExists() {
        com.webchat.model.User u = new com.webchat.model.User("alice", "pw", "Alice");
        u.setId(1L);
        when(userRepo.findById(1L)).thenReturn(Optional.of(u));
    }

    @Test
    @DisplayName("发送文件消息：content 为元数据 JSON，落库与推送同构文本消息")
    void fileMessagePersistsWithMetadataJson() {
        senderExists();
        when(msgRepo.save(any(MessageDoc.class)))
                .thenAnswer(inv -> {
                    MessageDoc d = inv.getArgument(0);
                    d.setId("f1");
                    return d;
                });

        var dto = service.sendMessageFile(1L, 2L, "p2p", FILE_JSON);

        assertThat(dto.content()).isEqualTo(FILE_JSON);
        verify(stateStore).incrementUnread(2L, "p2p:1:2");
    }

    @Test
    @DisplayName("文件元数据非法 JSON 被拒绝")
    void malformedFileJsonRejected() {
        assertThatThrownBy(() -> service.sendMessageFile(1L, 2L, "p2p", "not-json"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("文件");
    }

    @Test
    @DisplayName("文件元数据缺 name/size 被拒绝")
    void incompleteFileJsonRejected() {
        assertThatThrownBy(() -> service.sendMessageFile(1L, 2L, "p2p", "{\"kind\":\"file\"}"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("声明大小超 2MB 被拒绝")
    void oversizeFileRejected() {
        String big = "{\"kind\":\"file\",\"name\":\"big.zip\",\"size\":2097153,\"mime\":\"application/zip\"}";
        assertThatThrownBy(() -> service.sendMessageFile(1L, 2L, "p2p", big))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("2MB");
    }

    @Test
    @DisplayName("文件下载归属校验：非会话成员 403（防直链遍历）")
    void downloadRequiresConversationMembership() {
        // 见 ChatController 的归属校验路径：非成员读取被拒
        assertThatThrownBy(() -> service.getMessages("p2p:1:2", 3L))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("isFileContent 判定：kind=file 前缀口径")
    void fileContentPredicate() {
        assertThat(ChatService.isFileContent(FILE_JSON)).isTrue();
        assertThat(ChatService.isFileContent("普通文本")).isFalse();
        assertThat(ChatService.isFileContent(null)).isFalse();
        assertThat(ChatService.isFileContent("data:image/png;base64,xxx")).isFalse();
    }
}
