/**
 * 文件说明：契约接口执行层，根据操作定义发起请求，校验数据并等待异步任务结果。
 */
import { operations, assertSchema, schemas, type Schema } from './schema';
import { request, ApiError } from './client';
import { flushStudyEvents } from './study-events';
import type { Operations, Job, EventPayload } from './generated';

/**
 * 从契约操作映射提取的合法 operationId 联合类型，限制可调用接口标识。
 */
export type OperationId = keyof Operations;
/**
 * 按 operationId 提取对应的请求参数类型，使路径、查询和正文获得类型检查。
 */
export interface Input {
  path?: Record<string, unknown>;
  query?: Record<string, unknown>;
  body?: unknown;
}
/**
 * 依据 operationId 校验输入并发起请求，按契约解析输出或异步任务结果。
 *
 * @param id 当前操作定位的资源标识
 * @param input 已收集的页面输入或待校验请求
 * @param options 请求、查询或浏览器能力配置
 * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
 */
export async function execute<K extends OperationId>(
  id: K,
  input: Operations[K]['input'],
  options?: { signal?: AbortSignal; key?: string },
): Promise<Operations[K]['output']>;
/**
 * 依据 operationId 校验输入并发起请求，按契约解析输出或异步任务结果。
 *
 * @param id 当前操作定位的资源标识
 * @param input 已收集的页面输入或待校验请求
 * @param options 请求、查询或浏览器能力配置
 * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
 */
export async function execute(
  id: OperationId,
  input: Input,
  options?: { signal?: AbortSignal; key?: string },
): Promise<unknown>;
/**
 * 依据 operationId 校验输入并发起请求，按契约解析输出或异步任务结果。
 *
 * @param id 当前操作定位的资源标识
 * @param input 已收集的页面输入或待校验请求
 * @param options 请求、查询或浏览器能力配置
 * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
 */
export async function execute(
  id: OperationId,
  input: Input,
  options: { signal?: AbortSignal; key?: string } = {},
): Promise<unknown> {
  const op = operations[id]!;
  if (op.idempotent && !options.key) throw new ApiError('缺少操作去重凭证', 'INVALID_REQUEST');
  for (const where of ['path', 'query'] as const) {
    for (const field of Object.keys(input[where] || {}))
      if (!op.parameters.some((p) => p.in === where && p.name === field))
        throw new ApiError('操作包含未约定的参数', 'INVALID_REQUEST');
  }
  let path = op.path.replace('/api/v1', '');
  const query = new URLSearchParams();
  for (const p of op.parameters.filter((p) => ['query', 'path'].includes(p.in))) {
    const value = (p.in === 'path' ? input.path : input.query)?.[p.name];
    if (value === undefined) {
      if (p.required) throw new ApiError('请选择或填写所需的关联资料', 'VALIDATION_FAILED');
      continue;
    }
    assertSchema(p.schema, value);
    if (p.in === 'path') path = path.replace(`{${p.name}}`, encodeURIComponent(String(value)));
    else query.set(p.name, Array.isArray(value) ? value.join(',') : String(value));
  }
  if (op.body && !op.multipart) assertSchema(op.body, input.body);
  if (query.size) path += `?${query}`;
  if (id === 'op072' || id === 'op074') await flushStudyEvents().catch(() => {});
  return request(path, {
    method: op.method,
    body: input.body,
    signal: options.signal,
    idempotencyKey: options.key,
    binary: id === 'op007' || id === 'op112' || id === 'op113',
    timeoutMs: op.multipart ? 60000 : 15000,
    responseSchema: op.response ? (raw) => assertSchema(op.response!, raw, true) : undefined,
  });
}
/**
 * 创建可取消的等待间隔，用于异步任务轮询。
 *
 * @param milliseconds 当前流程的 milliseconds 输入，类型为 number
 * @param signal 用于取消请求或异步等待的 AbortSignal
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
function pause(milliseconds: number, signal?: AbortSignal) {
  return new Promise<void>((resolve, reject) => {
    if (signal?.aborted) {
      reject(new ApiError('操作已停止', 'CANCELLED'));
      return;
    }
    /**
     * 取消轮询等待并结束当前异步任务结果订阅。
     */
    const cancel = () => {
      clearTimeout(timer);
      reject(new ApiError('操作已停止', 'CANCELLED'));
    };
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', cancel);
      resolve();
    }, milliseconds);
    signal?.addEventListener('abort', cancel, { once: true });
  });
}
/**
 * 轮询后台任务直到完成、失败或取消，校验最终结果并响应中止信号。
 *
 * @param id 当前操作定位的资源标识
 * @param signal 用于取消请求或异步等待的 AbortSignal
 * @param onUpdate 当前流程的 onUpdate 输入，类型为 (job: Job) => void
 * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
 */
export async function waitJob(id: string, signal: AbortSignal, onUpdate?: (job: Job) => void) {
  const deadline = Date.now() + 120000;
  for (let count = 0; count < 90 && Date.now() < deadline; count++) {
    const job = await execute('op009', { path: { id } }, { signal });
    onUpdate?.(job);
    if (job.status === 'completed') return job.result;
    if (['failed', 'failed_retryable', 'cancelled'].includes(job.status))
      throw new ApiError(
        job.error?.message || '生成未完成，请稍后重试',
        job.error?.code || job.status,
      );
    await pause(Math.min(1000 + count * 100, 3000), signal);
  }
  throw new ApiError('生成仍在进行，可稍后查询结果', 'TIMEOUT');
}
/**
 * 建立用户事件订阅，处理事件回调、重连、取消及权限失效。
 *
 * @param onEvent 当前流程的 onEvent 输入，类型为 (event: EventPayload) => void
 * @param onReconnect 当前流程的 onReconnect 输入，类型为 () => void
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function subscribeEvents(onEvent: (event: EventPayload) => void, onReconnect?: () => void) {
  let source: EventSource;
  let closed = false;
  let retry: ReturnType<typeof setTimeout> | undefined;
  const cancel = new AbortController();
  let opened = false;
  const received = new Set<string>();
  /**
   * 建立 SSE 事件流连接，校验事件并处理断线重连和订阅取消。
   */
  function connect() {
    if (closed) return;
    source = new EventSource(
      `${(import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/, '')}/events`,
      { withCredentials: true },
    );
    for (const name of [
      'ai.delta',
      'ai.completed',
      'job.failed',
      'task.reminder',
      'exam.scored',
      'policy.updated',
      'teaching.task.assigned',
    ])
      source.addEventListener(name, (message) => {
        try {
          const raw: unknown = JSON.parse((message as MessageEvent).data);
          assertSchema(schemas.EventPayload as Schema, raw, true);
          const event = raw as EventPayload;
          if (event.type !== name || received.has(event.eventId)) return;
          received.add(event.eventId);
          if (received.size > 2000) received.delete(received.values().next().value!);
          onEvent(event);
        } catch {
          /* 不符合契约的流式事件不进入业务页面。 */
        }
      });
    source.onopen = () => {
      if (opened) onReconnect?.();
      opened = true;
    };
    source.onerror = () => {
      source.close();
      // EventSource 无法读取401响应，先通过统一客户端恢复认证，再新建连接。
      void request('/auth/me', { signal: cancel.signal })
        .then(() => {
          if (!closed) retry = setTimeout(connect, 1000);
        })
        .catch((error: unknown) => {
          if (!closed && !(error instanceof ApiError && [401, 403].includes(error.status || 0)))
            retry = setTimeout(connect, 5000);
        });
    };
  }
  connect();
  return () => {
    closed = true;
    cancel.abort();
    clearTimeout(retry);
    source.close();
  };
}
