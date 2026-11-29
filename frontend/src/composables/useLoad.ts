/**
 * 文件说明：异步加载状态组合函数，统一维护加载、成功、空结果及错误状态。
 */
import { ref } from 'vue';
import { ApiError } from '../api/client';
import type { LoadState } from '../domain/types';
/**
 * 创建可复用的异步加载状态、错误和执行方法，供页面组合使用。
 * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
 */
export function useLoad() {
  const status = ref<LoadState>('idle');
  const error = ref('');
  /**
   * 包装当前异步操作，统一维护加载、错误提示和结果状态。
   *
   * @param operation 当前契约操作定义
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async function run<T>(operation: () => Promise<T>): Promise<T | undefined> {
    status.value = 'loading';
    error.value = '';
    try {
      const result = await operation();
      status.value = Array.isArray(result) && !result.length ? 'empty' : 'success';
      return result;
    } catch (e) {
      status.value = e instanceof ApiError && e.code === 'CANCELLED' ? 'cancelled' : 'error';
      error.value = e instanceof Error ? e.message : '操作失败';
      return undefined;
    }
  }
  return { status, error, run };
}
