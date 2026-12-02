import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { vDebounce } from '../../src/directives/debounce';
const directive = vDebounce as {
  mounted: (el: HTMLElement, binding: unknown) => void;
  updated: (el: HTMLElement, binding: unknown) => void;
  unmounted: (el: HTMLElement) => void;
};
beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());
it('卸载时取消已排队的回调', () => {
  const el = new EventTarget() as HTMLElement;
  const handler = vi.fn();
  directive.mounted(el, { value: handler, arg: '300' });
  el.dispatchEvent(new Event('click'));
  directive.unmounted(el);
  vi.advanceTimersByTime(1000);
  expect(handler).not.toHaveBeenCalled();
});
it('改变等待时间时清理旧定时器', () => {
  const el = new EventTarget() as HTMLElement;
  const old = vi.fn(),
    latest = vi.fn();
  directive.mounted(el, { value: old, arg: '300' });
  el.dispatchEvent(new Event('click'));
  directive.updated(el, { value: latest, arg: '100' });
  el.dispatchEvent(new Event('click'));
  vi.advanceTimersByTime(1000);
  expect(old).not.toHaveBeenCalled();
  expect(latest).toHaveBeenCalledTimes(1);
  directive.unmounted(el);
});
