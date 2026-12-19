package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.webchat.document.MessageDoc;
import com.webchat.dto.MessageDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.repository.MessageRepository;
import com.webchat.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * {@link ChatService#getMessages(String)} 的历史消息组装逻辑测试。
 *
 * <p>这个方法合并两个数据源：MongoDB（权威历史）与 Redis 热缓存（补最新消息），
 * 再去重、按时间排序。任何一处出错，用户看到的聊天记录顺序就是乱的，
 * 而「顺序乱」在界面上很隐蔽——消息都在，只是位置不对。用测试钉住它。
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceGetMessagesTest {

    private static final String CONV = "p2p:1:2";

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

    private MessageDoc doc(String id, String content, Instant createdAt) {
        MessageDoc d = new MessageDoc(1L, "Alice", 2L, CONV, "P2P", content);
        d.setId(id);
        d.setCreatedAt(createdAt);
        return d;
    }

    private MessageDTO dto(String id, String content, Instant createdAt) {
        return new MessageDTO(id, 1L, "Alice", 2L, "P2P", content, createdAt);
    }

    private String hotJson(MessageDTO dto) throws Exception {
        return mapper.writeValueAsString(dto);
    }

    @Test
    @DisplayName("历史消息按时间升序返回，即使仓储返回乱序")
    void messagesAreSortedByTimeAscending() {
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z");
        Instant t2 = Instant.parse("2026-01-02T00:00:00Z");
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(CONV))
                .thenReturn(List.of(doc("m2", "second", t2), doc("m1", "first", t1)));
        when(stateStore.getHotMessages(anyString(), anyInt())).thenReturn(List.of());

        List<MessageDTO> result = service.getMessages(CONV);

        assertThat(result).extracting(MessageDTO::content).containsExactly("first", "second");
    }

    /** 回归测试：热缓存里缺 createdAt 的脏消息曾因 nullsFirst 被排到最顶部（显示成 1970 年）。 */
    @Test
    @DisplayName("createdAt 为 null 的脏消息排到最后，而不是最前")
    void nullCreatedAtSortsLast() {
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z");
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(CONV))
                .thenReturn(List.of(doc("m1", "normal", t1)));
        String dirty =
                "{\"id\":\"h1\",\"senderId\":9,\"senderName\":\"Hot\",\"receiverId\":2,\"type\":\"P2P\",\"content\":\"dirty\"}";
        when(stateStore.getHotMessages(anyString(), anyInt())).thenReturn(List.of(dirty));

        List<MessageDTO> result = service.getMessages(CONV);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).content()).isEqualTo("normal");
        assertThat(result.get(1).content()).as("无时间的脏数据应沉底，不该顶到聊天记录最上面").isEqualTo("dirty");
    }

    @Test
    @DisplayName("热缓存补齐 MongoDB 中缺失的最新消息")
    void hotMessagesFillMissingHistory() throws Exception {
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z");
        Instant t2 = Instant.parse("2026-01-02T00:00:00Z");
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(CONV))
                .thenReturn(List.of(doc("m1", "mongo", t1)));
        when(stateStore.getHotMessages(anyString(), anyInt()))
                .thenReturn(List.of(hotJson(dto("h1", "hot", t2))));

        List<MessageDTO> result = service.getMessages(CONV);

        assertThat(result).extracting(MessageDTO::content).containsExactly("mongo", "hot");
    }

    @Test
    @DisplayName("同 id 以 MongoDB 权威数据为准，不被热缓存覆盖")
    void mongoWinsOverHotCacheForSameId() throws Exception {
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z");
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(CONV))
                .thenReturn(List.of(doc("same", "mongo-version", t1)));
        when(stateStore.getHotMessages(anyString(), anyInt()))
                .thenReturn(List.of(hotJson(dto("same", "hot-version", t1))));

        List<MessageDTO> result = service.getMessages(CONV);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).content()).isEqualTo("mongo-version");
    }

    @Test
    @DisplayName("相同 id 的消息去重后只保留一条")
    void duplicateIdsAreMerged() {
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z");
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(CONV))
                .thenReturn(List.of(doc("m1", "first", t1), doc("m1", "second", t1)));
        when(stateStore.getHotMessages(anyString(), anyInt())).thenReturn(List.of());

        List<MessageDTO> result = service.getMessages(CONV);

        assertThat(result).hasSize(1);
    }

    @Test
    @DisplayName("损坏的热缓存 JSON 被跳过，不阻断历史读取")
    void malformedHotJsonIsSkipped() {
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z");
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(CONV))
                .thenReturn(List.of(doc("m1", "normal", t1)));
        when(stateStore.getHotMessages(anyString(), anyInt())).thenReturn(List.of("not-json"));

        List<MessageDTO> result = service.getMessages(CONV);

        assertThat(result).extracting(MessageDTO::content).containsExactly("normal");
    }

    @Test
    @DisplayName("空会话返回空列表")
    void emptyConversationReturnsEmpty() {
        when(msgRepo.findByConversationKeyOrderByCreatedAtAsc(CONV)).thenReturn(List.of());
        when(stateStore.getHotMessages(anyString(), anyInt())).thenReturn(List.of());

        assertThat(service.getMessages(CONV)).isEmpty();
    }
}
