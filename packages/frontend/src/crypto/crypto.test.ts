import { webcrypto } from 'node:crypto';
import { beforeAll, describe, expect, it } from 'vitest';
import { base64ToBytes, bytesToBase64, bytesToHex, constantTimeEqual } from './encoding';
import { decrypt, encrypt, MessageChain } from './ratchet';
import {
  dh,
  exportPublicKey,
  generateX25519KeyPair,
  type PublicKeyBundle,
  x3dhInitiatorDerive,
  x3dhResponderDerive,
} from './x3dh';

// jsdom 环境没有 crypto.subtle，注入 Node 的实现
beforeAll(() => {
  Object.defineProperty(globalThis, 'crypto', { value: webcrypto, configurable: true });
  // Node 的 atob/btoa 存在，但确保可用
});

function b64url(bytes: Uint8Array): string {
  return bytesToBase64(bytes).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function fromB64url(s: string): Uint8Array<ArrayBuffer> {
  const padding = '='.repeat((4 - (s.length % 4)) % 4);
  return base64ToBytes((s + padding).replace(/-/g, '+').replace(/_/g, '/'));
}
const importPub = (s: string) =>
  crypto.subtle.importKey('raw', fromB64url(s) as BufferSource, { name: 'X25519' }, false, []);

describe('encoding', () => {
  it('base64 往返', () => {
    const bytes = new Uint8Array([0, 1, 2, 250, 255]);
    expect(Array.from(base64ToBytes(bytesToBase64(bytes)))).toEqual([0, 1, 2, 250, 255]);
  });
  it('hex 与恒定时间比较', () => {
    expect(bytesToHex(new Uint8Array([0x0a, 0xff]))).toBe('0aff');
    expect(constantTimeEqual(new Uint8Array([1, 2]), new Uint8Array([1, 2]))).toBe(true);
    expect(constantTimeEqual(new Uint8Array([1, 2]), new Uint8Array([1, 3]))).toBe(false);
  });
});

describe('X25519 ECDH', () => {
  it('双方用各自私钥+对方公钥派生出相同共享密钥', async () => {
    const a = await generateX25519KeyPair();
    const b = await generateX25519KeyPair();
    const aPub = await exportPublicKey(a.publicKey);
    const bPub = await exportPublicKey(b.publicKey);
    const bPubKey = await importPub(b64url(bPub));
    const aPubKey = await importPub(b64url(aPub));
    const sharedA = await dh(a.privateKey, bPubKey);
    const sharedB = await dh(b.privateKey, aPubKey);
    expect(Array.from(sharedA)).toEqual(Array.from(sharedB));
  });
});

describe('X3DH 握手', () => {
  it('发起方与接收方派生出相同的初始密钥', async () => {
    // Bob 的长期身份密钥
    const bobIdentity = await generateX25519KeyPair();
    const bobSPK = await generateX25519KeyPair();
    const bobOPK = await generateX25519KeyPair();
    // Alice 的身份密钥 + 临时密钥
    const aliceIdentity = await generateX25519KeyPair();
    const aliceEphemeral = await generateX25519KeyPair();

    const bobIdentityB64 = b64url(await exportPublicKey(bobIdentity.publicKey));
    const bobSPKB64 = b64url(await exportPublicKey(bobSPK.publicKey));
    const bobOPKB64 = b64url(await exportPublicKey(bobOPK.publicKey));
    const aliceIdentityB64 = b64url(await exportPublicKey(aliceIdentity.publicKey));
    const aliceEphemeralB64 = b64url(await exportPublicKey(aliceEphemeral.publicKey));

    const bundle: PublicKeyBundle = {
      identityKey: bobIdentityB64,
      signedPreKey: bobSPKB64,
      oneTimePreKey: bobOPKB64,
      signature: '',
    };

    const keyA = await x3dhInitiatorDerive(aliceIdentity.privateKey, aliceEphemeral.privateKey, bundle, importPub);
    const keyB = await x3dhResponderDerive(
      bobSPK.privateKey,
      bobIdentity.privateKey,
      aliceIdentityB64,
      aliceEphemeralB64,
      bobOPK.privateKey,
      importPub,
    );
    expect(Array.from(keyA)).toEqual(Array.from(keyB));
  });

  it('缺少一次性预密钥时双方仍能派生相同密钥', async () => {
    const bobIdentity = await generateX25519KeyPair();
    const bobSPK = await generateX25519KeyPair();
    const aliceIdentity = await generateX25519KeyPair();
    const aliceEphemeral = await generateX25519KeyPair();
    const bobIdentityB64 = b64url(await exportPublicKey(bobIdentity.publicKey));
    const bobSPKB64 = b64url(await exportPublicKey(bobSPK.publicKey));
    const aliceIdentityB64 = b64url(await exportPublicKey(aliceIdentity.publicKey));
    const aliceEphemeralB64 = b64url(await exportPublicKey(aliceEphemeral.publicKey));
    const bundle: PublicKeyBundle = { identityKey: bobIdentityB64, signedPreKey: bobSPKB64, signature: '' };

    const keyA = await x3dhInitiatorDerive(aliceIdentity.privateKey, aliceEphemeral.privateKey, bundle, importPub);
    const keyB = await x3dhResponderDerive(
      bobSPK.privateKey,
      bobIdentity.privateKey,
      aliceIdentityB64,
      aliceEphemeralB64,
      null,
      importPub,
    );
    expect(Array.from(keyA)).toEqual(Array.from(keyB));
  });
});

describe('对称棘轮 + AES-GCM', () => {
  it('每条消息用不同密钥，解密后得到原文', async () => {
    const root = new Uint8Array(32).fill(7);
    const chainA = new MessageChain(root);
    const chainB = new MessageChain(root);
    const msgs = ['第一条', '第二条', '第三条'];
    for (const m of msgs) {
      const { key, index } = await chainA.nextMessageKey();
      const { ciphertext, iv } = await encrypt(m, key);
      const { key: bKey, index: bIndex } = await chainB.nextMessageKey();
      expect(bIndex).toBe(index);
      expect(await decrypt(ciphertext, bKey, iv)).toBe(m);
    }
    expect(chainA.index).toBe(3);
    expect(chainB.index).toBe(3);
  });

  it('篡改密文会导致认证失败', async () => {
    const key = new Uint8Array(32).fill(3);
    const { ciphertext, iv } = await encrypt('机密', key);
    const tampered = new Uint8Array(ciphertext);
    tampered[0] = (tampered[0] ?? 0) ^ 1;
    await expect(decrypt(tampered, key, iv)).rejects.toThrow();
  });

  it('错误密钥无法解密', async () => {
    const { ciphertext, iv } = await encrypt('机密', new Uint8Array(32).fill(1));
    await expect(decrypt(ciphertext, new Uint8Array(32).fill(2), iv)).rejects.toThrow();
  });
});
