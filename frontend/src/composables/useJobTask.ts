import { ref, type Ref } from 'vue';
import { execute, waitJob, type Input, type OperationId } from '../api/contract';
import { ApiError } from '../api/client';
import type { JobResult } from '../api/generated';

export function useJobTask<K extends JobResult['kind']>(kind: K) {
  const busy = ref(false);
  const errorText = ref('');
  const notice = ref('');
  const result = ref<Extract<JobResult, { kind: K }> | null>(null) as Ref<
    Extract<JobResult, { kind: K }> | null
  >;

  async function run(
    id: OperationId,
    input: Input,
    texts: { doing?: string; done?: string; fallback?: string } = {},
  ) {
    busy.value = true;
    errorText.value = '';
    result.value = null;
    notice.value = texts.doing ?? '正在生成…';
    const controller = new AbortController();
    try {
      const accepted = (await execute(id, input, {
        key: crypto.randomUUID(),
        signal: controller.signal,
      })) as { jobId?: string } | null;
      if (!accepted || typeof accepted.jobId !== 'string')
        throw new ApiError('服务没有返回任务编号', 'INVALID_RESPONSE');
      const done = await waitJob(accepted.jobId, controller.signal);
      if (!done || done.kind !== kind)
        throw new ApiError('返回内容与预期不一致', 'INVALID_RESPONSE');
      result.value = done as Extract<JobResult, { kind: K }>;
      notice.value = texts.done ?? '';
    } catch (error) {
      errorText.value =
        error instanceof ApiError ? error.message : (texts.fallback ?? '生成失败，请稍后重试');
      notice.value = '';
    } finally {
      busy.value = false;
    }
  }

  function clear() {
    result.value = null;
    errorText.value = '';
    notice.value = '';
  }

  return { busy, errorText, notice, result, run, clear };
}
