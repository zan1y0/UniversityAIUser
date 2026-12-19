/**
 * 请求体传输加密（浏览器侧）。
 *
 * 与后端 {@code com.kaoyan.ai.security.crypto.AesGcm} 对齐：AES-256-GCM、12 字节随机 IV、128 位认证标签，
 * 载荷格式为 {@code Base64(IV || 密文 || 标签)}；附加认证数据（AAD）为本次握手下发的令牌字符串，
 * 因此密文无法被搬到另一个令牌的请求里重放。
 *
 * 密钥来自 {@code /api/v1/security/handshake} 的响应，只保存在内存中，不写入 localStorage / Cookie。
 */
const WIRE_ALGORITHM = 'AES-256-GCM';
const WEB_CRYPTO_ALGORITHM = 'AES-GCM';
const IV_BYTES = 12;
const TAG_BITS = 128;

export interface TransportHandshake {
  token: string;
  key: string;
  algorithm: string;
  ttlSeconds: number;
}

function base64UrlToBytes(value: string): Uint8Array<ArrayBuffer> {
  const normalized = value.replace(/-/g, '+').replace(/_/g, '/');
  const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4);
  const binary = globalThis.atob(padded);
  const bytes = new Uint8Array(new ArrayBuffer(binary.length));
  for (let index = 0; index < binary.length; index += 1) bytes[index] = binary.charCodeAt(index);
  return bytes;
}

function bytesToBase64(bytes: Uint8Array): string {
  let binary = '';
  const chunk = 0x8000;
  for (let index = 0; index < bytes.length; index += chunk)
    binary += String.fromCharCode(...bytes.subarray(index, index + chunk));
  return globalThis.btoa(binary);
}

async function importKey(key: string): Promise<CryptoKey> {
  return globalThis.crypto.subtle.importKey(
    'raw',
    base64UrlToBytes(key),
    { name: WEB_CRYPTO_ALGORITHM },
    false,
    ['encrypt'],
  );
}

/**
 * 加密 JSON 明文，返回与后端一致的 Base64 密文信封。
 *
 * @param key 握手下发的 Base64URL 密钥
 * @param token 握手令牌，同时作为 AAD
 * @param plaintext 序列化后的 JSON 明文
 * @returns Base64(IV || 密文 || 标签)
 */
export async function encryptJsonBody(key: string, token: string, plaintext: string): Promise<string> {
  const cryptoKey = await importKey(key);
  const iv = globalThis.crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const sealed = new Uint8Array(
    await globalThis.crypto.subtle.encrypt(
      {
        name: WEB_CRYPTO_ALGORITHM,
        iv,
        additionalData: new TextEncoder().encode(token),
        tagLength: TAG_BITS,
      },
      cryptoKey,
      new TextEncoder().encode(plaintext),
    ),
  );
  const payload = new Uint8Array(iv.length + sealed.length);
  payload.set(iv, 0);
  payload.set(sealed, iv.length);
  return bytesToBase64(payload);
}

/**
 * 校验握手响应结构，避免把格式异常的密钥用于加密。
 *
 * @param value 解包后的 data
 * @returns 规范化握手信息
 */
export function parseTransportHandshake(value: unknown): TransportHandshake {
  if (typeof value !== 'object' || value === null) throw new Error('传输握手响应格式不正确');
  const record = value as Record<string, unknown>;
  if (
    typeof record.token !== 'string' ||
    !record.token ||
    typeof record.key !== 'string' ||
    !record.key ||
    record.algorithm !== WIRE_ALGORITHM ||
    typeof record.ttlSeconds !== 'number' ||
    !Number.isFinite(record.ttlSeconds)
  )
    throw new Error('传输握手响应格式不正确');
  return {
    token: record.token,
    key: record.key,
    algorithm: WIRE_ALGORITHM,
    ttlSeconds: record.ttlSeconds,
  };
}