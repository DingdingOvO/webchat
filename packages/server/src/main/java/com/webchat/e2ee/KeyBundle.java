package com.webchat.e2ee;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 用户的 E2EE 公钥包（X3DH 所需）。
 *
 * <p>只包含公钥与签名——服务端<b>永不</b>接触任何私钥，这是端到端加密的信任边界。 私钥只存在于浏览器本地（理想情况存 IndexedDB，且用用户口令派生密钥加密）。
 *
 * @param identityKey 长期身份公钥（base64url, X25519, 32 字节）
 * @param signedPreKey 签名预密钥公钥（base64url）
 * @param signature 身份密钥对 signedPreKey 的签名（base64url，Ed25519）
 * @param oneTimePreKeys 一次性预密钥公钥列表（用后即焚）
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record KeyBundle(
        String identityKey,
        String signedPreKey,
        String signature,
        java.util.List<String> oneTimePreKeys) {

    public boolean isValid() {
        return identityKey != null
                && !identityKey.isBlank()
                && signedPreKey != null
                && !signedPreKey.isBlank()
                && signature != null
                && !signature.isBlank();
    }
}
