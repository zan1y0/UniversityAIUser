/**
 * 文件说明：带进度的传输通道。
 * 契约侧的校验（路径参数、查询参数、响应结构）与 contract.ts 的 execute 共用同一份 prepare，
 * 差别只在传输层：上传改用 XMLHttpRequest 才有 upload.progress，下载改用流式读取才有分段进度。
 * 所有错误仍然抛 ApiError，调用方原有的 try/catch 与文案不必改动。
 */
import { ApiError, isRecord } from './errors';
import { clearCsrf, getCsrfToken, unwrapResult } from './client';
import { assertSchema } from './schema';
import { prepare, type Input, type OperationId } from './contract';
import type { Operations } from './generated';

const base = (import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/, '');
// 300MB 级文件按 5MB 分片另有上传会话接口；这里的单次上传只给足超时，不做总量限制。
const UPLOAD_TIMEOUT_MS = 10 * 60 * 1000;
// 下载不设总超时（大文件总时长不可预测），只设“多久没有收到新数据”的空闲超时。
const DOWNLOAD_IDLE_MS = 60 * 1000;

export interface TransferProgress {
  loaded: number;
  total: number;
  ratio: number;
}
export interface TransferOptions {
  signal?: AbortSignal;
  key?: string;
  onProgress?: (progress: TransferProgress) => void;
}
export interface DownloadResult {
  blob: Blob;
  filename: string;
}
function emit(
  onProgress: TransferOptions['onProgress'],
  loaded: number,
  total: number,
): TransferProgress {
  const progress = { loaded, total, ratio: total > 0 ? Math.min(loaded / total, 1) : 0 };
  onProgress?.(progress);
  return progress;
}
// 后端统一返回 {code,message,traceId}，错误分支要和 client.ts 的文案与行为保持一致。
function failure(status: number, raw: unknown): ApiError {
  if (status === 401 || status === 403) clearCsrf();
  if (
    status === 403 &&
    isRecord(raw) &&
    ['FORBIDDEN', 'ROLE_NOT_ASSIGNED'].includes(String(raw.code))
  )
    globalThis.dispatchEvent?.(new Event('permissions-changed'));
  return new ApiError(
    isRecord(raw) && typeof raw.message === 'string' ? raw.message : `请求失败（HTTP ${status}）`,
    isRecord(raw) && typeof raw.code === 'string' ? raw.code : 'HTTP_ERROR',
    isRecord(raw) && typeof raw.traceId === 'string' ? raw.traceId : undefined,
    status,
  );
}
function cloneForm(form: FormData): FormData {
  const copy = new FormData();
  form.forEach((value, name) => copy.append(name, value));
  return copy;
}
/** 粗略估算表单体积：文件按字节数、文本按 UTF-8 字节数累加。 */
function formSize(form: FormData): number {
  let total = 0;
  form.forEach((value) => {
    if (value instanceof Blob) total += value.size;
    else if (typeof value === 'string') total += new TextEncoder().encode(value).length;
  });
  return total;
}
function parseJson(text: string, status: number): unknown {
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

/**
 * 上传并回报进度。id 必须是一个 multipart 契约操作（例如 op006 / op111）。
 * CSRF 失效时与 client.ts 一样只重放一次，因为令牌在进入业务逻辑前就被拒绝，重放不会重复落库。
 */
export function uploadWithProgress<K extends OperationId>(
  id: K,
  input: Operations[K]['input'],
  options?: TransferOptions,
): Promise<Operations[K]['output']>;
export function uploadWithProgress(
  id: OperationId,
  input: Input,
  options: TransferOptions = {},
): Promise<unknown> {
  const { op, path } = prepare(id, input);
  if (op.idempotent && !options.key) throw new ApiError('缺少操作去重凭证', 'INVALID_REQUEST');
  if (!(input.body instanceof FormData))
    throw new ApiError('上传请求体必须是表单数据', 'INVALID_REQUEST');
  return send(op.method, path, input.body, options)
    .catch((error: unknown) => {
      const retry =
        error instanceof ApiError &&
        error.status === 403 &&
        error.code === 'CSRF_REJECTED' &&
        !options.signal?.aborted;
      if (!retry) throw error;
      clearCsrf();
      return send(op.method, path, cloneForm(input.body as FormData), options);
    })
    .then((raw) => {
      if (op.response) assertSchema(op.response, raw, true);
      return unwrapResult(raw);
    });
}

function send(
  method: string,
  path: string,
  body: FormData,
  options: TransferOptions,
): Promise<unknown> {
  return new Promise<unknown>((resolve, reject) => {
    if (options.signal?.aborted) {
      reject(new ApiError('操作已停止', 'CANCELLED'));
      return;
    }
    const xhr = new XMLHttpRequest();
    // FormData 没有 size；按每个文件的字节数求和，仅用于 progress 不可用时的兜底总量。
    const total = formSize(body);
    const abort = () => xhr.abort();
    const done = () => options.signal?.removeEventListener('abort', abort);
    xhr.open(method.toUpperCase(), `${base}${path}`, true);
    xhr.withCredentials = true;
    xhr.timeout = UPLOAD_TIMEOUT_MS;
    xhr.setRequestHeader('Accept', 'application/json');
    if (options.key) xhr.setRequestHeader('Idempotency-Key', options.key);
    if (options.onProgress && xhr.upload) {
      xhr.upload.onprogress = (event) => {
        emit(options.onProgress!, event.loaded, event.lengthComputable ? event.total : 0);
      };
      // 部分浏览器在请求体发完、等服务端处理时不再回调 progress，这里补一次满进度。
      xhr.upload.onload = () => emit(options.onProgress!, total, total);
    }
    xhr.onload = () => {
      done();
      const status = xhr.status;
      if (status === 204) {
        resolve(undefined);
        return;
      }
      let raw: unknown;
      try {
        raw = parseJson(xhr.responseText || '', status);
      } catch (error) {
        reject(error);
        return;
      }
      if (status < 200 || status >= 300) {
        if (status === 401 && isRecord(raw) && raw.code === 'UNAUTHENTICATED')
          globalThis.dispatchEvent?.(new Event('auth-expired'));
        reject(failure(status, raw));
        return;
      }
      resolve(raw);
    };
    xhr.onerror = () => {
      done();
      reject(new ApiError('无法连接服务，请检查网络或稍后重试。', 'NETWORK'));
    };
    xhr.ontimeout = () => {
      done();
      reject(new ApiError('上传超时，请检查网络后重试', 'TIMEOUT'));
    };
    xhr.onabort = () => {
      done();
      reject(new ApiError(options.signal?.aborted ? '操作已停止' : '上传已中断', 'CANCELLED'));
    };
    options.signal?.addEventListener('abort', abort, { once: true });
    // 先取令牌再发送：XHR 的 setRequestHeader 必须在 send 之前完成。
    getCsrfToken().then(
      (token) => {
        if (options.signal?.aborted) {
          done();
          reject(new ApiError('操作已停止', 'CANCELLED'));
          return;
        }
        xhr.setRequestHeader('X-CSRF-Token', token);
        if (options.onProgress) emit(options.onProgress, 0, total);
        xhr.send(body);
      },
      (error: unknown) => {
        done();
        reject(error);
      },
    );
  });
}

/** 读取 Content-Disposition 里的真实文件名，优先取 RFC 5987 的 UTF-8 形式。 */
function filenameOf(disposition: string | null, fallback: string): string {
  if (!disposition) return fallback;
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition);
  if (encoded) {
    try {
      return decodeURIComponent(encoded[1]!.trim());
    } catch {
      return fallback;
    }
  }
  const plain = /filename="([^"]*)"/i.exec(disposition) ?? /filename=([^;]+)/i.exec(disposition);
  return plain?.[1]?.trim() || fallback;
}

/**
 * 下载并回报进度。返回内存中的 Blob；分片续传与落盘（File System Access）在后续阶段接管，
 * 因此这里不做整文件写盘，避免与续传逻辑重复。
 */
export async function downloadWithProgress<K extends OperationId>(
  id: K,
  input: Operations[K]['input'],
  options: TransferOptions & { fallbackName?: string },
): Promise<DownloadResult>;
export async function downloadWithProgress(
  id: OperationId,
  input: Input,
  options: TransferOptions & { fallbackName?: string } = {},
): Promise<DownloadResult> {
  const { path } = prepare(id, input);
  const controller = new AbortController();
  const abort = () => controller.abort();
  if (options.signal?.aborted) abort();
  options.signal?.addEventListener('abort', abort, { once: true });
  let idle = globalThis.setTimeout(abort, DOWNLOAD_IDLE_MS);
  const touch = () => {
    globalThis.clearTimeout(idle);
    idle = globalThis.setTimeout(abort, DOWNLOAD_IDLE_MS);
  };
  try {
    const response = await fetch(`${base}${path}`, {
      method: 'GET',
      credentials: 'include',
      headers: { Accept: '*/*' },
      signal: controller.signal,
    });
    if (!response.ok) {
      let raw: unknown;
      try {
        raw = (await response.json()) as unknown;
      } catch {
        raw = undefined;
      }
      throw failure(response.status, raw);
    }
    const total = Number(response.headers.get('Content-Length') || 0) || 0;
    const type = response.headers.get('Content-Type') || 'application/octet-stream';
    const filename = filenameOf(
      response.headers.get('Content-Disposition'),
      options.fallbackName || '下载文件',
    );
    const reader = response.body?.getReader();
    if (!reader) {
      // 极老浏览器没有流式响应，退回一次性读取；此时进度只有 0 和 100 两帧。
      const blob = await response.blob();
      emit(options.onProgress, blob.size, blob.size);
      return { blob, filename };
    }
    const chunks: BlobPart[] = [];
    let loaded = 0;
    emit(options.onProgress, 0, total);
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      touch();
      if (value) {
        chunks.push(value as unknown as BlobPart);
        loaded += value.byteLength;
        emit(options.onProgress, loaded, total || loaded);
      }
    }
    return { blob: new Blob(chunks, { type }), filename };
  } catch (error) {
    if (controller.signal.aborted)
      throw new ApiError(
        options.signal?.aborted ? '操作已停止' : '下载超时，请重试',
        options.signal?.aborted ? 'CANCELLED' : 'TIMEOUT',
      );
    if (error instanceof ApiError) throw error;
    throw new ApiError('无法连接服务，请检查后端连接或稍后重试。', 'NETWORK');
  } finally {
    globalThis.clearTimeout(idle);
    options.signal?.removeEventListener('abort', abort);
  }
}
