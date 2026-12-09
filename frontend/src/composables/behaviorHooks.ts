import { track } from './useBehaviorTracker';

/**
 * 页面访问埋点：由路由 afterEach 调用，补齐 page_view 事件。
 * 当前页路径由 track 从 location.pathname 读取，这里只补来源页。
 */
export function trackPageView(referrerPath: string): void {
  track('page_view', { entry: 'route', referrerPath: referrerPath.slice(0, 128) });
}

/**
 * 监听请求层抛出的行为错误事件，转成 api_error 埋点。
 * 请求层不直接依赖埋点模块，避免 client 与 tracker 相互引用。
 */
export function installApiErrorTracking(): void {
  window.addEventListener('behavior:api-error', (event) => {
    const detail = (event as CustomEvent<{ path: string; status: number; code: string; durationMs: number }>)
      .detail;
    if (!detail || !detail.path || detail.path.includes('/analytics/behavior-events')) return;
    track(
      'api_error',
      {
        op: detail.path.slice(0, 32),
        httpStatus: detail.status,
        bizCode: (detail.code || 'UNKNOWN').slice(0, 64),
        durationMs: Math.max(0, Math.min(60000, Math.round(detail.durationMs))),
      },
      { source: 'web' },
    );
  });
}
