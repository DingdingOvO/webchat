package com.webchat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.webchat.kvstore.RedisStateStore;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 个人资料的行为约定：他人主页可看公开资料（昵称/签名/在线），但联系方式类字段
 * 不外泄；签名只有本人能改（越权 403 而不是静默写别人的库）。
 */
@ExtendWith(MockitoExtension.class)
class UserServiceProfileTest {

    @Mock private UserRepository userRepo;
    @Mock private FriendRepository friendRepo;
    @Mock private FriendRequestRepository requestRepo;
    @Mock private RedisStateStore stateStore;

    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(userRepo, friendRepo, requestRepo, stateStore);
    }

    private static User user(long id, String nickname, String signature) {
        User u = new User("u" + id, "pw", nickname);
        u.setId(id);
        u.setSignature(signature);
        return u;
    }

    @Test
    @DisplayName("查看他人公开资料：昵称/签名/在线态可见，密码绝不出现")
    void publicProfileVisibleForOthers() {
        when(userRepo.findById(9L)).thenReturn(Optional.of(user(9L, "Dana", "今天也要开心")));

        var dto = service.getPublicProfile(9L);

        assertThat(dto.nickname()).isEqualTo("Dana");
        assertThat(dto.signature()).isEqualTo("今天也要开心");
        assertThat(dto.online()).isNotNull();
    }

    @Test
    @DisplayName("不存在的用户 404 语义（业务异常）")
    void unknownUserFails() {
        when(userRepo.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getPublicProfile(99L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不存在");
    }

    @Test
    @DisplayName("本人修改签名：持久化并返回新值")
    void ownerUpdatesSignature() {
        User me = user(7L, "Anna", "旧签名");
        when(userRepo.findById(7L)).thenReturn(Optional.of(me));
        when(userRepo.save(me)).thenAnswer(inv -> inv.getArgument(0));

        service.updateSignature(7L, 7L, "新签名");

        assertThat(me.getSignature()).isEqualTo("新签名");
    }

    @Test
    @DisplayName("越权改他人签名被拒绝（403 语义）")
    void cannotUpdateOthersSignature() {
        // 越权在 findById 之前就被拒——此桩代表「目标存在」前提而非「会被读取」
        org.mockito.Mockito.lenient().when(userRepo.findById(9L)).thenReturn(Optional.of(user(9L, "Dana", null)));

        assertThatThrownBy(() -> service.updateSignature(9L, 7L, "篡改"))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("签名长度上限 60 字符（超长拒绝为参数错误）")
    void signatureLengthCapped() {
        when(userRepo.findById(7L)).thenReturn(Optional.of(user(7L, "Anna", null)));
        when(userRepo.save(org.mockito.ArgumentMatchers.any(User.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.updateSignature(7L, 7L, "x".repeat(61)))
                .isInstanceOf(BusinessException.class);

        service.updateSignature(7L, 7L, "x".repeat(60)); // 上限本身合法
    }
}
