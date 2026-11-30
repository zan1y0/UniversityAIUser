import { onMounted, onUnmounted, watch } from 'vue';
import { useRoute } from 'vue-router';
import { useAppStore } from '../stores/app';
import { StudyEventRecorder, studyType } from '../domain/study-events';
import { request } from '../api/client';
import { registerStudyRecorder } from '../api/study-events';

export function useStudyTimer() {
  const app = useAppStore();
  const route = useRoute();
  const timer = new StudyEventRecorder(
    (event, signal) =>
      request('/analytics/study-events', {
        method: 'POST',
        body: event,
        idempotencyKey: event.eventId,
        signal,
      }),
    {
      getItem: (key) => {
        try {
          return sessionStorage.getItem(key);
        } catch {
          return null;
        }
      },
      setItem: (key, value) => {
        try {
          sessionStorage.setItem(key, value);
        } catch {
          /* 内存重试 */
        }
      },
    },
  );
  const unregister = registerStudyRecorder(timer);
  let reportedFailure = false;
  const flush = () =>
    void timer
      .flush()
      .then(() => {
        reportedFailure = false;
      })
      .catch(() => {
        if (!reportedFailure && app.user) app.notify('学习时长暂未同步，已保留并将自动重试');
        reportedFailure = true;
      });
  watch(
    () => [app.mode, app.user?.id, app.user?.activeRole, route.path] as const,
    () => {
      timer.setContext(
        app.mode === 'live' && app.user?.activeRole === 'STUDENT' ? app.user.id : null,
        studyType(route.path),
      );
      flush();
    },
    { immediate: true, flush: 'sync' },
  );
  const activity = () => timer.activity();
  const visibility = () => {
    timer.setVisible(document.visibilityState === 'visible');
    flush();
  };
  const pagehide = () => {
    timer.setVisible(false);
  };
  let interval: ReturnType<typeof setInterval>;
  onMounted(() => {
    visibility();
    interval = setInterval(flush, 30_000);
    document.addEventListener('visibilitychange', visibility);
    window.addEventListener('pagehide', pagehide);
    window.addEventListener('pageshow', visibility);
    window.addEventListener('online', flush);
    for (const name of ['pointerdown', 'keydown', 'scroll'])
      window.addEventListener(name, activity, { passive: true });
  });
  onUnmounted(() => {
    timer.setVisible(false);
    clearInterval(interval);
    document.removeEventListener('visibilitychange', visibility);
    window.removeEventListener('pagehide', pagehide);
    window.removeEventListener('pageshow', visibility);
    window.removeEventListener('online', flush);
    for (const name of ['pointerdown', 'keydown', 'scroll'])
      window.removeEventListener(name, activity);
    unregister();
  });
}
