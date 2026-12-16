/**
 * 文件说明：文件传输任务的全局登记处。
 * 页面只需把实际传输动作交给 upload / download，进度、取消、失败原因由本 store 统一维护，
 * 浮层组件（TransferProgress.vue）只读渲染，不参与业务逻辑。
 */
import { computed, reactive, ref } from 'vue';
import { defineStore } from 'pinia';
import { ApiError } from '../api/errors';
import type { TransferProgress } from '../api/transfer';

export type TransferKind = 'upload' | 'download';
export type TransferStatus = 'running' | 'done' | 'failed' | 'cancelled';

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

export const useTransfersStore = defineStore('transfers', () => {
  const items = ref<TransferItem[]>([]);
  const running = computed(() => items.value.filter((item) => item.status === 'running'));
  const failed = computed(() => items.value.filter((item) => item.status === 'failed'));
  const finished = computed(() => items.value.filter((item) => item.status !== 'running'));
  const visible = computed(() => running.value.length > 0 || failed.value.length > 0);

  const controllers = new Map<string, AbortController>();
  const timers = new Map<string, ReturnType<typeof setTimeout>>();
  let sequence = 0;

  function forget(id: string) {
    const timer = timers.get(id);
    if (timer) {
      clearTimeout(timer);
      timers.delete(id);
    }
    controllers.delete(id);
    items.value = items.value.filter((item) => item.id !== id);
  }
  function expireAfter(id: string, delay: number) {
    if (timers.has(id)) return;
    timers.set(
      id,
      setTimeout(() => forget(id), delay),
    );
  }
  /** 用户主动取消：中断底层请求，状态由 run 的 catch 落定。 */
  function cancel(id: string) {
    controllers.get(id)?.abort();
  }
  /** 关闭一条已结束的记录（成功项会自动消失，这里用于失败项）。 */
  function dismiss(id: string) {
    if (controllers.has(id)) cancel(id);
    forget(id);
  }
  function clearFinished() {
    for (const item of [...items.value]) if (item.status !== 'running') forget(item.id);
  }
  /** 切换账号或卸载时清空，避免把上一位用户的文件名留在浮层里。 */
  function reset() {
    for (const controller of controllers.values()) controller.abort();
    for (const timer of timers.values()) clearTimeout(timer);
    timers.clear();
    controllers.clear();
    items.value = [];
  }
  async function run<T>(
    kind: TransferKind,
    title: string,
    task: (context: TransferContext) => Promise<T>,
    outer?: AbortSignal,
  ): Promise<T> {
    const id = `${kind}-${Date.now().toString(36)}-${(sequence += 1)}`;
    const controller = new AbortController();
    controllers.set(id, controller);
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
    const abort = () => controller.abort();
    if (outer) {
      if (outer.aborted) controller.abort();
      else outer.addEventListener('abort', abort, { once: true });
    }
    const report = (progress: TransferProgress) => {
      item.loaded = progress.loaded;
      item.total = progress.total;
      item.ratio = progress.ratio;
    };
    try {
      const result = await task({ signal: controller.signal, report });
      item.status = 'done';
      item.ratio = 1;
      if (item.total > 0) item.loaded = item.total;
      expireAfter(id, 1200);
      return result;
    } catch (error) {
      const cancelled =
        controller.signal.aborted || (error instanceof ApiError && error.code === 'CANCELLED');
      item.status = cancelled ? 'cancelled' : 'failed';
      item.message = cancelled
        ? '已取消'
        : error instanceof Error
          ? error.message
          : '传输失败，请重试';
      if (cancelled) expireAfter(id, 800);
      throw error;
    } finally {
      outer?.removeEventListener('abort', abort);
    }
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
    cancel,
    dismiss,
    clearFinished,
    reset,
  };
});
