import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import type { AppMode, MajorChoice, User } from '../domain/types';
import { useCatalogStore } from './catalog';
import { clearCsrf } from '../api/client';
import { sessionValue, saveSessionValue, removeSessionValue } from '../domain/session-storage';

function readMajor(): MajorChoice | null {
  const raw = sessionValue('kaoyan-major');
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as MajorChoice;
    if (typeof parsed?.discipline !== 'string' || typeof parsed?.label !== 'string') return null;
    return parsed;
  } catch {
    return null;
  }
}

export const useAppStore = defineStore('app', () => {
  const mode = ref<AppMode>(sessionValue('kaoyan-mode') === 'demo' ? 'demo' : 'live');
  const user = ref<User | null>(null);
  const sessionChecked = ref(false);
  const toast = ref('');
  const major = ref<MajorChoice | null>(readMajor());
  const displayName = computed(() =>
    mode.value === 'demo' ? '研途同学' : user.value?.nickname || '访客',
  );
  let toastTimer: ReturnType<typeof setTimeout>;
  function notify(message: string) {
    toast.value = message;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (toast.value = ''), 4500);
  }
  function setMode(value: AppMode) {
    mode.value = value;
    user.value = null;
    sessionChecked.value = false;
    useCatalogStore().reset();
    clearCsrf();
    saveSessionValue('kaoyan-mode', value);
  }
  function setMajor(value: MajorChoice | null) {
    major.value = value;
    if (value) saveSessionValue('kaoyan-major', JSON.stringify(value));
    else removeSessionValue('kaoyan-major');
  }
  return {
    mode,
    user,
    sessionChecked,
    toast,
    major,
    displayName,
    notify,
    setMode,
    setMajor,
  };
});