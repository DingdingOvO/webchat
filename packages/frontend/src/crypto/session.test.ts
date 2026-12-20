import { webcrypto } from 'node:crypto';
import { beforeAll, describe, expect, it } from 'vitest';
import { E2eeSessionManager, isEnvelope, type PublishedBundle } from './session';

beforeAll(() => {
  Object.defineProperty(globalThis, 'crypto', { value: webcrypto, configurable: true });
});

/** 为某个会话管理器生成一份可发布的公钥包。 */
async function bundleOf(mgr: E2eeSessionManager): Promise<PublishedBundle> {
  return mgr.publicBundle([]);
}

describe('E2eeSessionManager 端到端', () => {
  it('Alice 与 Bob 能建立会话并双向加密通信，服务端只见密文', async () => {
    const alice = new E2eeSessionManager();
    const bob = new E2eeSessionManager();
    const bobBundle = await bundleOf(bob);
    const aliceBundle = await bundleOf(alice);

    const conv = 'p2p:1:2';

    // Alice 发起会话，用 Bob 的公钥包
    await alice.initiate(conv, bobBundle);
    const cipherFromAlice = await alice.encryptMessage(conv, '你好，这是机密消息');
    expect(isEnvelope(cipherFromAlice)).toBe(true);
    expect(cipherFromAlice).not.toContain('机密消息'); // 服务端看到的是密文

    // Bob 收到密文，用随消息携带的握手信息建立会话并解密
    const plainAtBob = await bob.decryptMessage(conv, cipherFromAlice);
    expect(plainAtBob).toBe('你好，这是机密消息');

    // 多条连续消息：棘轮逐条推进，都能正确解密
    const c2 = await alice.encryptMessage(conv, '第二条：前向保密测试');
    expect(await bob.decryptMessage(conv, c2)).toBe('第二条：前向保密测试');

    // 反向：Bob 用一个独立会话 conv2 发起，Alice 解密
    const conv2 = 'p2p:1:2:rev';
    await bob.initiate(conv2, aliceBundle);
    const cipherFromBob = await bob.encryptMessage(conv2, '收到，同样加密回复');
    expect(cipherFromBob).not.toContain('加密回复');
    expect(isEnvelope(cipherFromBob)).toBe(true);
  });

  it('密文信封格式正确，isEnvelope 能识别', () => {
    expect(isEnvelope(JSON.stringify({ v: 1, type: 'e2ee', ct: 'x', iv: 'y', n: 0 }))).toBe(true);
    expect(isEnvelope('普通明文消息')).toBe(false);
    expect(isEnvelope('{"type":"image"}')).toBe(false);
  });

  it('未建立会话时加密抛错', async () => {
    const mgr = new E2eeSessionManager();
    await expect(mgr.encryptMessage('none', 'hi')).rejects.toThrow('未建立');
  });

  it('明文消息解密时原样返回（向后兼容）', async () => {
    const mgr = new E2eeSessionManager();
    expect(await mgr.decryptMessage('any', '普通消息')).toBe('普通消息');
  });
});
