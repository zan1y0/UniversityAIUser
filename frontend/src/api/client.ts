import { ApiError, isRecord } from './errors';
import {
  encryptJsonBody,
  parseTransportHandshake,
  type TransportHandshake,
} from './transportCrypto';
export { ApiError, isRecord } from './errors';

const base = (import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/, '');
// 传输加密默认关闭以兼容既有 e2e/契约测试；与后端 APP_CRYPTO_TRANSPORT_REQUIRED 成对开启。
const transportEncryption = import.meta.env.VITE_TRANSPORT_ENCRYPT === 'true';
const inflight = new Map<string, Promise<unknown>>();
let csrfToken: string | undefined;
let csrfRequest: Promise<string> | undefined;
let refreshRequest: Promise<void> | undefined;
let handshake: { value: TransportHandshake; expiresAt: number } | undefined;
let handshakeRequest: Promise<TransportHandshake> | undefined;
// 这些接口本身的 401 表示凭据错误或未登录，不能再用刷新令牌续期。
const publicAuthPaths = new Set([
  '/auth/login',
  '/auth/register',
  '/auth/refresh',
  '/auth/logout',
  '/auth/email/code',
  '/auth/password/reset',
  '/auth/invitation/check',
  '/auth/invitation/activate',
  '/session/login',
  '/session/logout',
  '/session/csrf',
]);
export function clearCsrf() {
  inflight.clear();
  csrfToken = undefined;
  csrfRequest = undefined;
  handshake = undefined;
  handshakeRequest = undefined;
}
/** 供行为采集等非契约请求复用同一份 CSRF 令牌。 */
export function getCsrfToken(): Promise<string> {
  return csrf();
}
/** 暴露握手结果，便于按需预热或测试；只有开启 VITE_TRANSPORT_ENCRYPT 时才真正被请求使用。 */
export function getTransportHandshake(signal?: AbortSignal): Promise<TransportHandshake> {
  return handshakeFor(signal);
}
export function unwrapResult(value: unknown): unknown {
  if (
    !isRecord(value) ||
    typeof value.code !== 'string' ||
    typeof value.message !== 'string' ||
    typeof value.traceId !== 'string'
  )
    throw new ApiError('服务响应不符合接口约定', 'INVALID_RESPONSE');
  if (value.code !== 'OK') throw new ApiError(value.message, value.code, value.traceId);
  if (value.data === null || value.data === undefined)
    throw new ApiError('后端尚未返回业务数据，请检查对应服务。', 'EMPTY_BACKEND', value.traceId);
  return value.data;
}
async function csrf(signal?: AbortSignal): Promise<string> {
  if (csrfToken) return csrfToken;
  csrfRequest ??= (async () => {
    const response = await fetch(`${base}/session/csrf`, {
      credentials: 'include',
      signal,
      headers: { Accept: 'application/json' },
    });
    const raw: unknown = await response.json();
    if (!response.ok)
      throw new ApiError('无法获取登录与操作凭证', 'CSRF_REJECTED', undefined, response.status);
    const data = unwrapResult(raw);
    if (
      !isRecord(data) ||
      typeof data.token !== 'string' ||
      !data.token ||
      data.headerName !== 'X-CSRF-Token'
    )
      throw new ApiError('安全凭证格式不正确', 'INVALID_RESPONSE');
    csrfToken = data.token;
    return csrfToken;
  })();
  try {
    return await csrfRequest;
  } finally {
    csrfRequest = undefined;
  }
}

// 握手令牌短时效（默认 600 秒）。提前 30 秒认为过期，避免请求在传输途中跨越有效期。
async function handshakeFor(signal?: AbortSignal): Promise<TransportHandshake> {
  const now = Date.now();
  if (handshake && handshake.expiresAt > now) return handshake.value;
  handshakeRequest ??= (async () => {
    const response = await fetch(`${base}/security/handshake`, {
      credentials: 'include',
      signal,
      headers: { Accept: 'application/json' },
    });
    const raw: unknown = await response.json().catch(() => undefined);
    if (!response.ok) throw new ApiError('无法获取传输加密令牌', 'HANDSHAKE_REJECTED', undefined, response.status);
    const data = unwrapResult(raw);
    let parsed: TransportHandshake;
    try {
      parsed = parseTransportHandshake(data);
    } catch (error) {
      throw new ApiError((error as Error).message, 'INVALID_RESPONSE');
    }
    handshake = { value: parsed, expiresAt: Date.now() + Math.max(30, parsed.ttlSeconds - 30) * 1000 };
    return parsed;
  })();
  try {
    return await handshakeRequest;
  } finally {
    handshakeRequest = undefined;
  }
}
export interface RequestOptions {
  method?: string;
  body?: unknown;
  signal?: AbortSignal;
  idempotencyKey?: string;
  timeoutMs?: number;
  responseSchema?: (value: unknown) => void;
  binary?: boolean;
}
// 相同业务请求在执行期间共用一个 Promise；请求完成后立即移除，不缓存响应。
export function request(path: string, options: RequestOptions = {}): Promise<unknown> {
  if (options.signal || options.body instanceof FormData) return performRequest(path, options);
  const body = isRecord(options.body)
    ? Object.fromEntries(
        Object.entries(options.body).filter(([name]) => !['requestId', 'eventId'].includes(name)),
      )
    : options.body;
  const key = JSON.stringify([options.method || 'GET', path, body, !!options.binary]);
  const existing = inflight.get(key);
  if (existing) return existing;
  const promise = performRequest(path, options).finally(() => {
    if (inflight.get(key) === promise) inflight.delete(key);
  });
  inflight.set(key, promise);
  return promise;
}
async function performRequest(path: string, options: RequestOptions = {}): Promise<unknown> {
  try {
    try {
      return await withCsrfRetry(path, options);
    } catch (error) {
      const expired =
        error instanceof ApiError &&
        error.status === 401 &&
        error.code === 'UNAUTHENTICATED' &&
        !publicAuthPaths.has(path) &&
        !options.signal?.aborted;
      if (!expired) throw error;
      // 访问 JWT 默认只有 15 分钟；刷新 Cookie 仍有效时先续期再重放原请求，失败才回登录页。
      await renewSession();
      if (options.signal?.aborted) throw new ApiError('操作已停止', 'CANCELLED');
      return await withCsrfRetry(path, replay(options));
    }
  } catch (error) {
    if (error instanceof ApiError && error.status === 401 && error.code === 'UNAUTHENTICATED')
      globalThis.dispatchEvent?.(new Event('auth-expired'));
    throw error;
  }
}
// 重放时重建 FormData，因为浏览器发送后不能再复用同一份条目。
function replay(options: RequestOptions): RequestOptions {
  return {
    ...options,
    body: options.body instanceof FormData ? cloneForm(options.body) : options.body,
  };
}

async function withCsrfRetry(
  path: string,
  options: RequestOptions,
  retriedTransport = false,
): Promise<unknown> {
  try {
    return await attempt(path, options);
  } catch (error) {
    // 后端重启或会话过期后，内存里缓存的令牌会失效；CSRF 在进入业务逻辑前就被拒绝，
    // 因此重取一次令牌再重放不会重复执行业务操作。上传等 FormData 请求需要按原条目重建表单再重放。
    const retry =
      error instanceof ApiError &&
      error.status === 403 &&
      error.code === 'CSRF_REJECTED' &&
      !options.signal?.aborted;
    if (retry) {
      clearCsrf();
      return await attempt(path, replay(options));
    }
    // 握手令牌过期或密钥轮换后，解密失败会返回 400；重新握手并只重放一次，避免死循环。
    const transportRetry =
      !retriedTransport &&
      transportEncryption &&
      error instanceof ApiError &&
      error.status === 400 &&
      error.code === 'INVALID_REQUEST' &&
      /(传输令牌|解密)/.test(error.message) &&
      !options.signal?.aborted;
    if (transportRetry) {
      clearCsrf();
      return await withCsrfRetry(path, replay(options), true);
    }
    throw error;
  }
}

// 并发 401 共用一次续期；Web Locks 让同源多标签页排队，避免重复提交已被轮换的刷新凭证。
async function renewSession(): Promise<void> {
  refreshRequest ??= (async () => {
    const renew = async () => {
      try {
        // 排队期间其他标签页可能已轮换 Cookie，先检查，避免把旧刷新凭证再提交一次。
        await attempt('/auth/me', {});
        return;
      } catch (error) {
        if (!(error instanceof ApiError) || error.status !== 401 || error.code !== 'UNAUTHENTICATED')
          throw error;
      }
      await withCsrfRetry('/auth/refresh', { method: 'POST' });
    };
    if (typeof navigator !== 'undefined' && navigator.locks)
      await navigator.locks.request(`university-ai-refresh:${base}`, renew);
    else await renew();
  })();
  try {
    await refreshRequest;
  } finally {
    refreshRequest = undefined;
  }
}

// FormData 的条目在 fetch 发送后仍可读取，重建一份供 CSRF 失效后的重放使用。
function cloneForm(form: FormData): FormData {
  const copy = new FormData();
  form.forEach((value, name) => copy.append(name, value));
  return copy;
}
async function attempt(path: string, options: RequestOptions = {}): Promise<unknown> {
  if (!path.startsWith('/') || path.startsWith('//'))
    throw new ApiError('无效请求地址', 'INVALID_REQUEST');
  const controller = new AbortController();
  const abort = () => controller.abort();
  if (options.signal?.aborted) abort();
  options.signal?.addEventListener('abort', abort, { once: true });
  const timeout = globalThis.setTimeout(abort, options.timeoutMs ?? 15000);
  try {
    const method = options.method || 'GET';
    const multipart = options.body instanceof FormData;
    const encrypt = transportEncryption && !multipart && !['GET', 'HEAD'].includes(method);
    const headers: Record<string, string> = { Accept: options.binary ? '*/*' : 'application/json' };
    if ((options.body !== undefined || encrypt) && !multipart) headers['Content-Type'] = 'application/json';
    if (!['GET', 'HEAD'].includes(method)) headers['X-CSRF-Token'] = await csrf(controller.signal);
    if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;
    let body: string | FormData | undefined;
    if (multipart) body = options.body as FormData;
    else if (options.body !== undefined) body = JSON.stringify(options.body);
    if (encrypt) {
      // 只加密 JSON 请求体：multipart 上传的二进制内容需要流式处理，不能整体塞进 Base64 信封。
      const session = await handshakeFor(controller.signal);
      headers['X-Crypto'] = session.algorithm;
      headers['X-Crypto-Token'] = session.token;
      body = JSON.stringify({
        data: await encryptJsonBody(session.key, session.token, JSON.stringify(options.body ?? {})),
      });
    }
    const response = await fetch(`${base}${path}`, {
      method,
      credentials: 'include',
      headers,
      body,
      signal: controller.signal,
    });
    if (response.status === 204) return undefined;
    if (response.ok && options.binary) return response.blob();
    let raw: unknown;
    try {
      raw = await response.json();
    } catch {
      throw new ApiError(
        `服务没有返回有效数据（HTTP ${response.status}）`,
        'INVALID_RESPONSE',
        undefined,
        response.status,
      );
    }
    if (!response.ok) {
      if (response.status === 401 || response.status === 403) clearCsrf();
      if (
        response.status === 403 &&
        isRecord(raw) &&
        ['FORBIDDEN', 'ROLE_NOT_ASSIGNED'].includes(String(raw.code))
      )
        window.dispatchEvent(new Event('permissions-changed'));
      throw new ApiError(
        isRecord(raw) && typeof raw.message === 'string'
          ? raw.message
          : `请求失败（HTTP ${response.status}）`,
        isRecord(raw) && typeof raw.code === 'string' ? raw.code : 'HTTP_ERROR',
        isRecord(raw) && typeof raw.traceId === 'string' ? raw.traceId : undefined,
        response.status,
      );
    }
    options.responseSchema?.(raw);
    return unwrapResult(raw);
  } catch (error) {
    if (controller.signal.aborted)
      throw new ApiError(
        options.signal?.aborted ? '操作已停止' : '请求超时，请重试',
        options.signal?.aborted ? 'CANCELLED' : 'TIMEOUT',
      );
    if (error instanceof ApiError) throw error;
    throw new ApiError('无法连接服务，请检查后端连接或稍后重试。', 'NETWORK');
  } finally {
    globalThis.clearTimeout(timeout);
    options.signal?.removeEventListener('abort', abort);
  }
}
