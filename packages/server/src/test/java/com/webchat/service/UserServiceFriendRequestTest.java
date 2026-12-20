package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.Friend;
import com.webchat.model.FriendRequest;
import com.webchat.model.User;
import com.webchat.repository.FriendRepository;
import com.webchat.repository.FriendRequestRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.util.ForbiddenException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 好友请求状态机的行为测试。
 *
 * <p>好友是双向社交关系，这一段的用户可见行为最容易被状态机漏洞破坏：
 *
 * <ul>
 *   <li>只能处理「发给自己的」请求——别人之间的请求 id 可枚举，放行即越权；
 *   <li>被拒绝后可以重新发起（否则一次拒绝 = 永久拉黑自己）；
 *   <li>已处理的请求不能再次接受（否则重复建好友对、数据脏）；
 *   <li>互为请求时不能两个都接受（同样产生重复行）。
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class UserServiceFriendRequestTest {

    private static final long ME = 1L;
    private static final long OTHER = 2L;
    private static final long STRANGER = 3L;

    @Mock private UserRepository userRepo;
    @Mock private FriendRepository friendRepo;
    @Mock private FriendRequestRepository requestRepo;
    @Mock private RedisStateStore stateStore;

    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(userRepo, friendRepo, requestRepo, stateStore);
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("u" + id);
        return user;
    }

    private static FriendRequest request(long id, long from, long to, FriendRequest.Status status) {
        FriendRequest req = new FriendRequest(from, to);
        req.setId(id);
        req.setStatus(status);
        return req;
    }

    // ---------- 发送请求 ----------

    @Test
    @DisplayName("正常发送：保存一条 PENDING 请求")
    void sendSavesPendingRequest() {
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER)));
        when(friendRepo.existsByUserIdAndFriendId(ME, OTHER)).thenReturn(false);
        when(friendRepo.existsByUserIdAndFriendId(OTHER, ME)).thenReturn(false);
        when(requestRepo.findByFromUserIdAndToUserId(ME, OTHER)).thenReturn(Optional.empty());
        when(requestRepo.findByFromUserIdAndToUserId(OTHER, ME)).thenReturn(Optional.empty());

        service.sendFriendRequest(ME, OTHER);

        ArgumentCaptor<FriendRequest> captor = ArgumentCaptor.forClass(FriendRequest.class);
        verify(requestRepo).save(captor.capture());
        assertThat(captor.getValue().getToUserId()).isEqualTo(OTHER);
        assertThat(captor.getValue().getStatus()).isEqualTo(FriendRequest.Status.PENDING);
    }

    @Test
    @DisplayName("加自己为好友被拒绝")
    void cannotAddSelf() {
        assertThatThrownBy(() -> service.sendFriendRequest(ME, ME))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("自己");
    }

    @Test
    @DisplayName("目标用户不存在被拒绝，而不是静默入库")
    void targetMustExist() {
        when(userRepo.findById(OTHER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.sendFriendRequest(ME, OTHER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不存在");
        verify(requestRepo, never()).save(any());
    }

    @Test
    @DisplayName("目标为 null（缺 userId 字段）被拒绝为参数错误")
    void nullTargetIsRejected() {
        assertThatThrownBy(() -> service.sendFriendRequest(ME, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("已是好友（正向）不能再发请求")
    void alreadyFriendsForward() {
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER)));
        when(friendRepo.existsByUserIdAndFriendId(ME, OTHER)).thenReturn(true);

        assertThatThrownBy(() -> service.sendFriendRequest(ME, OTHER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已是好友");
    }

    @Test
    @DisplayName("已是好友（对方已加我）不能再发请求")
    void alreadyFriendsReverse() {
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER)));
        when(friendRepo.existsByUserIdAndFriendId(ME, OTHER)).thenReturn(false);
        when(friendRepo.existsByUserIdAndFriendId(OTHER, ME)).thenReturn(true);

        assertThatThrownBy(() -> service.sendFriendRequest(ME, OTHER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已是好友");
    }

    @Test
    @DisplayName("已有 PENDING 请求（我→对方）不能重复发送")
    void duplicatePendingForward() {
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER)));
        when(friendRepo.existsByUserIdAndFriendId(ME, OTHER)).thenReturn(false);
        when(friendRepo.existsByUserIdAndFriendId(OTHER, ME)).thenReturn(false);
        when(requestRepo.findByFromUserIdAndToUserId(ME, OTHER))
                .thenReturn(Optional.of(request(9L, ME, OTHER, FriendRequest.Status.PENDING)));

        assertThatThrownBy(() -> service.sendFriendRequest(ME, OTHER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已发送过");
    }

    @Test
    @DisplayName("对方已向我发过 PENDING 请求时，我不能再反向发送（引导去处理现有请求）")
    void reversePendingBlocksNewRequest() {
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER)));
        when(friendRepo.existsByUserIdAndFriendId(ME, OTHER)).thenReturn(false);
        when(friendRepo.existsByUserIdAndFriendId(OTHER, ME)).thenReturn(false);
        lenient().when(requestRepo.findByFromUserIdAndToUserId(ME, OTHER)).thenReturn(Optional.empty());
        when(requestRepo.findByFromUserIdAndToUserId(OTHER, ME))
                .thenReturn(Optional.of(request(10L, OTHER, ME, FriendRequest.Status.PENDING)));

        assertThatThrownBy(() -> service.sendFriendRequest(ME, OTHER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("对方已向你发送");
    }

    @Test
    @DisplayName("曾被拒绝的请求可以重新发起（重置为 PENDING）")
    void rejectedRequestCanBeResent() {
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER)));
        when(friendRepo.existsByUserIdAndFriendId(ME, OTHER)).thenReturn(false);
        when(friendRepo.existsByUserIdAndFriendId(OTHER, ME)).thenReturn(false);
        FriendRequest old = request(9L, ME, OTHER, FriendRequest.Status.REJECTED);
        when(requestRepo.findByFromUserIdAndToUserId(ME, OTHER)).thenReturn(Optional.of(old));

        service.sendFriendRequest(ME, OTHER);

        assertThat(old.getStatus()).isEqualTo(FriendRequest.Status.PENDING);
        verify(requestRepo).save(old);
    }

    // ---------- 接受请求 ----------

    @Test
    @DisplayName("正常接受：请求变 ACCEPTED，双向好友关系建立")
    void acceptCreatesBidirectionalFriendship() {
        FriendRequest req = request(5L, OTHER, ME, FriendRequest.Status.PENDING);
        when(requestRepo.findById(5L)).thenReturn(Optional.of(req));

        service.acceptFriendRequest(5L, ME);

        assertThat(req.getStatus()).isEqualTo(FriendRequest.Status.ACCEPTED);
        ArgumentCaptor<Friend> friendCaptor = ArgumentCaptor.forClass(Friend.class);
        verify(friendRepo, org.mockito.Mockito.times(2)).save(friendCaptor.capture());
        assertThat(friendCaptor.getAllValues())
                .extracting(Friend::getUserId)
                .containsExactlyInAnyOrder(ME, OTHER);
    }

    @Test
    @DisplayName("接受别人之间的请求（我不是接收方）被拒绝（越权）")
    void strangerCannotAcceptOthersRequest() {
        // OTHER 发给 STRANGER 的请求；我（ME）试图接受
        FriendRequest req = request(5L, OTHER, STRANGER, FriendRequest.Status.PENDING);
        when(requestRepo.findById(5L)).thenReturn(Optional.of(req));

        assertThatThrownBy(() -> service.acceptFriendRequest(5L, ME))
                .isInstanceOf(ForbiddenException.class);
        verify(friendRepo, never()).save(any());
    }

    @Test
    @DisplayName("接受不存在的请求报参数错误")
    void acceptUnknownRequestFails() {
        when(requestRepo.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.acceptFriendRequest(404L, ME))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不存在");
    }

    @Test
    @DisplayName("重复接受已处理的请求被拒绝，不重复建好友对")
    void cannotAcceptTwice() {
        FriendRequest req = request(5L, OTHER, ME, FriendRequest.Status.ACCEPTED);
        when(requestRepo.findById(5L)).thenReturn(Optional.of(req));

        assertThatThrownBy(() -> service.acceptFriendRequest(5L, ME))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被处理");
        verify(friendRepo, never()).save(any());
    }

    @Test
    @DisplayName("接受已拒绝的请求被拒绝")
    void cannotAcceptRejected() {
        FriendRequest req = request(5L, OTHER, ME, FriendRequest.Status.REJECTED);
        when(requestRepo.findById(5L)).thenReturn(Optional.of(req));

        assertThatThrownBy(() -> service.acceptFriendRequest(5L, ME))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("已是好友（对方先接受了反向请求）时接受幂等，不重复插入")
    void acceptIsIdempotentWhenAlreadyFriends() {
        FriendRequest req = request(5L, OTHER, ME, FriendRequest.Status.PENDING);
        when(requestRepo.findById(5L)).thenReturn(Optional.of(req));
        // ME→OTHER 方向已存在（对方先接受了反向请求），只缺 OTHER→ME 一条
        when(friendRepo.findByUserIdAndFriendId(OTHER, ME)).thenReturn(Optional.empty());
        when(friendRepo.findByUserIdAndFriendId(ME, OTHER))
                .thenReturn(Optional.of(new Friend(ME, OTHER)));

        assertThatCode(() -> service.acceptFriendRequest(5L, ME)).doesNotThrowAnyException();

        ArgumentCaptor<Friend> friendCaptor = ArgumentCaptor.forClass(Friend.class);
        verify(friendRepo, org.mockito.Mockito.times(1))
                .save(friendCaptor.capture()); // 只补 STRANGER 方向缺失的那一条
        assertThat(friendCaptor.getValue().getUserId()).isEqualTo(OTHER);
        assertThat(friendCaptor.getValue().getFriendId()).isEqualTo(ME);
    }

    // ---------- 拒绝请求 ----------

    @Test
    @DisplayName("正常拒绝：请求变 REJECTED，不建立好友关系")
    void rejectDoesNotCreateFriendship() {
        FriendRequest req = request(5L, OTHER, ME, FriendRequest.Status.PENDING);
        when(requestRepo.findById(5L)).thenReturn(Optional.of(req));

        service.rejectFriendRequest(5L, ME);

        assertThat(req.getStatus()).isEqualTo(FriendRequest.Status.REJECTED);
        verify(friendRepo, never()).save(any());
    }

    @Test
    @DisplayName("拒绝别人之间的请求（我不是接收方）被拒绝（越权）")
    void strangerCannotRejectOthersRequest() {
        FriendRequest req = request(5L, OTHER, STRANGER, FriendRequest.Status.PENDING);
        when(requestRepo.findById(5L)).thenReturn(Optional.of(req));

        assertThatThrownBy(() -> service.rejectFriendRequest(5L, ME))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("拒绝不存在的请求报参数错误")
    void rejectUnknownRequestFails() {
        when(requestRepo.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.rejectFriendRequest(404L, ME))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("拒绝已处理的请求被拒绝（幂等保护）")
    void cannotRejectProcessed() {
        FriendRequest req = request(5L, OTHER, ME, FriendRequest.Status.ACCEPTED);
        when(requestRepo.findById(5L)).thenReturn(Optional.of(req));

        assertThatThrownBy(() -> service.rejectFriendRequest(5L, ME))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被处理");
    }

    // ---------- 好友列表 / 在线状态 ----------

    @Test
    @DisplayName("好友列表带实时在线状态")
    void friendsListCarriesOnlineStatus() {
        lenient()
                .when(friendRepo.findByUserId(ME))
                .thenReturn(java.util.List.of(new Friend(ME, OTHER)));
        when(userRepo.findById(OTHER)).thenReturn(Optional.of(user(OTHER)));
        when(stateStore.isOnline(OTHER)).thenReturn(true);

        assertThat(service.getFriends(ME)).hasSize(1);
        assertThat(service.getFriends(ME).get(0).online()).isTrue();
    }
}
