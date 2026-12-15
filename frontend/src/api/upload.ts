/**
 * 文件说明：上传入口的统一收口。
 * 小文件走单次 multipart（op006），大文件自动切到分片会话（op908–op911），
 * 调用方只需要拿到文件 id，不需要关心走的是哪条通道。
 */
import { needsChunked, uploadChunked, type UploadPurpose } from './chunked';
import { uploadWithProgress, type TransferProgress } from './transfer';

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