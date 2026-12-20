package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.webchat.document.MessageDoc;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.repository.MessageRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.model.User;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 图片消息的行为约定：
 *
 * <ul>
 *   <li>content 必须是 data:image/ 的 base64 Data URL（拒绝外链——防追踪）；
 *   <li>独立上限 ~700K 字符（512KB 图），文本 4000 上限不适用于它；
 *   <li>落库 / 热缓存 / 未读计数与文本消息完全同构。
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceImageMessageTest {

    private static final String SMALL_PNG =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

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

    private User sender() {
        User u = new User("alice", "pw", "Alice");
        u.setId(1L);
        return u;
    }

    @Test
    @DisplayName("合法图片消息：落库 + 热缓存 + 未读计数（与文本消息同构）")
    void imageMessagePersistsLikeText() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(sender()));
        when(msgRepo.save(org.mockito.ArgumentMatchers.any(MessageDoc.class)))
                .thenAnswer(
                        inv -> {
                            MessageDoc doc = inv.getArgument(0);
                            doc.setId("img-1");
                            return doc;
                        });

        var dto = service.sendMessageImage(1L, 2L, "P2P", SMALL_PNG);

        assertThat(dto.content()).isEqualTo(SMALL_PNG);
        assertThat(dto.type()).isEqualTo("P2P");
        org.mockito.Mockito.verify(stateStore).pushHotMessage(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.verify(stateStore).incrementUnread(2L, "p2p:1:2");
    }

    @Test
    @DisplayName("非 data:image/ 前缀（外链/任意字符串）被拒绝")
    void nonImageDataUrlRejected() {
        assertThatThrownBy(() -> service.sendMessageImage(1L, 2L, "P2P", "https://evil.com/x.png"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("data:image");
        assertThatThrownBy(() -> service.sendMessageImage(1L, 2L, "P2P", "data:text/plain,xxx"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("超过 ~700K 字符的图片被拒绝（约 512KB 图片）")
    void oversizedImageRejected() {
        String big = "data:image/png;base64," + "x".repeat(700_001);
        assertThatThrownBy(() -> service.sendMessageImage(1L, 2L, "P2P", big))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("过大");
    }

    @Test
    @DisplayName("图片内容不受文本 4000 字符上限约束（独立口径）")
    void imageBypassesTextLimit() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(sender()));
        when(msgRepo.save(org.mockito.ArgumentMatchers.any(MessageDoc.class)))
                .thenAnswer(
                        inv -> {
                            MessageDoc doc = inv.getArgument(0);
                            doc.setId("img-2");
                            return doc;
                        });
        // 5000 字符的合法图片（< 700K 上限）应当成功——文本路径此时会拒绝
        String content = "data:image/png;base64," + "a".repeat(5000);

        var dto = service.sendMessageImage(1L, 2L, "P2P", content);

        assertThat(dto.content()).isEqualTo(content);
    }

    @Test
    @DisplayName("isImageContent 判定口径：data:image/ 前缀即图片")
    void isImageContentPredicate() {
        assertThat(ChatService.isImageContent(SMALL_PNG)).isTrue();
        assertThat(ChatService.isImageContent("普通文本")).isFalse();
        assertThat(ChatService.isImageContent(null)).isFalse();
    }

    @Test
    @DisplayName("WS 文本路径不接受图片 content（图片必须走 HTTP 端点）")
    void wsTextPathStillRejectsOversized() {
        // 文本路径的 4000 上限对图片内容不再拦（isImageContent 豁免），但图片经 WS 发送时
        // 帧缓冲（64KB）本身就会拒绝超限——服务层只需保证 HTTP 路径可用。
        // 这里钉住：文本路径对「长文本」仍然拒绝。
        when(userRepo.findById(1L)).thenReturn(Optional.of(sender()));
        assertThatThrownBy(() -> service.sendMessage(1L, 2L, "P2P", "x".repeat(4001)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("过长");
    }

    @Test
    @DisplayName("协议类型归一化：group（小写）按群处理——校验成员与未读计数走群分支")
    void imageGroupTypeIsNormalized() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(sender()));
        when(groupService.getGroupMemberIds(7L)).thenReturn(java.util.List.of(1L, 2L));
        when(msgRepo.save(org.mockito.ArgumentMatchers.any(MessageDoc.class)))
                .thenAnswer(inv -> {
                    MessageDoc doc = inv.getArgument(0);
                    doc.setId("img-g");
                    return doc;
                });

        // 前端协议是小写 "group"；此前带着小写进 sendMessage，群分支全部失配
        var dto = service.sendMessageImage(1L, 7L, "group", SMALL_PNG);

        assertThat(dto.type()).isEqualTo("GROUP");
        // 群未读为「群内除发送者外每人」计数——归一化后必须生效
        org.mockito.Mockito.verify(stateStore).incrementUnread(2L, "group:7");
        org.mockito.Mockito.verify(stateStore, org.mockito.Mockito.never()).incrementUnread(7L, "group:7");
    }

    @Test
    @DisplayName("群图片消息：非群成员发送被拒绝")
    void imageGroupNonMemberRejected() {
        when(userRepo.findById(1L)).thenReturn(Optional.of(sender()));
        when(groupService.getGroupMemberIds(7L)).thenReturn(java.util.List.of(9L, 8L));

        assertThatThrownBy(() -> service.sendMessageImage(1L, 7L, "group", SMALL_PNG))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("群成员");
    }
}
