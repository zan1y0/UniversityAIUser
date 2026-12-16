/**
 * 文件说明：可续传的下载引擎。
 * 服务端支持 Range（op007 已实现 206/416 + ETag），所以断线后不必从 0 重来：
 * 引擎把已写入的字节数当作下一次请求的起点，配合 If-Range 防止文件被替换后拼出错内容。
 * 写到哪里由 Sink 决定——内存（兜底）或磁盘（File System Access，边下边写）。
 */
import { ApiError, isRecord } from './errors';
import { prepare, type Input, type OperationId } from './contract';
import type { TransferProgress } from './transfer';

const base = (import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/, '');
// 下载不设总时长上限，只判断“多久没收到新数据”。
const IDLE_MS = 60 * 1000;
const RETRY_DELAY_MS = 400;

export interface DownloadSink {
  /** 已写入的字节数，下一次请求就从这里续。 */
  readonly size: number;
  write(chunk: Uint8Array): Promise<void>;
  /** 从零开始（服务端不认 Range、或区间越界时使用）。 */
  reset(): Promise<void>;
  /** 收尾；内存 Sink 在这里返回 Blob。 */
  finish(): Promise<Blob | void>;
  /** 放弃本次下载。 */
  discard(): Promise<void>;
}
export interface ResumableDownloadOptions {
  signal?: AbortSignal;
  onProgress?: (progress: TransferProgress) => void;
  fallbackName?: string;
  sink?: DownloadSink;
  retries?: number;
}
export interface ResumableDownloadResult {
  filename: string;
  sizeBytes: number;
  /** 至少有一次是从非零偏移继续的（说明续传真的生效了）。 */
  resumed: boolean;
  blob?: Blob;
}

/** 内存 Sink：兜底方案，收完再交给 <a download>。 */
export class MemorySink implements DownloadSink {
  private chunks: BlobPart[] = [];
  private written = 0;
  get size() {
    return this.written;
  }
  async write(chunk: Uint8Array) {
    this.chunks.push(chunk as unknown as BlobPart);
    this.written += chunk.byteLength;
  }
  async reset() {
    this.chunks = [];
    this.written = 0;
  }
  async finish() {
    return new Blob(this.chunks);
  }
  async discard() {
    this.chunks = [];
    this.written = 0;
  }
}

interface WritableHandleLike {
  createWritable(options?: { keepExistingData?: boolean }): Promise<WritableStreamLike>;
}
interface WritableStreamLike {
  write(chunk: unknown): Promise<void>;
  close(): Promise<void>;
  abort?(reason?: unknown): Promise<void>;
}
type SavePicker = (options?: { suggestedName?: string }) => Promise<WritableHandleLike>;

/** 磁盘 Sink：边下边写，300MB 也不占内存；写入用绝对位置，重试时能接着写。 */
class DiskSink implements DownloadSink {
  private written = 0;
  private constructor(private readonly stream: WritableStreamLike) {}
  static async open(picker: SavePicker, suggestedName: string) {
    const handle = await picker({ suggestedName });
    const stream = await handle.createWritable({ keepExistingData: true });
    return new DiskSink(stream);
  }
  get size() {
    return this.written;
  }
  async write(chunk: Uint8Array) {
    await this.stream.write({ type: 'write', position: this.written, data: chunk });
    this.written += chunk.byteLength;
  }
  async reset() {
    await this.stream.write({ type: 'truncate', size: 0 });
    this.written = 0;
  }
  async finish() {
    await this.stream.close();
  }
  async discard() {
    // 取消时保留已写入的部分，用户下次在同一位置重试可以从断点续；
    // 关闭流而不是删除文件，避免把一个正在写的文件弄成非法状态。
    try {
      await this.stream.close();
    } catch {
      await this.stream.abort?.();
    }
  }
}

/**
 * 让用户选保存位置并返回磁盘 Sink；浏览器不支持或用户取消时返回 null / 抛取消。
 * 必须在点击事件里同步调用（File System Access 要求用户激活）。
 */
export async function createDiskSink(suggestedName: string): Promise<DownloadSink | null> {
  const picker = (globalThis as { showSaveFilePicker?: SavePicker }).showSaveFilePicker;
  if (typeof picker !== 'function') return null;
  try {
    return await DiskSink.open(picker.bind(globalThis), suggestedName);
  } catch (error) {
    // AbortError 表示用户在系统对话框里点了取消，按取消处理；其他错误退回内存下载。
    if (error instanceof DOMException && error.name === 'AbortError')
      throw new ApiError('已取消保存', 'CANCELLED');
    return null;
  }
}

function failure(status: number, raw: unknown): ApiError {
  return new ApiError(
    isRecord(raw) && typeof raw.message === 'string' ? raw.message : `请求失败（HTTP ${status}）`,
    isRecord(raw) && typeof raw.code === 'string' ? raw.code : 'HTTP_ERROR',
    isRecord(raw) && typeof raw.traceId === 'string' ? raw.traceId : undefined,
    status,
  );
}
function cancelled(signal?: AbortSignal): ApiError {
  return new ApiError(signal?.aborted ? '操作已停止' : '下载已中断', 'CANCELLED');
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
/** 从 Content-Range 里取总长度：bytes 0-99/1000。 */
function totalOfRange(value: string | null): number {
  const match = /\/(\d+)\s*$/.exec(value || '');
  return match ? Number(match[1]) : 0;
}
/** 从 Content-Range 里取本次响应的起点：bytes 0-99/1000 → 0。 */
function startOfRange(value: string | null): number {
  const match = /^bytes\s+(\d+)-/i.exec(value || '');
  return match ? Number(match[1]) : -1;
}

/**
 * 下载并支持断点续传。
 * 单次传输中途失败会按 Range 从已写入位置继续，最多重试 retries 次。
 */
export async function downloadResumable(
  id: OperationId,
  input: Input,
  options: ResumableDownloadOptions = {},
): Promise<ResumableDownloadResult> {
  const { path } = prepare(id, input);
  const sink = options.sink ?? new MemorySink();
  const retries = Math.max(0, options.retries ?? 3);
  const controller = new AbortController();
  const abort = () => controller.abort();
  if (options.signal?.aborted) controller.abort();
  options.signal?.addEventListener('abort', abort, { once: true });

  let filename = options.fallbackName || '下载文件';
  let total = 0;
  let etag: string | null = null;
  let resumed = false;
  let attempt = 0;
  const emit = (loaded: number) => {
    const size = total || loaded;
    options.onProgress?.({
      loaded,
      total: size,
      ratio: size > 0 ? Math.min(loaded / size, 1) : 0,
    });
  };
  emit(sink.size);

  try {
    for (;;) {
      const offset = sink.size;
      if (offset > 0) resumed = true;
      const headers: Record<string, string> = { Accept: '*/*' };
      if (offset > 0) {
        headers.Range = `bytes=${offset}-`;
        // 文件被替换时服务端会回 200，引擎据此从头重来，不会拼出新旧混合的文件。
        if (etag) headers['If-Range'] = etag;
      }
      const idle = { timer: 0 as ReturnType<typeof setTimeout> | 0 };
      const touch = () => {
        if (idle.timer) clearTimeout(idle.timer);
        idle.timer = setTimeout(abort, IDLE_MS);
      };
      let response: Response;
      try {
        touch();
        response = await fetch(`${base}${path}`, {
          method: 'GET',
          credentials: 'include',
          headers,
          signal: controller.signal,
        });
      } catch (error) {
        if (idle.timer) clearTimeout(idle.timer);
        throw controller.signal.aborted
          ? cancelled(options.signal)
          : new ApiError('无法连接服务，请检查后端连接或稍后重试。', 'NETWORK');
      }
      if (!response.ok && response.status !== 416) {
        if (idle.timer) clearTimeout(idle.timer);
        let raw: unknown;
        try {
          raw = (await response.json()) as unknown;
        } catch {
          raw = undefined;
        }
        throw failure(response.status, raw);
      }
      if (response.status === 416) {
        if (idle.timer) clearTimeout(idle.timer);
        // 区间越界说明本地记录比服务端文件还长，只能从零开始。
        await sink.reset();
        if (attempt >= retries) throw new ApiError('下载区间无效，请重试', 'RANGE_INVALID');
        attempt += 1;
        await sleep(RETRY_DELAY_MS, options.signal);
        continue;
      }
      if (response.status === 200 && offset > 0) {
        // 服务端忽略了 Range（文件变了或代理不支持），从头写，避免拼接。
        await sink.reset();
      }
      const range = response.headers.get('Content-Range');
      if (response.status === 206 && range) {
        const start = startOfRange(range);
        // 服务端给的区间起点必须与本地已写字节对齐，否则写进去就是错位的内容。
        if (start >= 0 && start !== sink.size) {
          if (idle.timer) clearTimeout(idle.timer);
          await sink.reset();
          if (attempt >= retries) throw new ApiError('下载区间不匹配，请重试', 'RANGE_INVALID');
          attempt += 1;
          await sleep(RETRY_DELAY_MS, options.signal);
          continue;
        }
        total = totalOfRange(range);
      } else total = Number(response.headers.get('Content-Length') || 0) || total;
      etag = response.headers.get('ETag') || etag;
      filename = filenameOf(response.headers.get('Content-Disposition'), filename);
      const reader = response.body?.getReader();
      if (!reader) {
        // 极老浏览器没有流式响应：一次性读完，进度只有两帧。
        const buffer = new Uint8Array(await response.arrayBuffer());
        await sink.write(buffer);
        emit(sink.size);
        break;
      }
      try {
        for (;;) {
          const { done, value } = await reader.read();
          if (done) break;
          touch();
          if (value?.byteLength) {
            // 多出来的字节（服务端区间给宽了）不入盘，保证最终长度就是声明长度。
            const room = total > 0 ? total - sink.size : value.byteLength;
            const chunk = room >= value.byteLength ? value : value.subarray(0, Math.max(room, 0));
            if (chunk.byteLength) {
              await sink.write(chunk);
              emit(sink.size);
            }
          }
        }
        if (idle.timer) clearTimeout(idle.timer);
        if (total > 0 && sink.size < total) {
          // 流提前结束（连接被中途掐断），当作可续传的失败处理。
          throw new ApiError('下载未完成', 'NETWORK');
        }
        break;
      } catch (error) {
        if (idle.timer) clearTimeout(idle.timer);
        if (controller.signal.aborted) throw cancelled(options.signal);
        // 流被掐断、写盘失败、或者流提前结束，都按“可从断点重来”处理：
        // 只要还留着已写入的字节，下一次请求就会带上 Range。
        if (attempt < retries) {
          attempt += 1;
          await sleep(RETRY_DELAY_MS * 2 ** (attempt - 1), options.signal);
          continue;
        }
        throw error instanceof ApiError
          ? error
          : new ApiError('下载中断，请重试', 'NETWORK');
      }
    }
    const blob = await sink.finish();
    emit(sink.size);
    return { filename, sizeBytes: sink.size, resumed, ...(blob ? { blob } : {}) };
  } catch (error) {
    if (controller.signal.aborted && !(error instanceof ApiError))
      throw cancelled(options.signal);
    await sink.discard();
    throw error;
  } finally {
    options.signal?.removeEventListener('abort', abort);
  }
}