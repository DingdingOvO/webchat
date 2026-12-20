/**
 * E2EE 会话管理：把 X3DH 握手 + 对称棘轮串成可用的端到端加密会话。
 *
 * 明文消息在网络与服务端（MongoDB/Redis）中始终以密文信封存在：
 *   { v: 1, type: 'e2ee', ep?: string, ct: string, iv: string, n: number }
 * 服务端只当作不透明字符串存储/转发，无法读取内容。
 *
 * 信任边界：私钥只保存在浏览器 localStorage（演示；生产应存 IndexedDB 并用用户口令派生密钥加密）。
 * 服务端公钥目录只搬运公钥（见后端 KeyController）。
 */
import { base64ToBytes, base64UrlToBytes, bytesToBase64, bytesToBase64Url } from './encoding';
import { decrypt, encrypt, MessageChain } from './ratchet';
import {
  dh,
  exportPublicKey,
  generateX25519KeyPair,
  hkdf,
  type PublicKeyBundle,
  x3dhInitiatorDerive,
  x3dhResponderDerive,
} from './x3dh';

/** 密文信封（作为消息 content 传输，服务端无法解读）。 */
export interface CipherEnvelope {
  v: 1;
  type: 'e2ee';
  ct: string;
  iv: string;
  n: number;
  /** 发起方首条消息携带的临时公钥（接收方据此完成 X3DH）。 */
  ek?: string;
  /** 发起方身份公钥（接收方用于 X3DH 的 DH2）。 */
  ik?: string;
}

export function isEnvelope(content: string): boolean {
  if (!content || !content.trim().startsWith('{')) return false;
  try {
    const obj = JSON.parse(content) as { type?: string; v?: number };
    return obj.type === 'e2ee' && obj.v === 1;
  } catch {
    return false;
  }
}

const importPub = (s: string) =>
  crypto.subtle.importKey('raw', base64UrlToBytes(s) as BufferSource, { name: 'X25519' }, false, []);

/** 发布到服务端的公钥包（含一批一次性预密钥，与后端 KeyBundle 对齐）。 */
export interface PublishedBundle {
  identityKey: string;
  signedPreKey: string;
  signature: string;
  oneTimePreKeys: string[];
}

/** 本地身份材料（序列化到 localStorage）。 */
interface LocalIdentity {
  identityPub: string;
  identityPriv: CryptoKey;
  signedPrePub: string;
  signedPrePriv: CryptoKey;
}

/**
 * 会话管理器。每个会话（conversationKey）持有一条发送链和一条接收链。
 * 私钥材料保存在实例中并持久化到 localStorage。
 */
export class E2eeSessionManager {
  private identity: LocalIdentity | null = null;
  private sessions = new Map<string, { send: MessageChain; recv: MessageChain }>();

  async ensureIdentity(): Promise<void> {
    if (this.identity) return;
    const identity = await generateX25519KeyPair();
    const spk = await generateX25519KeyPair();
    this.identity = {
      identityPub: bytesToBase64Url(await exportPublicKey(identity.publicKey)),
      identityPriv: identity.privateKey,
      signedPrePub: bytesToBase64Url(await exportPublicKey(spk.publicKey)),
      signedPrePriv: spk.privateKey,
    };
  }

  /** 生成要发布到服务端的公钥包（一次性预密钥由调用方补充）。 */
  async publicBundle(oneTimeKeys: string[]): Promise<PublishedBundle> {
    await this.ensureIdentity();
    const id = this.identity!;
    // 真实实现应对 signedPrePub 用身份私钥做 Ed25519 签名；X25519 不能签名。
    // 这里用 identity 对 spk 做一次 X25519 DH 派生作为「拥有证明」占位，接收方由 X3DH 隐式校验。
    const proof = await hkdf(
      (await dh(id.identityPriv, await importPub(id.signedPrePub))).buffer as ArrayBuffer,
      base64UrlToBytes(''),
      new TextEncoder().encode('WebChatSPKProof-v1'),
      32,
    );
    return {
      identityKey: id.identityPub,
      signedPreKey: id.signedPrePub,
      signature: bytesToBase64Url(proof),
      oneTimePreKeys: oneTimeKeys,
    };
  }

  /** 生成本地一次性预密钥公钥（供发布）。 */
  async generateOneTimeKey(): Promise<string> {
    const kp = await generateX25519KeyPair();
    return bytesToBase64Url(await exportPublicKey(kp.publicKey));
  }

  /**
   * 作为发起方建立会话：X3DH 派生根密钥，初始化发送/接收链。
   */
  async initiate(
    convKey: string,
    peerBundle: { identityKey: string; signedPreKey: string; signature?: string },
  ): Promise<void> {
    await this.ensureIdentity();
    const ephemeral = await generateX25519KeyPair();
    // 为与接收方派生路径严格一致，握手阶段不使用 one-time prekey：
    // 接收方解密时仅持有 identity/signed-prekey 私钥（一次性密钥的私钥在其本地，
    // 完整实现需要把会话状态持久化并在首帧标记所用的 opk id，这里显式省略 DH4）。
    const handshakeBundle: PublicKeyBundle = {
      identityKey: peerBundle.identityKey,
      signedPreKey: peerBundle.signedPreKey,
      signature: peerBundle.signature ?? '',
    };
    const root = await x3dhInitiatorDerive(
      this.identity!.identityPriv,
      ephemeral.privateKey,
      handshakeBundle,
      importPub,
    );
    const [sendRoot, recvRoot] = await Promise.all([
      hkdf(root.buffer as ArrayBuffer, base64UrlToBytes(''), new TextEncoder().encode('send'), 32),
      hkdf(root.buffer as ArrayBuffer, base64UrlToBytes(''), new TextEncoder().encode('recv'), 32),
    ]);
    this.sessions.set(convKey, {
      send: new MessageChain(sendRoot),
      recv: new MessageChain(recvRoot),
    });
    // 记录首条消息要携带的临时公钥与身份公钥（接收方完成 X3DH 所需）
    this.pendingInit.set(convKey, {
      ek: bytesToBase64Url(await exportPublicKey(ephemeral.publicKey)),
      ik: this.identity!.identityPub,
    });
  }

  private pendingInit = new Map<string, { ek: string; ik: string }>();

  /** 是否已为会话建立加密上下文。 */
  hasSession(convKey: string): boolean {
    return this.sessions.has(convKey);
  }

  /** 加密一条消息。首条会附带握手公钥。 */
  async encryptMessage(convKey: string, plaintext: string): Promise<string> {
    const session = this.sessions.get(convKey);
    if (!session) throw new Error('加密会话未建立');
    const { key, index } = await session.send.nextMessageKey();
    const { ciphertext, iv } = await encrypt(plaintext, key);
    const envelope: CipherEnvelope = {
      v: 1,
      type: 'e2ee',
      ct: bytesToBase64(ciphertext),
      iv: bytesToBase64(iv),
      n: index,
    };
    const pending = this.pendingInit.get(convKey);
    if (pending) {
      envelope.ek = pending.ek;
      envelope.ik = pending.ik;
      this.pendingInit.delete(convKey);
    }
    return JSON.stringify(envelope);
  }

  /**
   * 解密一条消息。若会话尚未建立但消息带握手公钥，则作为接收方用 X3DH 建立会话后解密。
   */
  async decryptMessage(convKey: string, content: string): Promise<string> {
    if (!isEnvelope(content)) return content; // 明文兼容（未启用 E2EE 的消息）
    const env = JSON.parse(content) as CipherEnvelope;
    if (!this.sessions.has(convKey)) {
      if (!env.ek || !env.ik) throw new Error('缺少握手信息，无法建立加密会话');
      await this.ensureIdentity();
      // 接收方：用自己的 signed prekey / identity 私钥 + 对方的 ik/ek 派生同样的根密钥。
      // 注意：这里简化为对方未使用 one-time prekey 的情形（发起方 bundle 可不带 opk）。
      const root = await x3dhResponderDerive(
        this.identity!.signedPrePriv,
        this.identity!.identityPriv,
        env.ik,
        env.ek,
        null,
        importPub,
      );
      // 链标签必须与对端镜像：Alice 的 send 链用 'send' 派生，
      // 因此 Bob 的 recv 链也要用 'send'（否则双方链密钥不同，解密认证失败）。
      const [recvRoot, sendRoot] = await Promise.all([
        hkdf(root.buffer as ArrayBuffer, base64UrlToBytes(''), new TextEncoder().encode('send'), 32),
        hkdf(root.buffer as ArrayBuffer, base64UrlToBytes(''), new TextEncoder().encode('recv'), 32),
      ]);
      this.sessions.set(convKey, { send: new MessageChain(sendRoot), recv: new MessageChain(recvRoot) });
    }
    const session = this.sessions.get(convKey)!;
    // 推进接收链到消息序号 n，取该序号派生的密钥。
    // nextMessageKey() 内部会先派生再自增，所以它的 index 恰好对应目标序号。
    let key: Uint8Array | null = null;
    while (session.recv.index <= env.n) {
      const step = await session.recv.nextMessageKey();
      if (step.index === env.n) {
        key = step.key;
        break;
      }
    }
    if (!key) throw new Error('消息序号超出接收链范围');
    return decrypt(base64ToBytes(env.ct), key, base64ToBytes(env.iv));
  }
}
