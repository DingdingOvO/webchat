package com.webchat.e2ee;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * E2EE 公钥目录存储（Redis）。
 *
 * <p>只存公钥——服务端持有私钥就能解密消息，端到端加密就名存实亡。因此这个类的接口 刻意不提供任何「写入私钥」的能力。私钥生成后只留在浏览器本地。
 *
 * <p>一次性预密钥（one-time prekey）领取后即删除：一个 prekey 只用一次， 这是 Signal 前向保密的关键（同一 prekey 复用会让会话密钥可被重放推导）。
 */
@Component
public class KeyBundleStore {

    private static final String KEY_BUNDLE = "e2ee:bundle:%d";
    private static final String KEY_OPK = "e2ee:opk:%d";

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public KeyBundleStore(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    /** 发布/更新用户的公钥包（identity + signed prekey + 签名 + 一批一次性预密钥）。 */
    public void publish(Long userId, KeyBundle bundle) {
        if (!bundle.isValid()) {
            throw new IllegalArgumentException("公钥包不完整");
        }
        try {
            String json = mapper.writeValueAsString(bundle);
            redis.opsForValue().set(KEY_BUNDLE.formatted(userId), json);
            // 一次性预密钥单独存成队列，领取时原子弹出。
            String key = KEY_OPK.formatted(userId);
            redis.delete(key);
            List<String> opks =
                    bundle.oneTimePreKeys() == null ? List.of() : bundle.oneTimePreKeys();
            for (String opk : opks) {
                redis.opsForList().rightPush(key, opk);
            }
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("公钥包序列化失败", ex);
        }
    }

    /** 读取用户的公钥包（含当前剩余的一次性预密钥快照，不消耗）。 */
    public KeyBundle getBundle(Long userId) {
        String json = redis.opsForValue().get(KEY_BUNDLE.formatted(userId));
        if (json == null) {
            return null;
        }
        try {
            KeyBundle base = mapper.readValue(json, KeyBundle.class);
            List<String> remaining = remainingOneTimeKeys(userId);
            return new KeyBundle(
                    base.identityKey(), base.signedPreKey(), base.signature(), remaining);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    /**
     * 领取一个一次性预密钥（用后即焚）。为发起方建立会话时调用。
     *
     * @return 一个 one-time prekey（base64url），或 null（已耗尽）
     */
    public String consumeOneTimeKey(Long userId) {
        return redis.opsForList().leftPop(KEY_OPK.formatted(userId));
    }

    private List<String> remainingOneTimeKeys(Long userId) {
        List<String> all = redis.opsForList().range(KEY_OPK.formatted(userId), 0, -1);
        return all == null ? new ArrayList<>() : new ArrayList<>(all);
    }

    /** 用户是否发布过公钥包（前端据此判断能否开启加密会话）。 */
    public boolean hasBundle(Long userId) {
        return Boolean.TRUE.equals(redis.hasKey(KEY_BUNDLE.formatted(userId)));
    }
}
