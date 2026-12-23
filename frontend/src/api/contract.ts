import { operations, assertSchema, schemas, type Schema } from './schema';
import { request, ApiError } from './client';
import type { Operations, Job, EventPayload } from './generated';

export type OperationId = keyof Operations;
export interface Input {
  path?: Record<string, unknown>;
  query?: Record<string, unknown>;
  body?: unknown;
}
/**
 * 按契约校验入参并拼出请求路径。fetch / XHR / 流式下载三种传输层共用同一份校验。
 * skipBodyCheck 给原始字节请求（例如分片 PUT）用：契约里 body 是字符串，实际传的是 Blob。
 */
export function prepare(id: OperationId, input: Input, options: { skipBodyCheck?: boolean } = {}) {
  const op = operations[id]!;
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
  if (!options.skipBodyCheck && op.body && !op.multipart) assertSchema(op.body, input.body);
  if (query.size) path += `?${query}`;
  return { op, path };
}
export async function execute<K extends OperationId>(
  id: K,
  input: Operations[K]['input'],
  options?: { signal?: AbortSignal; key?: string },
): Promise<Operations[K]['output']>;
export async function execute(
  id: OperationId,
  input: Input,
  options?: { signal?: AbortSignal; key?: string },
): Promise<unknown>;
export async function execute(
  id: OperationId,
  input: Input,
  options: { signal?: AbortSignal; key?: string } = {},
): Promise<unknown> {
  const op = operations[id]!;
  if (op.idempotent && !options.key) throw new ApiError('缺少操作去重凭证', 'INVALID_REQUEST');
  const { path } = prepare(id, input);
  return request(path, {
    method: op.method,
    body: input.body,
    signal: options.signal,
    idempotencyKey: options.key,
    binary: id === 'op007' || id === 'op112' || id === 'op113',
    // Recommendations may load several years of evidence on a cold cache.
    timeoutMs: op.multipart ? 60000 : id === 'op020' ? 45000 : 15000,
    responseSchema: op.response ? (raw) => assertSchema(op.response!, raw, true) : undefined,
  });
}
function pause(milliseconds: number, signal?: AbortSignal) {
  return new Promise<void>((resolve, reject) => {
    if (signal?.aborted) {
      reject(new ApiError('操作已停止', 'CANCELLED'));
      return;
    }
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
export async function waitJob(id: string, signal: AbortSignal, onUpdate?: (job: Job) => void) {
  const deadline = Date.now() + 240000;
  for (let count = 0; count < 180 && Date.now() < deadline; count++) {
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
import { classifyEventStream, type LiveState } from '../realtime/live-health';

export interface EventStreamOptions {
  /** 连接状态变化：online=已建立，reconnecting=断线重连中，blocked=探测到代理假连接。 */
  onState?: (state: LiveState) => void;
  /** 收到服务端命名心跳事件时回调，用于前端断流看门狗。 */
  onHeartbeat?: () => void;
}

/**
 * 探测事件流地址是否被反向代理当普通接口处理（2xx 但不是 text/event-stream）。
 * 与聊天 WebSocket 的假连接探测同一思路：探测只用于诊断，不改变 EventSource 自身的重连策略。
 */
export async function probeEventStream(url: string, timeoutMs = 5000): Promise<'stream' | 'blocked' | 'unknown'> {
  const controller = typeof AbortController === 'function' ? new AbortController() : undefined;
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : undefined;
  try {
    const response = await fetch(url, {
      method: 'GET',
      credentials: 'include',
      headers: { Accept: 'text/event-stream' },
      signal: controller?.signal,
    });
    const verdict = classifyEventStream(response.ok, response.headers.get('Content-Type'));
    void response.body?.cancel?.();
    return verdict;
  } catch {
    return 'unknown';
  } finally {
    if (timer) clearTimeout(timer);
  }
}

export function subscribeEvents(
  onEvent: (event: EventPayload) => void,
  onReconnect?: () => void,
  options: EventStreamOptions = {},
) {
  const url = `${(import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/, '')}/events`;
  const received = new Set<string>();
  let source: EventSource | null = null;
  let retryTimer: ReturnType<typeof setTimeout> | undefined;
  let retryAttempt = 0;
  let opened = false;
  let closed = false;

  const connect = () => {
    if (closed) return;
    source = new EventSource(url, { withCredentials: true });
    const current = source;
    for (const name of [
      'ai.delta',
      'ai.completed',
      'job.failed',
      'task.reminder',
      'exam.scored',
      'policy.updated',
      'teaching.task.assigned',
    ])
      current.addEventListener(name, (message) => {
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
    // 服务端每 15 秒发送的命名心跳事件；只用于刷新前端存活时间，不进入业务事件分发。
    current.addEventListener('heartbeat', () => options.onHeartbeat?.());
    current.onopen = () => {
      retryAttempt = 0;
      const reconnected = opened;
      opened = true;
      options.onState?.('online');
      if (reconnected) onReconnect?.();
    };
    current.onerror = () => {
      if (closed || source !== current) return;
      // EventSource 自身会自动重连，这里接管为指数退避，并探测是否被代理拦截成假连接。
      options.onState?.('reconnecting');
      void probeEventStream(url).then((verdict) => {
        if (verdict === 'blocked' && !closed) options.onState?.('blocked');
      });
      current.close();
      source = null;
      const delay = Math.min(30000, 2000 * 2 ** Math.min(retryAttempt, 4));
      retryAttempt += 1;
      retryTimer = setTimeout(connect, delay);
    };
  };

  connect();
  return () => {
    closed = true;
    if (retryTimer !== undefined) clearTimeout(retryTimer);
    source?.close();
    source = null;
  };
}
