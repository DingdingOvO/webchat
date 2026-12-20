package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webchat.dto.GroupDTO;
import com.webchat.model.ChatGroup;
import com.webchat.model.ChatGroupMember;
import com.webchat.model.User;
import com.webchat.repository.ChatGroupMemberRepository;
import com.webchat.repository.ChatGroupRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * 群组服务的行为测试：建群校验（幽灵成员/成员去重）、群成员缓存（TTL、损坏回退）与各列表查询。
 *
 * <p>缓存契约是这一层的核心风险点：ChatService 发群消息的成员校验走的就是这份 Redis 缓存，
 * 键名、TTL、内容格式三者中错一个，就会出现「成员被误判非成员」或「陈旧成员表长期生效」。
 * 损坏缓存必须回退查库并覆盖重写，否则表现为「每次都读库」且查不出原因。
 */
@ExtendWith(MockitoExtension.class)
class GroupServiceTest {

    private static final long OWNER = 1L;
    private static final long MEMBER_A = 2L;
    private static final long MEMBER_B = 3L;
    private static final long GROUP_ID = 5L;

    @Mock private ChatGroupRepository groupRepo;
    @Mock private ChatGroupMemberRepository memberRepo;
    @Mock private UserRepository userRepo;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;

    @Captor private ArgumentCaptor<List<ChatGroupMember>> memberListCaptor;

    private ObjectMapper mapper;
    private GroupService service;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper();
        service = new GroupService(groupRepo, memberRepo, userRepo, redis, mapper);
    }

    private static User user(long id) {
        User u = new User("u" + id, "pw", "u" + id);
        u.setId(id);
        return u;
    }

    private static ChatGroup group(long id, String name, long ownerId) {
        ChatGroup g = new ChatGroup(name, ownerId);
        g.setId(id);
        return g;
    }

    /** 模拟真实仓储：save 回写自增 id。 */
    private void stubGroupSave() {
        when(groupRepo.save(any(ChatGroup.class)))
                .thenAnswer(
                        inv -> {
                            ChatGroup g = inv.getArgument(0);
                            g.setId(GROUP_ID);
                            return g;
                        });
    }

    // ---------- 建群 ----------

    @Test
    @DisplayName("幽灵成员（指向不存在的用户）被拒绝，不建群不入成员表")
    void ghostMemberIsRejected() {
        when(userRepo.findById(MEMBER_A)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createGroup("群", OWNER, List.of(MEMBER_A)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("成员不存在");

        verify(groupRepo, never()).save(any());
        verify(memberRepo, never()).saveAll(any());
    }

    @Test
    @DisplayName("群名为空白被拒绝")
    void blankNameIsRejected() {
        assertThatThrownBy(() -> service.createGroup("   ", OWNER, List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("群名不能为空");
    }

    @Test
    @DisplayName("群名超过 100 字符（列宽上限）被拒绝")
    void oversizedNameIsRejected() {
        assertThatThrownBy(() -> service.createGroup("群".repeat(101), OWNER, List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("群名过长");
    }

    @Test
    @DisplayName("memberIds 为 null 时按只有群主处理，不误伤建群")
    void nullMemberIdsCreatesOwnerOnlyGroup() {
        stubGroupSave();
        when(memberRepo.findByGroupId(GROUP_ID))
                .thenReturn(List.of(new ChatGroupMember(group(GROUP_ID, "群", OWNER), OWNER)));
        when(memberRepo.countByGroupId(GROUP_ID)).thenReturn(1L);
        when(redis.opsForValue()).thenReturn(valueOps);

        GroupDTO dto = service.createGroup("群", OWNER, null);

        assertThat(dto.memberCount()).isEqualTo(1);
        assertThat(dto.ownerId()).isEqualTo(OWNER);
    }

    @Test
    @DisplayName("成员去重：重复 id 与群主自身的 id 都不重复插入")
    void memberIdsAreDeduplicated() {
        when(userRepo.findById(OWNER)).thenReturn(Optional.of(user(OWNER)));
        when(userRepo.findById(MEMBER_A)).thenReturn(Optional.of(user(MEMBER_A)));
        stubGroupSave();
        when(memberRepo.findByGroupId(GROUP_ID))
                .thenReturn(
                        List.of(
                                new ChatGroupMember(group(GROUP_ID, "群", OWNER), OWNER),
                                new ChatGroupMember(group(GROUP_ID, "群", OWNER), MEMBER_A)));
        when(memberRepo.countByGroupId(GROUP_ID)).thenReturn(2L);
        when(redis.opsForValue()).thenReturn(valueOps);

        // 2 出现两次、1 是群主：都不应产生第二行 group_members。
        service.createGroup("群", OWNER, List.of(MEMBER_A, MEMBER_A, OWNER));

        verify(memberRepo).saveAll(memberListCaptor.capture());
        assertThat(memberListCaptor.getValue())
                .extracting(ChatGroupMember::getUserId)
                .containsExactly(MEMBER_A);
    }

    @Test
    @DisplayName("建群后成员缓存以 1 小时 TTL 写入 Redis（陈旧成员表不会永久生效）")
    void createGroupCachesMembersWithTtl() {
        when(userRepo.findById(MEMBER_A)).thenReturn(Optional.of(user(MEMBER_A)));
        stubGroupSave();
        when(memberRepo.findByGroupId(GROUP_ID))
                .thenReturn(
                        List.of(
                                new ChatGroupMember(group(GROUP_ID, "群", OWNER), OWNER),
                                new ChatGroupMember(group(GROUP_ID, "群", OWNER), MEMBER_A)));
        when(memberRepo.countByGroupId(GROUP_ID)).thenReturn(2L);
        when(redis.opsForValue()).thenReturn(valueOps);

        service.createGroup("群", OWNER, List.of(MEMBER_A));

        // ChatService 群消息路径读的就是这个键；TTL 限定成员变更后陈旧数据的存活时间。
        verify(valueOps)
                .set(
                        eq("group:members:" + GROUP_ID),
                        eq("[1,2]"),
                        eq(Duration.ofHours(1)));
    }

    // ---------- 群成员缓存读取 ----------

    @Test
    @DisplayName("缓存命中：直接返回成员 id 列表，不查数据库")
    void cachedMemberIdsSkipDatabase() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("group:members:" + GROUP_ID)).thenReturn("[1,2,3]");

        assertThat(service.getGroupMemberIds(GROUP_ID)).containsExactly(1L, 2L, 3L);

        verify(memberRepo, never()).findByGroupId(any());
    }

    @Test
    @DisplayName("缓存未命中：查库返回，并把结果写入缓存")
    void uncachedMemberIdsFallBackToDatabase() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("group:members:" + GROUP_ID)).thenReturn(null);
        when(memberRepo.findByGroupId(GROUP_ID))
                .thenReturn(
                        List.of(
                                new ChatGroupMember(group(GROUP_ID, "g", OWNER), OWNER),
                                new ChatGroupMember(group(GROUP_ID, "g", OWNER), MEMBER_A)));

        assertThat(service.getGroupMemberIds(GROUP_ID)).containsExactly(OWNER, MEMBER_A);

        verify(valueOps).set("group:members:" + GROUP_ID, "[1,2]", Duration.ofHours(1));
    }

    @Test
    @DisplayName("缓存内容损坏：回退查库并覆盖重写缓存，而不是崩掉或永远读库")
    void corruptCacheFallsBackAndRewrites() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("group:members:" + GROUP_ID)).thenReturn("不是合法 JSON");
        when(memberRepo.findByGroupId(GROUP_ID))
                .thenReturn(
                        List.of(
                                new ChatGroupMember(group(GROUP_ID, "g", OWNER), OWNER),
                                new ChatGroupMember(group(GROUP_ID, "g", OWNER), MEMBER_A)));

        assertThat(service.getGroupMemberIds(GROUP_ID)).containsExactly(OWNER, MEMBER_A);

        // 损坏数据被正常结果覆盖：下一次读取即可命中缓存，不会退化为永久打库。
        verify(valueOps).set("group:members:" + GROUP_ID, "[1,2]", Duration.ofHours(1));
    }

    // ---------- 群列表 / 成员资料 ----------

    @Test
    @DisplayName("我的群列表：映射为带成员数的 DTO")
    void userGroupsAreMappedToDtos() {
        ChatGroup g = group(GROUP_ID, "研发群", OWNER);
        when(memberRepo.findByUserId(OWNER)).thenReturn(List.of(new ChatGroupMember(g, OWNER)));
        when(memberRepo.countByGroupId(GROUP_ID)).thenReturn(3L);

        List<GroupDTO> dtos = service.getUserGroups(OWNER);

        assertThat(dtos).hasSize(1);
        assertThat(dtos.get(0).id()).isEqualTo(GROUP_ID);
        assertThat(dtos.get(0).name()).isEqualTo("研发群");
        assertThat(dtos.get(0).ownerId()).isEqualTo(OWNER);
        assertThat(dtos.get(0).memberCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("群成员资料过滤已不存在的用户（脏数据不炸列表）")
    void groupMembersFiltersVanishedUsers() {
        when(memberRepo.findByGroupId(GROUP_ID))
                .thenReturn(
                        List.of(
                                new ChatGroupMember(group(GROUP_ID, "g", OWNER), OWNER),
                                new ChatGroupMember(group(GROUP_ID, "g", OWNER), MEMBER_A),
                                new ChatGroupMember(group(GROUP_ID, "g", OWNER), MEMBER_B)));
        when(userRepo.findById(OWNER)).thenReturn(Optional.of(user(OWNER)));
        when(userRepo.findById(MEMBER_A)).thenReturn(Optional.empty());
        when(userRepo.findById(MEMBER_B)).thenReturn(Optional.of(user(MEMBER_B)));

        assertThat(service.getGroupMembers(GROUP_ID)).hasSize(2);
    }

    @Test
    @DisplayName("群成员 DTO 携带用户名/昵称，在线状态缺省为 false（以推送层为准）")
    void groupMemberDtoCarriesProfile() {
        when(memberRepo.findByGroupId(GROUP_ID))
                .thenReturn(
                        List.of(new ChatGroupMember(group(GROUP_ID, "g", OWNER), OWNER)));
        when(userRepo.findById(OWNER)).thenReturn(Optional.of(user(OWNER)));

        assertThat(service.getGroupMembers(GROUP_ID).get(0).username()).isEqualTo("u1");
        assertThat(service.getGroupMembers(GROUP_ID).get(0).nickname()).isEqualTo("u1");
        assertThat(service.getGroupMembers(GROUP_ID).get(0).online()).isFalse();
    }
}
