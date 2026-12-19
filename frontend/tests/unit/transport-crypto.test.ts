import { describe, expect, it } from 'vitest';
import { encryptJsonBody, parseTransportHandshake } from '../../src/api/transportCrypto';

function toBase64Url(bytes: Uint8Array): string {
  return btoa(String.fromCharCode(...bytes))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
}

function fromBase64(value: string): Uint8Array {
  const binary = atob(value);
  const bytes = new Uint8Array(binary.length);
  for (let index = 0; index < binary.length; index += 1) bytes[index] = binary.charCodeAt(index);
  return bytes;
}

async function decrypt(key: string, token: string, payload: string): Promise<string> {
  const normalized = key.replace(/-/g, '+').replace(/_/g, '/');
  const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4);
  const raw = new Uint8Array(fromBase64(padded));
  const cryptoKey = await crypto.subtle.importKey('raw', raw, { name: 'AES-GCM' }, false, ['decrypt']);
  const sealed = new Uint8Array(fromBase64(payload));
  const plain = await crypto.subtle.decrypt(
    {
      name: 'AES-GCM',
      iv: sealed.subarray(0, 12),
      additionalData: new TextEncoder().encode(token),
      tagLength: 128,
    },
    cryptoKey,
    sealed.subarray(12),
  );
  return new TextDecoder().decode(plain);
}

function newKey(): string {
  return toBase64Url(crypto.getRandomValues(new Uint8Array(32)));
}

describe('请求体传输加密', () => {
  it('与后端相同格式的密文可以还原出原始 JSON', async () => {
    const key = newKey();
    const token = toBase64Url(crypto.getRandomValues(new Uint8Array(20)));
    const plaintext = JSON.stringify({ loginName: 'demo@example.com', password: 'S3cret!pass' });
    const sealed = await encryptJsonBody(key, token, plaintext);
    expect(sealed).toMatch(/^[A-Za-z0-9+/]+={0,2}$/);
    expect(await decrypt(key, token, sealed)).toBe(plaintext);
  });

  it('每次加密使用不同的随机 IV', async () => {
    const key = newKey();
    const token = toBase64Url(crypto.getRandomValues(new Uint8Array(20)));
    const first = await encryptJsonBody(key, token, '{"a":1}');
    const second = await encryptJsonBody(key, token, '{"a":1}');
    expect(first).not.toBe(second);
    expect(fromBase64(first).subarray(0, 12)).not.toEqual(fromBase64(second).subarray(0, 12));
  });

  it('令牌作为 AAD 绑定，换令牌后无法解密', async () => {
    const key = newKey();
    const token = toBase64Url(crypto.getRandomValues(new Uint8Array(20)));
    const sealed = await encryptJsonBody(key, token, '{"a":1}');
    await expect(decrypt(key, `${token}-other`, sealed)).rejects.toThrow();
    await expect(decrypt(newKey(), token, sealed)).rejects.toThrow();
  });
});

describe('握手响应校验', () => {
  const valid = { token: 'token', key: 'key', algorithm: 'AES-256-GCM', ttlSeconds: 600 };

  it('接受合法响应并规范化算法字段', () => {
    expect(parseTransportHandshake(valid)).toEqual(valid);
  });

  it.each([
    [{ ...valid, token: '' }],
    [{ ...valid, key: '' }],
    [{ ...valid, algorithm: 'AES-128-CBC' }],
    [{ ...valid, ttlSeconds: Number.NaN }],
    [{ token: 'token' }],
    [null],
  ])('拒绝非法响应 %#', (value) => {
    expect(() => parseTransportHandshake(value)).toThrow('传输握手响应格式不正确');
  });
});