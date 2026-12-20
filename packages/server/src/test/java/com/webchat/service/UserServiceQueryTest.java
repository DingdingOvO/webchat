package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.webchat.dto.UserDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.Friend;
import com.webchat.model.FriendRequest;
import com.webchat.model.User;
import com.webchat.repository.FriendRepository;
import com.webchat.repository.FriendRequestRepository;
import com.webchat.repository.UserRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * UserService 查询路径的行为测试：列表 DTO 的字段接线。
 *
 * <p>好友/搜索结果里的「在线状态」来自 Redis（stateStore.isOnline），而不是用户表——接线一旦断掉，
 * 前端永远显示离线，测试必须锁死 stateStore → DTO.online 这条链。lastOnline 为 null（从未上线）
 * 时 DTO 也应为 null 而不是抛 NPE。好友请求列表的发送方资料有「用户已注销」回退，不能把原始 id
 * 漏给前端。
 */
@ExtendWith(MockitoExtension.class)
class UserServiceQueryTest {

    private static final long ME = 1L;
    private static final long OTHER = 2L;
    private static final long GONE = 3L;

    @Mock private UserRepository userRepo;
    @Mock private FriendRepository friendRepo;
    @Mock private FriendRequestRepository requestRepo;
    @Mock private RedisStateStore stateStore;

    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(userRepo, friendRepo, requestRepo, stateStore);
    }

    private static User user(long id, String username, String nickname) {
        User u = new User(username, "pw", nickname);
        u.setId(id);
        return u;
    }

    // ---------- 搜索 ----------

    @Test
    @DisplayName("搜索结果携带实时在线状态（stateStore → DTO.online）")
    void searchResultsCarryOnlineStatus() {
        when(userRepo.searchByKeyword("bob", ME)).thenReturn(List.of(user(OTHER, "bob", "Bob")));
        when(stateStore.isOnline(OTHER)).thenReturn(true);

        List<UserDTO> dtos = service.searchUsers("bob", ME);

        assertThat(dtos).hasSize(1);
        assertThat(dtos.get(0).username()).isEqualTo("bob");
        assertThat(dtos.get(0).nickname()).isEqualTo("Bob");
        assertThat(dtos.get(0).online()).isTrue();
    }

    @Test
    @DisplayName("搜索结果的 lastOnline 如实透传（离线用户也能看到最后在线时间）")
    void searchResultsCarryLastOnline() {
        User u = user(OTHER, "bob", "Bob");
        // 秒位取非零值：LocalDateTime.toString() 会省略值为零的秒位，选 45 保证格式稳定可断言。
        LocalDateTime last = LocalDateTime.of(2026, 1, 1, 10, 30, 45);
        u.setLastOnline(last);
        when(userRepo.searchByKeyword("bob", ME)).thenReturn(List.of(u));

        List<UserDTO> dtos = service.searchUsers("bob", ME);

        assertThat(dtos.get(0).lastOnline()).isEqualTo("2026-01-01T10:30:45");
    }

    @Test
    @DisplayName("从未上线的用户 lastOnline 为 null，DTO 不抛异常")
    void nullLastOnlineMapsToNull() {
        when(userRepo.searchByKeyword("bob", ME))
                .thenReturn(List.of(user(OTHER, "bob", "Bob")));

        assertThat(service.searchUsers("bob", ME).get(0).lastOnline()).isNull();
    }

    // ---------- 好友列表 ----------

    @Test
    @DisplayName("好友列表过滤已被删除的用户，不让脏数据炸列表")
    void friendsFiltersVanishedUsers() {
        when(friendRepo.findByUserId(ME))
                .thenReturn(List.of(new Friend(ME, OTHER), new Friend(ME, GONE)));
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER, "bob", "Bob")));
        when(userRepo.findById(GONE)).thenReturn(Optional.empty());

        assertThat(service.getFriends(ME)).hasSize(1);
        assertThat(service.getFriends(ME).get(0).id()).isEqualTo(OTHER);
    }

    @Test
    @DisplayName("好友列表的在线状态接线：离线时 DTO.online 为 false")
    void friendsCarryOnlineStatus() {
        when(friendRepo.findByUserId(ME)).thenReturn(List.of(new Friend(ME, OTHER)));
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER, "bob", "Bob")));
        when(stateStore.isOnline(OTHER)).thenReturn(false);

        assertThat(service.getFriends(ME).get(0).online()).isFalse();
    }

    // ---------- 待处理好友请求 ----------

    @Test
    @DisplayName("待处理请求组装发送方用户名/昵称，前端不用显示原始 id")
    void pendingRequestsAssembleSenderProfile() {
        FriendRequest req = new FriendRequest(OTHER, ME);
        req.setId(5L);
        when(requestRepo.findByToUserIdAndStatus(ME, FriendRequest.Status.PENDING))
                .thenReturn(List.of(req));
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER, "bob", "Bob")));

        assertThat(service.getPendingRequests(ME)).hasSize(1);
        assertThat(service.getPendingRequests(ME).get(0).id()).isEqualTo(5L);
        assertThat(service.getPendingRequests(ME).get(0).fromUserId()).isEqualTo(OTHER);
        assertThat(service.getPendingRequests(ME).get(0).fromUsername()).isEqualTo("bob");
        assertThat(service.getPendingRequests(ME).get(0).fromNickname()).isEqualTo("Bob");
    }

    @Test
    @DisplayName("发送方已注销时回退「已注销」，而不是把 null 用户名漏给前端")
    void pendingRequestsFallbackForDeletedUser() {
        FriendRequest req = new FriendRequest(OTHER, ME);
        req.setId(5L);
        when(requestRepo.findByToUserIdAndStatus(ME, FriendRequest.Status.PENDING))
                .thenReturn(List.of(req));
        when(userRepo.findById(OTHER)).thenReturn(Optional.empty());

        assertThat(service.getPendingRequests(ME).get(0).fromUsername()).isEqualTo("已注销");
        assertThat(service.getPendingRequests(ME).get(0).fromNickname()).isEqualTo("已注销");
    }

    @Test
    @DisplayName("没有待处理请求时返回空列表")
    void noPendingRequestsReturnsEmptyList() {
        when(requestRepo.findByToUserIdAndStatus(ME, FriendRequest.Status.PENDING))
                .thenReturn(List.of());

        assertThat(service.getPendingRequests(ME)).isEmpty();
    }
}
