import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import type { MajorChoice, User } from '../domain/types';
import { useCatalogStore } from './catalog';
import { ApiError, clearCsrf } from '../api/client';
import { execute } from '../api/contract';
import type { Profile } from '../api/generated';
import {
  readTargetProgram,
  targetProgramChoice,
  type TargetProgram,
} from '../domain/target-program';

export const useAppStore = defineStore('app', () => {
  const user = ref<User | null>(null);
  const sessionChecked = ref(false);
  const toast = ref('');
  const major = ref<MajorChoice | null>(null);
  const targetSaving = ref(false);
  const targetError = ref('');
  let targetOwner = '';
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
    major.value = null;
    targetOwner = '';
    targetError.value = '';
    clearCsrf();
  }
  function setMajor(value: MajorChoice | null) {
    major.value = value;
  }
  async function restoreTargetProgram(force = false): Promise<Profile | null> {
    if (!user.value || user.value.activeRole !== 'STUDENT') return null;
    const owner = user.value.id;
    const catalog = useCatalogStore();
    if (!force && targetOwner === owner) return catalog.profile;
    if (targetOwner !== owner) setMajor(null);
    targetError.value = '';
    try {
      const profile = await execute('op004', {});
      let choice: MajorChoice | null = null;
      if (profile.targetProgramId) {
        const detail = await execute('searchMajorDetail', {
          path: { id: profile.targetProgramId },
        });
        const program = readTargetProgram(detail.data);
        if (!program || program.id !== profile.targetProgramId)
          throw new ApiError('目标报考专业详情不完整，请重新选择', 'INVALID_RESPONSE');
        choice = targetProgramChoice(program);
      }
      if (user.value?.id !== owner) return null;
      catalog.collect(profile);
      setMajor(choice);
      targetOwner = owner;
      return profile;
    } catch (error) {
      if (user.value?.id === owner)
        targetError.value = error instanceof Error ? error.message : '目标报考专业读取失败，请重试';
      throw error;
    }
  }
  async function selectTargetProgram(program: TargetProgram) {
    if (!user.value || user.value.activeRole !== 'STUDENT')
      throw new ApiError('请登录学生账号后设置目标报考专业', 'UNAUTHENTICATED');
    if (targetSaving.value) throw new ApiError('正在保存目标报考专业，请稍候', 'INVALID_STATE');
    const owner = user.value.id;
    targetSaving.value = true;
    try {
      for (let attempt = 0; attempt < 2; attempt++) {
        const profile = await execute('op004', {});
        if (user.value?.id !== owner) throw new ApiError('账号已切换，请重新选择', 'INVALID_STATE');
        try {
          const saved = await execute('op005', {
            body: {
              undergraduateMajor: profile.undergraduateMajor,
              targetProgramId: program.id,
              targetDate: profile.targetDate,
              dailyMinutes: profile.dailyMinutes,
              timezone: profile.timezone,
              baseline: profile.baseline,
              version: profile.version,
            },
          });
          if (saved.targetProgramId !== program.id)
            throw new ApiError('目标报考专业保存结果不一致，请重试', 'INVALID_RESPONSE');
          if (user.value?.id === owner) {
            useCatalogStore().collect(saved);
            setMajor(targetProgramChoice(program));
            targetOwner = owner;
            targetError.value = '';
          }
          return saved;
        } catch (error) {
          if (attempt === 0 && error instanceof ApiError && error.code === 'VERSION_CONFLICT')
            continue;
          throw error;
        }
      }
      throw new ApiError('目标报考专业保存失败，请重试', 'VERSION_CONFLICT');
    } finally {
      targetSaving.value = false;
    }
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
    restoreTargetProgram,
    selectTargetProgram,
    targetSaving,
    targetError,
  };
});
