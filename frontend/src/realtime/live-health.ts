/**
 * 文件说明：实时连接（SSE）健康状态判定与代理假连接探测的纯函数，供看板与单元测试共用。
 */

export type LiveState = 'idle' | 'online' | 'reconnecting' | 'blocked';

/** 服务端每 15 秒发一次心跳，超过 35 秒没有任何心跳就视为断流。 */
export const HEARTBEAT_TIMEOUT_MS = 35_000;

/** 心跳是否已经超时；还没收到过心跳（lastBeatAt=0）时不算超时，交给连接状态判断。 */
export function heartbeatExpired(
  lastBeatAt: number,
  now: number,
  timeout: number = HEARTBEAT_TIMEOUT_MS,
): boolean {
  return lastBeatAt > 0 && now - lastBeatAt > timeout;
}

/**
 * 判断一次 SSE / 长连接探测响应是不是“假连接”：
 * 反向代理把推送路径当普通接口返回 2xx 且不是 text/event-stream 时判定为 blocked；
 * 正常返回事件流为 stream；其余（4xx、超时、网络错误）为 unknown，不据此下结论。
 */
export function classifyEventStream(
  ok: boolean,
  contentType: string | null | undefined,
): 'stream' | 'blocked' | 'unknown' {
  const type = (contentType || '').toLowerCase();
  if (type.includes('text/event-stream')) return 'stream';
  if (ok) return 'blocked';
  return 'unknown';
}

/** 看板顶部连接状态文案。 */
export function liveStatusText(state: LiveState, stale: boolean): string {
  if (state === 'online' && !stale) return '实时连接正常';
  if (state === 'blocked') return '实时推送被代理拦截，已切换为定时刷新';
  if (state === 'reconnecting' || stale) return '实时连接中断，正在重连，数据可能已过期';
  return '正在建立实时连接';
}