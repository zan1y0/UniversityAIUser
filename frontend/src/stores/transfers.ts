/**
 * 文件说明：文件传输任务的全局登记处。
 * 页面只需把实际传输动作交给 upload / download，进度、暂停、取消、失败原因由本 store 统一维护，
 * 浮层组件（TransferProgress.vue）只读渲染，不参与业务逻辑。
 */
import { computed, reactive, ref } from 'vue';
import { defineStore } from 'pinia';
import { ApiError } from '../api/errors';
import { discardUpload } from '../api/upload';
import type { TransferProgress } from '../api/transfer';

export type TransferKind = 'upload' | 'download';
export type TransferStatus = 'running' | 'paused' | 'done' | 'failed' | 'cancelled';

export interface TransferItem {
  id: string;
  kind: TransferKind;
  title: string;
  loaded: number;
  total: number;
  ratio: number;
  status: TransferStatus;
  message: string;
  startedAt: number;
}
export interface TransferContext {
  signal: AbortSignal;
  report: (progress: TransferProgress) => void;
}

interface TransferJob {
  task: (context: TransferContext) => Promise<unknown>;
  outer?: AbortSignal;
  controller?: AbortController;
  signals: AbortSignal[];
  paused: boolean;
  cancelled: boolean;
  wake?: () => void;
}

export const useTransfersStore = defineStore('transfers', () => {
  const items = ref<TransferItem[]>([]);
  const running = computed(() => items.value.filter((item) => item.status === 'running'));
  const failed = computed(() => items.value.filter((item) => item.status === 'failed'));
  const finished = computed(() => items.value.filter((item) => item.status !== 'running'));
  const visible = computed(() => running.value.length > 0 || failed.value.length > 0);

  const jobs = new Map<string, TransferJob>();
  const timers = new Map<string, ReturnType<typeof setTimeout>>();
  let sequence = 0;

  function forget(id: string) {
    const timer = timers.get(id);
    if (timer) {
      clearTimeout(timer);
      timers.delete(id);
    }
    items.value = items.value.filter((item) => item.id !== id);
  }
  function expireAfter(id: string, delay: number) {
    if (timers.has(id)) return;
    timers.set(
      id,
      setTimeout(() => forget(id), delay),
    );
  }
  /** 暂停：中断当前请求但保留服务端会话与本地断点，任务挂起等待继续。 */
  function pause(id: string) {
    const job = jobs.get(id);
    const item = items.value.find((value) => value.id === id);
    if (!job || !item || item.status !== 'running') return;
    job.paused = true;
    job.controller?.abort();
  }
  /** 继续：用新的 AbortSignal 重新执行同一任务，分片上传会自动从断点恢复。 */
  function resume(id: string) {
    const job = jobs.get(id);
    const item = items.value.find((value) => value.id === id);
    if (!job || !item || item.status !== 'paused') return;
    job.paused = false;
    item.status = 'running';
    item.message = '';
    const wake = job.wake;
    job.wake = undefined;
    wake?.();
  }
  /** 彻底取消：中断请求并删除服务端会话、分片与本地续传记录，视为从未上传。 */
  function cancel(id: string) {
    const job = jobs.get(id);
    if (!job || job.cancelled) return;
    job.cancelled = true;
    job.paused = false;
    job.controller?.abort();
    const wake = job.wake;
    job.wake = undefined;
    wake?.();
  }
  /** 关闭一条已结束的记录（成功项会自动消失，这里用于失败项）。 */
  function dismiss(id: string) {
    if (jobs.has(id)) void cancel(id);
    forget(id);
  }
  function clearFinished() {
    for (const item of [...items.value])
      if (item.status !== 'running' && item.status !== 'paused') forget(item.id);
  }
  /** 切换账号或卸载时清空，避免把上一位用户的文件名留在浮层里。 */
  function reset() {
    for (const id of [...jobs.keys()]) void cancel(id);
    for (const timer of timers.values()) clearTimeout(timer);
    timers.clear();
    items.value = [];
  }
  async function run<T>(
    kind: TransferKind,
    title: string,
    task: (context: TransferContext) => Promise<T>,
    outer?: AbortSignal,
  ): Promise<T> {
    const id = `${kind}-${Date.now().toString(36)}-${(sequence += 1)}`;
    const item = reactive<TransferItem>({
      id,
      kind,
      title: title || (kind === 'upload' ? '上传文件' : '下载文件'),
      loaded: 0,
      total: 0,
      ratio: 0,
      status: 'running',
      message: '',
      startedAt: Date.now(),
    });
    items.value = [...items.value, item];
    const job: TransferJob = {
      task,
      outer,
      signals: [],
      paused: false,
      cancelled: false,
    };
    jobs.set(id, job);
    const abortOuter = () => cancel(id);
    if (outer) {
      if (outer.aborted) job.cancelled = true;
      else outer.addEventListener('abort', abortOuter, { once: true });
    }
    const report = (progress: TransferProgress) => {
      item.loaded = progress.loaded;
      item.total = progress.total;
      item.ratio = progress.ratio;
    };
    const runLoop = async (): Promise<T> => {
      try {
        for (;;) {
          if (job.cancelled) {
            item.status = 'cancelled';
            item.message = '已取消';
            expireAfter(id, 800);
            throw new ApiError('操作已停止', 'CANCELLED');
          }
          const controller = new AbortController();
          job.controller = controller;
          job.signals.push(controller.signal);
          try {
            const result = await task({ signal: controller.signal, report });
            job.controller = undefined;
            item.status = 'done';
            item.ratio = 1;
            if (item.total > 0) item.loaded = item.total;
            expireAfter(id, 1200);
            return result;
          } catch (error) {
            job.controller = undefined;
            if (job.paused && !job.cancelled) {
              item.status = 'paused';
              item.message = '已暂停';
              await new Promise<void>((resolve) => {
                job.wake = resolve;
              });
              if (job.cancelled) {
                item.status = 'cancelled';
                item.message = '已取消';
                expireAfter(id, 800);
                throw new ApiError('操作已停止', 'CANCELLED');
              }
              item.status = 'running';
              item.message = '';
              continue;
            }
            const cancelled =
              job.cancelled ||
              controller.signal.aborted ||
              (error instanceof ApiError && error.code === 'CANCELLED');
            item.status = cancelled ? 'cancelled' : 'failed';
            item.message = cancelled
              ? '已取消'
              : error instanceof Error
                ? error.message
                : '传输失败，请重试';
            if (cancelled) expireAfter(id, 800);
            throw error;
          }
        }
      } finally {
        outer?.removeEventListener('abort', abortOuter);
        jobs.delete(id);
        if (job.cancelled) {
          for (const signal of job.signals) {
            try {
              await discardUpload(signal);
            } catch {
              // 清理失败不覆盖取消结果，服务端会话到期后也会被回收。
            }
          }
        }
      }
    };
    return runLoop();
  }
  function upload<T>(
    title: string,
    task: (context: TransferContext) => Promise<T>,
    outer?: AbortSignal,
  ) {
    return run('upload', title, task, outer);
  }
  function download<T>(
    title: string,
    task: (context: TransferContext) => Promise<T>,
    outer?: AbortSignal,
  ) {
    return run('download', title, task, outer);
  }
  return {
    items,
    running,
    failed,
    finished,
    visible,
    upload,
    download,
    pause,
    resume,
    cancel,
    dismiss,
    clearFinished,
    reset,
  };
});