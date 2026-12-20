import { describe, expect, it } from 'vitest';
import { toPayload, urlBase64ToUint8Array } from './webPush';

describe('urlBase64ToUint8Array', () => {
  it('把 base64url 解码为字节数组，兼容无 padding', () => {
    // "AQID" = [1,2,3]
    expect(Array.from(urlBase64ToUint8Array('AQID'))).toEqual([1, 2, 3]);
  });

  it('处理 URL-safe 字符 - 和 _', () => {
    // "+/8" 的 url-safe 形式是 "-_8" → [251, 255]
    expect(Array.from(urlBase64ToUint8Array('-_8'))).toEqual([251, 255]);
  });
});

describe('toPayload', () => {
  it('从 PushSubscription.toJSON() 提取 endpoint 与 keys', () => {
    const fake = {
      toJSON: () => ({
        endpoint: 'https://push.example/sub/1',
        keys: { p256dh: 'dh', auth: 'auth' },
      }),
    } as unknown as PushSubscription;
    expect(toPayload(fake)).toEqual({
      endpoint: 'https://push.example/sub/1',
      keys: { p256dh: 'dh', auth: 'auth' },
    });
  });

  it('字段不全返回 null', () => {
    const fake = { toJSON: () => ({ endpoint: 'x' }) } as unknown as PushSubscription;
    expect(toPayload(fake)).toBeNull();
  });
});
