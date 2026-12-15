/**
 * 文件说明：下载入口的统一收口。
 * 支持落盘时直接流式写盘（可续传）；不支持时退回内存 Blob 再触发浏览器下载。
 */
import { createDiskSink, downloadResumable } from './resumable';
import type { Input, OperationId } from './contract';
import type { TransferProgress } from './transfer';

export interface StoredFileDownloadOptions {
  /** 兜底文件名；服务端给了 Content-Disposition 就以服务端为准。 */
  name: string;
  signal?: AbortSignal;
  onProgress?: (progress: TransferProgress) => void;
  /** 关闭后一律走内存下载（例如用户明确要求不写盘）。 */
  preferDisk?: boolean;
  retries?: number;
}
export interface StoredFileDownloadResult {
  filename: string;
  sizeBytes: number;
  /** 直接写到了用户选的磁盘文件，调用方不需要再保存 Blob。 */
  savedToDisk: boolean;
  resumed: boolean;
}

/** 让浏览器保存一个 Blob（内存模式的收尾动作）。 */
export function saveBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.append(link);
  link.click();
  link.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/**
 * 下载一个服务端文件：优先让用户选保存位置并边下边写，浏览器不支持时退回内存 Blob。
 * 两者都支持 Range 续传与进度回报。
 */
export async function downloadStoredFile(
  id: OperationId,
  input: Input,
  options: StoredFileDownloadOptions,
): Promise<StoredFileDownloadResult> {
  const sink = options.preferDisk === false ? null : await createDiskSink(options.name);
  const result = await downloadResumable(id, input, {
    sink: sink ?? undefined,
    signal: options.signal,
    onProgress: options.onProgress,
    fallbackName: options.name,
    retries: options.retries,
  });
  if (result.blob) saveBlob(result.blob, result.filename);
  return {
    filename: result.filename,
    sizeBytes: result.sizeBytes,
    savedToDisk: Boolean(sink),
    resumed: result.resumed,
  };
}