/**
 * Double Ratchet 的对称棘轮部分（Signal 协议）。
 *
 * 参考：https://signal.org/docs/specifications/doubleratchet/
 *
 * 每个会话有一条发送链和一条接收链，每条链有一个 chain key。
 * 每发/收一条消息，chain key 经 HKDF 推进，并派生一个独立的 message key，
 * 用后即弃 —— 这就是「前向保密」：即使某条消息密钥泄露，也推不出过去或将来的消息。
 *
 * 完整的 Double Ratchet 还含 DH 棘轮（每次对方换新 ratchet 公钥时重派生 chain key）。
 * 本实现提供对称棘轮 + DH 棘轮的协商接口；DH 棘轮的轮换由会话层驱动（见 session.ts）。
 */

const subtle = () => crypto.subtle;

const CHAIN_INFO = new TextEncoder().encode('WebChatChain-v1');
const MSG_INFO = new TextEncoder().encode('WebChatMsg-v1');

async function hkdfKey(ikm: ArrayBuffer, info: Uint8Array, length = 32): Promise<Uint8Array<ArrayBuffer>> {
  const base = await subtle().importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
  const bits = await subtle().deriveBits(
    {
      name: 'HKDF',
      hash: 'SHA-256',
      salt: new Uint8Array(new ArrayBuffer(32)) as BufferSource,
      info: info as BufferSource,
    },
    base,
    length * 8,
  );
  return new Uint8Array(bits);
}

/** 一条消息棘轮链：持有当前 chain key 与序号。 */
export class MessageChain {
  private chainKey: Uint8Array<ArrayBuffer>;
  public index = 0;

  constructor(rootKey: Uint8Array, initialIndex = 0) {
    this.chainKey = new Uint8Array(rootKey) as Uint8Array<ArrayBuffer>;
    this.index = initialIndex;
  }

  /** 派生下一条消息的密钥，并推进链。返回 { key, index }。 */
  async nextMessageKey(): Promise<{ key: Uint8Array<ArrayBuffer>; index: number }> {
    const key = await hkdfKey(this.chainKey.buffer as ArrayBuffer, MSG_INFO, 32);
    const next = await hkdfKey(this.chainKey.buffer as ArrayBuffer, CHAIN_INFO, 32);
    this.chainKey = next;
    return { key, index: this.index++ };
  }

  /** 导出当前链状态（用于持久化到 IndexedDB；生产实现应加密存储）。 */
  exportState(): { chainKey: string; index: number } {
    return { chainKey: bytesToHex(this.chainKey), index: this.index };
  }
}

function bytesToHex(bytes: Uint8Array): string {
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

export interface EncryptedMessage {
  ciphertext: string; // base64
  iv: string; // base64（12 字节 nonce）
  index: number; // 消息序号，接收方据此推进棘轮
}

/** AES-256-GCM 加密（带认证标签，篡改会被检测）。 */
export async function encrypt(
  plaintext: string,
  key: Uint8Array,
): Promise<{ ciphertext: Uint8Array<ArrayBuffer>; iv: Uint8Array<ArrayBuffer> }> {
  const cryptoKey = await subtle().importKey('raw', key as BufferSource, { name: 'AES-GCM' }, false, ['encrypt']);
  const iv = crypto.getRandomValues(new Uint8Array(new ArrayBuffer(12)));
  const data = new TextEncoder().encode(plaintext);
  const buf = await subtle().encrypt({ name: 'AES-GCM', iv: iv as BufferSource }, cryptoKey, data);
  return { ciphertext: new Uint8Array(buf), iv };
}

/** AES-256-GCM 解密；密钥错误或密文被篡改都会抛错。 */
export async function decrypt(ciphertext: Uint8Array, key: Uint8Array, iv: Uint8Array): Promise<string> {
  const cryptoKey = await subtle().importKey('raw', key as BufferSource, { name: 'AES-GCM' }, false, ['decrypt']);
  const buf = await subtle().decrypt(
    { name: 'AES-GCM', iv: iv as BufferSource },
    cryptoKey,
    ciphertext as BufferSource,
  );
  return new TextDecoder().decode(buf);
}
