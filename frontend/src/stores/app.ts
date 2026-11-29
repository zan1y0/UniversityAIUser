/**
 * 文件说明：全局应用状态仓库，维护运行模式、当前用户、会话检查及消息提示。
 */
import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import type { AppMode, User } from '../domain/types';
import { useCatalogStore } from './catalog';
import { clearCsrf } from '../api/client';
import { sessionValue, saveSessionValue } from '../domain/session-storage';

export const useAppStore = defineStore('app', () => {
  const mode = ref<AppMode>(sessionValue('kaoyan-mode') === 'demo' ? 'demo' : 'live');
  const user = ref<User | null>(null);
  const sessionChecked = ref(false);
  const toast = ref('');
  const displayName = computed(() =>
    mode.value === 'demo' ? '研途同学' : user.value?.nickname || '访客',
  );
  let toastTimer: ReturnType<typeof setTimeout>;
  /**
   * 更新应用级提示消息，反馈当前用户操作结果。
   *
   * @param message 消息内容或错误说明
   */
  function notify(message: string) {
    toast.value = message;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (toast.value = ''), 4500);
  }
  /**
   * 切换演示或真实模式，并按模式重置身份与目录状态。
   *
   * @param value 待校验、转换或保存的当前值
   */
  function setMode(value: AppMode) {
    mode.value = value;
    user.value = null;
    sessionChecked.value = false;
    useCatalogStore().reset();
    clearCsrf();
    saveSessionValue('kaoyan-mode', value);
  }
  return { mode, user, sessionChecked, toast, displayName, notify, setMode };
});
