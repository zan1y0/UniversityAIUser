/**
 * 文件说明：上传入口的统一收口。
 * 小文件走单次 multipart（op006），大文件自动切到分片会话（op908–op911），
 * 调用方只需要拿到文件 id，不需要关心走的是哪条通道。
 */
import { abortChunked, needsChunked, uploadChunked, type UploadPurpose } from './chunked';
import { uploadWithProgress, type TransferProgress } from './transfer';

const discardHandlers = new WeakMap<AbortSignal, () => Promise<void> | void>();

/** 绑定本次传输的彻底取消清理动作，取消时由传输 store 调用，既不污染断点续传也能删除会话。 */
export function registerDiscard(signal: AbortSignal, handler: () => Promise<void> | void) {
  discardHandlers.set(signal, handler);
}

/** 执行并移除某个信号对应的取消清理动作；没有登记时直接返回。 */
export async function discardUpload(signal: AbortSignal): Promise<void> {
  const handler = discardHandlers.get(signal);
  discardHandlers.delete(signal);
  if (handler) await handler();
}

export interface UploadFileOptions {
  purpose: UploadPurpose;
  key?: string;
  signal?: AbortSignal;
  onProgress?: (progress: TransferProgress) => void;
}
export interface UploadedFileRef {
  id: string;
  /** 走的是分片通道（便于调用方在文案或埋点里区分）。 */
  chunked: boolean;
}

export async function uploadFile(
  file: File,
  options: UploadFileOptions,
): Promise<UploadedFileRef> {
  if (needsChunked(file)) {
    if (options.signal)
      registerDiscard(options.signal, () => abortChunked(file, options.purpose));
    const result = await uploadChunked(file, {
      purpose: options.purpose,
      signal: options.signal,
      onProgress: options.onProgress,
    });
    return { id: result.file.id, chunked: true };
  }
  const form = new FormData();
  form.append('file', file);
  form.append('purpose', options.purpose);
  const uploaded = await uploadWithProgress(
    'op006',
    { body: form },
    {
      key: options.key ?? crypto.randomUUID(),
      signal: options.signal,
      onProgress: options.onProgress,
    },
  );
  return { id: uploaded.id, chunked: false };
}