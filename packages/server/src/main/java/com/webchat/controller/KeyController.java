package com.webchat.controller;

import com.webchat.e2ee.KeyBundle;
import com.webchat.e2ee.KeyBundleStore;
import com.webchat.model.User;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * E2EE 公钥目录 API。
 *
 * <p>服务端只搬运公钥，永不接触私钥。客户端发布自己的公钥包， 建立会话前拉取对方公钥包并领取一个一次性预密钥。
 */
@RestController
@RequestMapping("/api/keys")
public class KeyController {

    private final KeyBundleStore store;
    private final AuthenticationSupport authentication;
    private final UserRepository userRepo;

    public KeyController(
            KeyBundleStore store, AuthenticationSupport authentication, UserRepository userRepo) {
        this.store = store;
        this.authentication = authentication;
        this.userRepo = userRepo;
    }

    /** 发布/轮换自己的公钥包。 */
    @PostMapping("/publish")
    public ResponseEntity<?> publish(
            @RequestBody KeyBundle bundle,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        if (!bundle.isValid()) {
            throw new BusinessException("公钥包不完整（identityKey/signedPreKey/signature 必填）");
        }
        store.publish(me.getId(), bundle);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** 自己的公钥包（用于多端同步）。 */
    @GetMapping("/me")
    public ResponseEntity<?> myBundle(
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        User me = authentication.authenticate(xAuth, auth);
        KeyBundle bundle = store.getBundle(me.getId());
        return bundle == null
                ? ResponseEntity.ok(Map.of("published", false))
                : ResponseEntity.ok(bundle);
    }

    /**
     * 领取对方的公钥包以建立加密会话。
     *
     * <p>会消耗一个一次性预密钥（用后即焚）——领取后立即从对方包里移除， 保证一个 prekey 只用于一次会话建立。
     */
    @GetMapping("/{userId}/bundle")
    public ResponseEntity<?> bundleFor(
            @PathVariable Long userId,
            @RequestHeader(value = AuthenticationSupport.HEADER_X_AUTH_TOKEN, required = false)
                    String xAuth,
            @RequestHeader(value = AuthenticationSupport.HEADER_AUTHORIZATION, required = false)
                    String auth) {
        authentication.authenticate(xAuth, auth);
        if (!userRepo.existsById(userId)) {
            throw new BusinessException("用户不存在");
        }
        KeyBundle bundle = store.getBundle(userId);
        if (bundle == null) {
            return ResponseEntity.ok(Map.of("published", false));
        }
        String opk = store.consumeOneTimeKey(userId);
        return ResponseEntity.ok(
                new KeyBundle(
                        bundle.identityKey(),
                        bundle.signedPreKey(),
                        bundle.signature(),
                        opk == null ? java.util.List.of() : java.util.List.of(opk)));
    }

    /** 对方是否已发布公钥（前端据此显示「端到端加密可用」状态）。 */
    @GetMapping("/{userId}/status")
    public Map<String, Object> status(@PathVariable Long userId) {
        return Map.of("published", store.hasBundle(userId));
    }
}
