/**
 * 文件说明：分片上传通道（对应 op908–op912）。
 * 大文件先建会话，再按服务端给的 chunkSize 并发传片，缺片信息可从服务端回读，所以刷新页面也能接着传。
 * 与服务端约定：分片请求体是原始字节（application/octet-stream），不走 multipart。
 */
import { ApiError, isRecord } from './errors';
import { Sha256 } from './sha256';
import { clearCsrf, getCsrfToken } from './client';
import { prepare } from './contract';
import type { ChunkedFile, UploadPartAck, UploadSession, UploadSessionInput } from './generated';
import type { TransferProgress } from './transfer';

const base = (import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/, '');
// 超过这个体积才算大文件；小文件继续走单次上传，少两次往返。
export const CHUNK_THRESHOLD = 8 * 1024 * 1024;
// 按片读取计算 SHA-256，大文件也不需要一次读入内存。
const HASH_READ_BYTES = 4 * 1024 * 1024;
const DEFAULT_CONCURRENCY = 3;
const DEFAULT_RETRIES = 2;
const SLOT_PREFIX = 'uai.chunk.';

export type UploadPurpose = UploadSessionInput['purpose'];

export interface ChunkedUploadOptions {
  purpose: UploadPurpose;
  mimeType?: string;
  signal?: AbortSignal;
  onProgress?: (progress: TransferProgress) => void;
  concurrency?: number;
  retries?: number;
  chunkSize?: number;
}
export interface ChunkedUploadResult {
  file: ChunkedFile;
  /** 复用了上一次没传完的会话（刷新页面或失败重试）。 */
  resumed: boolean;
}

function emit(
  onProgress: ChunkedUploadOptions['onProgress'],
  loaded: number,
  total: number,
): TransferProgress {
  const progress = { loaded, total, ratio: total > 0 ? Math.min(loaded / total, 1) : 0 };
  onProgress?.(progress);
  return progress;
}
function failure(status: number, raw: unknown): ApiError {
  if (status === 401 || status === 403) clearCsrf();
  return new ApiError(
    isRecord(raw) && typeof raw.message === 'string' ? raw.message : `请求失败（HTTP ${status}）`,
    isRecord(raw) && typeof raw.code === 'string' ? raw.code : 'HTTP_ERROR',
    isRecord(raw) && typeof raw.traceId === 'string' ? raw.traceId : undefined,
    status,
  );
}
function cancelled(signal?: AbortSignal): ApiError {
  return new ApiError(signal?.aborted ? '操作已停止' : '上传已中断', 'CANCELLED');
}
function sleep(milliseconds: number, signal?: AbortSignal) {
  return new Promise<void>((resolve, reject) => {
    if (signal?.aborted) {
      reject(cancelled(signal));
      return;
    }
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', abort);
      resolve();
    }, milliseconds);
    const abort = () => {
      clearTimeout(timer);
      reject(cancelled(signal));
    };
    signal?.addEventListener('abort', abort, { once: true });
  });
}
async function parse(text: string, status: number): Promise<unknown> {
  try {
    return JSON.parse(text) as unknown;
  } catch {
    throw new ApiError(
      `服务没有返回有效数据（HTTP ${status}）`,
      'INVALID_RESPONSE',
      undefined,
      status,
    );
  }
}
/** 取 data 字段：分片接口的成功响应同样是 {code,message,data,traceId}。 */
function unwrap(raw: unknown, status: number): unknown {
  const body = isRecord(raw) ? raw.data : undefined;
  if (body === undefined)
    throw new ApiError('服务没有返回有效数据', 'INVALID_RESPONSE', undefined, status);
  return body;
}

/** JSON 请求（建会话 / 合并 / 取消）：沿用 client.ts 的 CSRF 失效重放策略。 */
async function sendJson(
  method: string,
  path: string,
  body: unknown,
  signal?: AbortSignal,
): Promise<unknown> {
  for (let attempt = 0; ; attempt += 1) {
    if (signal?.aborted) throw cancelled(signal);
    const token = await getCsrfToken();
    let response: Response;
    try {
      response = await fetch(`${base}${path}`, {
        method,
        credentials: 'include',
        headers: {
          Accept: 'application/json',
          'Content-Type': 'application/json',
          'X-CSRF-Token': token,
        },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal,
      });
    } catch (error) {
      if (signal?.aborted) throw cancelled(signal);
      throw new ApiError('无法连接服务，请检查网络或稍后重试。', 'NETWORK');
    }
    if (response.status === 204) return undefined;
    const raw = await parse(await response.text(), response.status);
    if (response.ok) return unwrap(raw, response.status);
    const error = failure(response.status, raw);
    // 令牌失效时业务逻辑还没执行，重放一次是安全的。
    if (attempt === 0 && error.status === 403 && error.code === 'CSRF_REJECTED') {
      clearCsrf();
      continue;
    }
    if (error.status === 401 && error.code === 'UNAUTHENTICATED')
      globalThis.dispatchEvent?.(new Event('auth-expired'));
    throw error;
  }
}

/** 分片请求：必须用 XHR 才有上传进度；这是唯一需要进度的事件源。 */
function putPart(
  uploadId: string,
  index: number,
  blob: Blob,
  sha256: string,
  onProgress?: (loaded: number) => void,
  signal?: AbortSignal,
): Promise<UploadPartAck> {
  const { path } = prepare('op909', { path: { uploadId, index } }, { skipBodyCheck: true });
  const upload = () =>
    new Promise<UploadPartAck>((resolve, reject) => {
      if (signal?.aborted) {
        reject(cancelled(signal));
        return;
      }
      const xhr = new XMLHttpRequest();
      const abort = () => xhr.abort();
      const done = () => signal?.removeEventListener('abort', abort);
      xhr.open('PUT', `${base}${path}`, true);
      xhr.withCredentials = true;
      xhr.timeout = 10 * 60 * 1000;
      xhr.setRequestHeader('Accept', 'application/json');
      xhr.setRequestHeader('Content-Type', 'application/octet-stream');
      xhr.setRequestHeader('X-Chunk-SHA256', sha256);
      if (onProgress && xhr.upload) {
        xhr.upload.onprogress = (event) => onProgress(event.loaded);
      }
      xhr.onload = () => {
        done();
        // CSRF 令牌失效要能识别，交给外层统一清缓存后重放。
        parse(xhr.responseText || '', xhr.status).then(
          (raw) => {
            if (xhr.status >= 200 && xhr.status < 300) {
              resolve(unwrap(raw, xhr.status) as UploadPartAck);
              return;
            }
            reject(failure(xhr.status, raw));
          },
          (error: unknown) => reject(error),
        );
      };
      xhr.onerror = () => {
        done();
        reject(new ApiError('无法连接服务，请检查网络或稍后重试。', 'NETWORK'));
      };
      xhr.ontimeout = () => {
        done();
        reject(new ApiError('分片上传超时', 'TIMEOUT'));
      };
      xhr.onabort = () => {
        done();
        reject(cancelled(signal));
      };
      signal?.addEventListener('abort', abort, { once: true });
      getCsrfToken().then(
        (token) => {
          if (signal?.aborted) {
            done();
            reject(cancelled(signal));
            return;
          }
          xhr.setRequestHeader('X-CSRF-Token', token);
          xhr.send(blob);
        },
        (error: unknown) => {
          done();
          reject(error);
        },
      );
    });
  return upload().catch(async (error: unknown) => {
    if (
      error instanceof ApiError &&
      error.status === 403 &&
      error.code === 'CSRF_REJECTED' &&
      !signal?.aborted
    ) {
      clearCsrf();
      return upload();
    }
    throw error;
  });
}

/** 会话登记：文件指纹 → uploadId。刷新后靠它把会话找回来。 */
interface Slot {
  uploadId: string;
  size: number;
}
function slotKey(file: File, purpose: UploadPurpose): string {
  return `${SLOT_PREFIX}${purpose}:${file.name}:${file.size}:${file.lastModified}`;
}
function readSlot(key: string, size: number): string | null {
  try {
    const raw = globalThis.localStorage?.getItem(key);
    if (!raw) return null;
    const slot = JSON.parse(raw) as Slot;
    // 体积对不上说明是另一个同名文件，直接作废。
    return slot.size === size && typeof slot.uploadId === 'string' ? slot.uploadId : null;
  } catch {
    return null;
  }
}
function writeSlot(key: string, uploadId: string, size: number) {
  try {
    globalThis.localStorage?.setItem(key, JSON.stringify({ uploadId, size } satisfies Slot));
  } catch {
    // 隐私模式下 localStorage 可能不可写，此时只是失去跨刷新续传能力，不影响本次上传。
  }
}
function clearSlot(key: string) {
  try {
    globalThis.localStorage?.removeItem(key);
  } catch {
    /* 同上 */
  }
}

async function sha256Of(blob: Blob, signal?: AbortSignal): Promise<string> {
  const hasher = new Sha256();
  for (let offset = 0; offset < blob.size; offset += HASH_READ_BYTES) {
    if (signal?.aborted) throw cancelled(signal);
    const chunk = blob.slice(offset, offset + HASH_READ_BYTES);
    hasher.update(new Uint8Array(await chunk.arrayBuffer()));
    if (offset + HASH_READ_BYTES < blob.size)
      await new Promise<void>((resolve) => setTimeout(resolve, 0));
  }
  return hasher.hex();
}

function partLength(session: Pick<UploadSession, 'sizeBytes' | 'chunkSize'>, index: number) {
  const start = index * session.chunkSize;
  return Math.max(0, Math.min(session.chunkSize, session.sizeBytes - start));
}

/** 查询会话；已被清理或不属于本人时返回 null。 */
async function sessionOf(uploadId: string, signal?: AbortSignal): Promise<UploadSession | null> {
  try {
    const { path } = prepare('op910', { path: { uploadId } });
    return (await sendJson('GET', path, undefined, signal)) as UploadSession;
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}

async function completeSession(uploadId: string, signal?: AbortSignal): Promise<ChunkedFile> {
  const { path } = prepare('op911', { path: { uploadId } });
  return (await sendJson('POST', path, undefined, signal)) as ChunkedFile;
}

/**
 * 分片上传：自动建会话、断点续传、并发传片、合并校验。
 * 暂停或失败时保留会话登记，用户继续/下次选同一个文件会从缺片处继续；彻底取消由上层调用 abortChunked 清理。
 */
export async function uploadChunked(
  file: File,
  options: ChunkedUploadOptions,
): Promise<ChunkedUploadResult> {
  const { purpose, signal } = options;
  const concurrency = Math.max(1, options.concurrency ?? DEFAULT_CONCURRENCY);
  const retries = Math.max(0, options.retries ?? DEFAULT_RETRIES);
  const key = slotKey(file, purpose);
  const totalBytes = file.size;
  emit(options.onProgress, 0, totalBytes);

  let session: UploadSession | null = null;
  let resumed = false;
  const remembered = readSlot(key, totalBytes);
  if (remembered) {
    const existing = await sessionOf(remembered, signal);
    if (existing?.status === 'open' && existing.sizeBytes === totalBytes) {
      session = existing;
      resumed = true;
    } else if (existing?.status === 'completed') {
      // 已合并但前端没拿到结果（例如刷新），补一次 complete 把文件信息取回来。
      const file0 = await completeSession(remembered, signal);
      clearSlot(key);
      emit(options.onProgress, totalBytes, totalBytes);
      return { file: file0, resumed: true };
    } else {
      clearSlot(key);
    }
  }
  if (!session) {
    const input: UploadSessionInput = {
      fileName: file.name,
      mimeType: options.mimeType || file.type || 'application/octet-stream',
      sizeBytes: totalBytes,
      purpose,
      sha256: await sha256Of(file, signal),
      ...(options.chunkSize ? { chunkSize: options.chunkSize } : {}),
    };
    const { path } = prepare('op908', { body: input });
    session = (await sendJson('POST', path, input, signal)) as UploadSession;
    writeSlot(key, session.id, totalBytes);
    // 服务端可能在建会话时直接判定秒传。
    if (session.status === 'completed' && session.fileId) {
      const file0 = await completeSession(session.id, signal);
      clearSlot(key);
      emit(options.onProgress, totalBytes, totalBytes);
      return { file: file0, resumed: true };
    }
  }

  const active = session;
  const uploadId = active.id;
  const received = new Set(active.receivedParts);
  // 已收到的分片按整片计进度，续传时进度条不是从 0 开始。
  const loadedByPart = new Map<number, number>();
  for (let index = 0; index < active.totalParts; index += 1)
    loadedByPart.set(index, received.has(index) ? partLength(active, index) : 0);
  const report = () => {
    let loaded = 0;
    for (const value of loadedByPart.values()) loaded += value;
    emit(options.onProgress, Math.min(loaded, totalBytes), totalBytes);
  };
  report();

  const queue: number[] = [];
  for (let index = 0; index < active.totalParts; index += 1)
    if (!received.has(index)) queue.push(index);

  const runPart = async (index: number) => {
    const start = index * active.chunkSize;
    const blob = file.slice(start, start + partLength(active, index));
    const digest = await sha256Of(blob, signal);
    for (let attempt = 0; ; attempt += 1) {
      try {
        await putPart(
          uploadId,
          index,
          blob,
          digest,
          (loaded) => {
            loadedByPart.set(index, Math.min(loaded, blob.size));
            report();
          },
          signal,
        );
        loadedByPart.set(index, blob.size);
        report();
        return;
      } catch (error) {
        if (signal?.aborted) throw cancelled(signal);
        const retryable =
          attempt < retries &&
          error instanceof ApiError &&
          (error.code === 'NETWORK' ||
            error.code === 'TIMEOUT' ||
            error.code === 'CHUNK_CHECKSUM_MISMATCH' ||
            (error.status ?? 0) >= 500);
        if (!retryable) throw error;
        // 分片是幂等的（同一个 index 覆盖写），校验失败时服务端已删除坏片，退避后重传即可。
        await sleep(300 * 2 ** attempt, signal);
        loadedByPart.set(index, 0);
        report();
      }
    }
  };

  // 固定并发数的工作线程：队列取片，谁先空谁再取。
  const workers = Array.from({ length: Math.min(concurrency, Math.max(queue.length, 1)) }, () =>
    (async () => {
      for (;;) {
        const index = queue.shift();
        if (index === undefined) return;
        await runPart(index);
      }
    })(),
  );
  await Promise.all(workers);

  const merged = await completeSession(uploadId, signal);
  clearSlot(key);
  emit(options.onProgress, totalBytes, totalBytes);
  return { file: merged, resumed };
}

/** 取消会话并删除已传分片；失败不影响调用方流程。 */
export async function abortChunked(file: File, purpose: UploadPurpose): Promise<void> {
  const key = slotKey(file, purpose);
  const uploadId = readSlot(key, file.size);
  clearSlot(key);
  if (!uploadId) return;
  try {
    const { path } = prepare('op912', { path: { uploadId } });
    await sendJson('DELETE', path, undefined);
  } catch {
    // 会话 24 小时后由服务端自行清理，这里失败不需要打扰用户。
  }
}

/** 供上传入口判断走分片还是单次上传。 */
export function needsChunked(file: File): boolean {
  return file.size > CHUNK_THRESHOLD;
}