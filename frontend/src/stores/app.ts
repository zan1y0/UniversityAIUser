import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import type { MajorChoice, User } from '../domain/types';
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
  const user = ref<User | null>(null);
  const sessionChecked = ref(false);
  const toast = ref('');
  const major = ref<MajorChoice | null>(readMajor());
  const displayName = computed(() => user.value?.nickname || '访客');
  let toastTimer: ReturnType<typeof setTimeout>;
  function notify(message: string) {
    toast.value = message;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (toast.value = ''), 4500);
  }
  /** 退出登录或登录过期：清空身份与缓存，不改动本地学习进度。 */
  function clearSession() {
    user.value = null;
    sessionChecked.value = false;
    useCatalogStore().reset();
    clearCsrf();
  }
  function setMajor(value: MajorChoice | null) {
    major.value = value;
    if (value) saveSessionValue('kaoyan-major', JSON.stringify(value));
    else removeSessionValue('kaoyan-major');
  }
  return {
    user,
    sessionChecked,
    toast,
    major,
    displayName,
    notify,
    clearSession,
    setMajor,
  };
});
