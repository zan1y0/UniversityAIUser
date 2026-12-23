/**
 * 文件说明：小文件批量上传队列。
 * 多个文件共用一条并发上限，逐个走 uploadFile（小文件 multipart、大文件自动分片），
 * 汇总进度按总字节计算，单个文件失败不影响其它文件，最后统一返回结果。
 */
import type { TransferProgress } from './transfer';
import { ApiError } from './errors';
import { uploadFile, type UploadedFileRef } from './upload';
import type { UploadPurpose } from './chunked';

export interface BatchUploadOptions {
  purpose: UploadPurpose;
  /** 同时上传的文件数，默认 3。 */
  concurrency?: number;
  signal?: AbortSignal;
  /** 汇总进度；total 是所有文件字节数之和。 */
  onProgress?: (progress: TransferProgress) => void;
}

export interface BatchUploadResult {
  file: File;
  ref?: UploadedFileRef;
  error?: Error;
}

export async function uploadBatch(
  files: File[],
  options: BatchUploadOptions,
): Promise<BatchUploadResult[]> {
  const concurrency = Math.max(1, Math.min(options.concurrency ?? 3, files.length || 1));
  const results: BatchUploadResult[] = files.map((file) => ({ file }));
  const loaded = new Array<number>(files.length).fill(0);
  const total = files.reduce((sum, file) => sum + file.size, 0);
  let cursor = 0;

  const report = () => {
    const written = loaded.reduce((sum, value) => sum + value, 0);
    options.onProgress?.({
      loaded: written,
      total,
      ratio: total > 0 ? Math.min(1, written / total) : 1,
    });
  };

  const worker = async () => {
    while (cursor < files.length) {
      const index = cursor++;
      const file = files[index];
      try {
        results[index].ref = await uploadFile(file, {
          purpose: options.purpose,
          signal: options.signal,
          onProgress: (progress) => {
            loaded[index] = progress.loaded;
            report();
          },
        });
        loaded[index] = file.size;
      } catch (failure) {
        if (failure instanceof ApiError && failure.code === 'CANCELLED') throw failure;
        loaded[index] = 0;
        results[index].error =
          failure instanceof Error ? failure : new Error('上传失败，请重试');
      }
      report();
    }
  };

  report();
  await Promise.all(Array.from({ length: concurrency }, worker));
  const failed = results.filter((item) => item.error);
  if (failed.length && failed.length === results.length) throw failed[0].error;
  return results;
}