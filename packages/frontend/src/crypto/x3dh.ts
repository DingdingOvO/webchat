/**
 * X3DH 密钥协商（Signal 协议的核心握手）。
 *
 * 参考：https://signal.org/docs/specifications/x3dh/
 *
 * 本实现用 Web Crypto 的 X25519（ECDH）+ HKDF-SHA256：
 * - 发起方 Alice 持有自己的 identity key + 一次性 ephemeral key；
 * - 接收方 Bob 发布 identity key（IK_B）、signed prekey（SPK_B）、one-time prekey（OPK_B）；
 * - 共享密钥 = HKDF(DH1 || DH2 || DH3 || DH4)，其中：
 *     DH1 = DH(IK_A, SPK_B)
 *     DH2 = DH(EK_A, IK_B)
 *     DH3 = DH(EK_A, SPK_B)
 *     DH4 = DH(EK_A, OPK_B)   （OPK 可选，缺失时省略）
 *
 * 服务端只接触公钥与签名，永不接触任一私钥——这是端到端加密的信任边界。
 */

const subtle = () => crypto.subtle;

/** 一套 X25519 密钥对（Web Crypto 原始 CryptoKey）。 */
export interface KeyPair {
  publicKey: CryptoKey;
  privateKey: CryptoKey;
}

/** 序列化后的公钥（base64url），可安全传给服务端。 */
export interface PublicKeyBundle {
  identityKey: string;
  signedPreKey: string;
  signature: string;
  oneTimePreKey?: string;
}

/** 生成 X25519 密钥对。 */
export async function generateX25519KeyPair(): Promise<KeyPair> {
  return (await subtle().generateKey({ name: 'X25519' }, false, ['deriveBits'])) as unknown as KeyPair;
}

/** 导出 X25519 公钥原始字节（32 字节）。 */
export async function exportPublicKey(key: CryptoKey): Promise<Uint8Array<ArrayBuffer>> {
  const buf = await subtle().exportKey('raw', key);
  return new Uint8Array(buf);
}

/** 导入外部 X25519 公钥（base64url → CryptoKey）。 */
export async function importPublicKey(
  base64url: string,
  decode: (s: string) => Uint8Array<ArrayBuffer>,
): Promise<CryptoKey> {
  return subtle().importKey('raw', decode(base64url) as BufferSource, { name: 'X25519' }, false, []);
}

/** ECDH：用自己的私钥 + 对方公钥派生共享 bits。 */
export async function dh(privateKey: CryptoKey, theirPublicKey: CryptoKey): Promise<Uint8Array<ArrayBuffer>> {
  const bits = await subtle().deriveBits({ name: 'X25519', public: theirPublicKey }, privateKey, 256);
  return new Uint8Array(bits);
}

/** HKDF-SHA256 派生固定长度密钥材料。 */
export async function hkdf(
  inputKeyMaterial: ArrayBuffer,
  salt: Uint8Array,
  info: Uint8Array,
  lengthBytes: number,
): Promise<Uint8Array<ArrayBuffer>> {
  const baseKey = await subtle().importKey('raw', inputKeyMaterial, 'HKDF', false, ['deriveBits']);
  const bits = await subtle().deriveBits(
    { name: 'HKDF', hash: 'SHA-256', salt: salt as BufferSource, info: info as BufferSource },
    baseKey,
    lengthBytes * 8,
  );
  return new Uint8Array(bits);
}

/** 拼接多段 DH 输出（DH1||DH2||DH3||DH4）。 */
export function concatBits(...parts: Uint8Array[]): Uint8Array<ArrayBuffer> {
  const total = parts.reduce((n, p) => n + p.length, 0);
  const out = new Uint8Array(new ArrayBuffer(total));
  let off = 0;
  for (const p of parts) {
    out.set(p, off);
    off += p.length;
  }
  return out;
}

const INFO = new TextEncoder().encode('WebChatX3DH-v1');

/**
 * 发起方（Alice）用 X3DH 派生初始共享密钥。
 *
 * @param identityPrivate 自己的长期身份私钥
 * @param ephemeralPrivate 本次会话生成的临时私钥
 * @param bobBundle 接收方发布的公钥包（identity/signedPre/oneTime）
 * @param importPub 公钥导入函数（传入 base64url → CryptoKey）
 * @param decode base64url 解码函数
 */
export async function x3dhInitiatorDerive(
  identityPrivate: CryptoKey,
  ephemeralPrivate: CryptoKey,
  bobBundle: PublicKeyBundle,
  importPub: (b64: string) => Promise<CryptoKey>,
): Promise<Uint8Array<ArrayBuffer>> {
  const ikB = await importPub(bobBundle.identityKey);
  const spkB = await importPub(bobBundle.signedPreKey);
  const dh1 = await dh(identityPrivate, spkB); // DH(IK_A, SPK_B)
  const dh2 = await dh(ephemeralPrivate, ikB); // DH(EK_A, IK_B)
  const dh3 = await dh(ephemeralPrivate, spkB); // DH(EK_A, SPK_B)
  const parts = [dh1, dh2, dh3];
  if (bobBundle.oneTimePreKey) {
    const opkB = await importPub(bobBundle.oneTimePreKey);
    parts.push(await dh(ephemeralPrivate, opkB)); // DH(EK_A, OPK_B)
  }
  const master = concatBits(...parts);
  return hkdf(master.buffer as ArrayBuffer, new Uint8Array(new ArrayBuffer(32)), INFO, 32);
}

/**
 * 接收方（Bob）用 X3DH 派生同样的初始共享密钥。
 * Bob 用 signed prekey 私钥与 identity 私钥，配合 Alice 的 identity + ephemeral 公钥。
 */
export async function x3dhResponderDerive(
  signedPreKeyPrivate: CryptoKey,
  identityPrivate: CryptoKey,
  aliceIdentityPubB64: string,
  aliceEphemeralPubB64: string,
  oneTimePreKeyPrivate: CryptoKey | null,
  importPub: (b64: string) => Promise<CryptoKey>,
): Promise<Uint8Array<ArrayBuffer>> {
  const ikA = await importPub(aliceIdentityPubB64);
  const ekA = await importPub(aliceEphemeralPubB64);
  const dh1 = await dh(signedPreKeyPrivate, ikA); // DH(SPK_B, IK_A)
  const dh2 = await dh(identityPrivate, ekA); // DH(IK_B, EK_A)
  const dh3 = await dh(signedPreKeyPrivate, ekA); // DH(SPK_B, EK_A)
  const parts = [dh1, dh2, dh3];
  if (oneTimePreKeyPrivate) {
    parts.push(await dh(oneTimePreKeyPrivate, ekA)); // DH(OPK_B, EK_A)
  }
  const master = concatBits(...parts);
  return hkdf(master.buffer as ArrayBuffer, new Uint8Array(new ArrayBuffer(32)), INFO, 32);
}
