/**
 * 文件说明：学习状态仓库，组织计划、练习、考试及学习事件相关的页面状态和计算。
 */
import { defineStore } from 'pinia';
import { computed, ref, watch } from 'vue';
import type { Attempt, ExamSession, LearningEvent, Plan, Subject } from '../domain/types';
import { localDate } from '../domain/logic';
import { isRecord } from '../api/client';

/**
 * 浏览器保存的演示学习状态，组合打卡、作答、计划和事件数据。
 */
interface DemoState {
  version: 1;
  checkins: string[];
  completedUnits: string[];
  attempts: Attempt[];
  plan: Plan | null;
  exam: ExamSession | null;
  events: LearningEvent[];
  followed: string[];
  reminders: boolean;
}
/**
 * 创建演示学习状态的初始结构。
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
const defaults = (): DemoState => ({
  version: 1,
  checkins: [],
  completedUnits: [],
  attempts: [],
  plan: null,
  exam: null,
  events: [],
  followed: [],
  reminders: true,
});
/**
 * 校验浏览器保存的演示数据结构，避免损坏状态进入页面。
 *
 * @param raw 当前流程的 raw 输入，类型为 string | null
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function parseDemoState(raw: string | null): DemoState {
  try {
    if (!raw || raw.length > 2_000_000) return defaults();
    const data: unknown = JSON.parse(raw);
    if (!isRecord(data) || data.version !== 1) return defaults();
    const v = data as Partial<DemoState>;
    if (
      !Array.isArray(v.checkins) ||
      !v.checkins.every((x) => typeof x === 'string') ||
      !Array.isArray(v.completedUnits) ||
      !v.completedUnits.every((x) => typeof x === 'string') ||
      !Array.isArray(v.attempts) ||
      !v.attempts.every(
        (a) =>
          isRecord(a) &&
          typeof a.questionId === 'string' &&
          Number.isInteger(a.selected) &&
          typeof a.correct === 'boolean' &&
          typeof a.time === 'string' &&
          ['practice', 'exam'].includes(String(a.kind)),
      ) ||
      !Array.isArray(v.events) ||
      !v.events.every(
        (e) =>
          isRecord(e) &&
          ['数学', '英语', '政治', '专业课'].includes(String(e.subject)) &&
          typeof e.minutes === 'number' &&
          Number.isFinite(e.minutes) &&
          e.minutes >= 0 &&
          typeof e.date === 'string' &&
          typeof e.focused === 'boolean',
      ) ||
      !Array.isArray(v.followed) ||
      !v.followed.every((x) => typeof x === 'string') ||
      typeof v.reminders !== 'boolean'
    )
      return defaults();
    // 用户可清空演示数据；只持久化本地示例学习行为，不存密码、会话凭据、对话或附件。
    if (
      v.plan &&
      (!isRecord(v.plan) ||
        typeof v.plan.id !== 'string' ||
        !Number.isInteger(v.plan.version) ||
        typeof v.plan.cycle !== 'string' ||
        typeof v.plan.target !== 'string' ||
        !Array.isArray(v.plan.tasks) ||
        v.plan.tasks.some(
          (t) =>
            !isRecord(t) ||
            typeof t.id !== 'string' ||
            typeof t.done !== 'boolean' ||
            typeof t.title !== 'string' ||
            typeof t.date !== 'string' ||
            typeof t.minutes !== 'number' ||
            !Number.isFinite(t.minutes) ||
            t.minutes <= 0 ||
            !['数学', '英语', '政治', '专业课'].includes(String(t.subject)),
        ))
    )
      return defaults();
    if (
      v.exam &&
      (!isRecord(v.exam) ||
        !Array.isArray(v.exam.questionIds) ||
        !v.exam.questionIds.length ||
        !v.exam.questionIds.every((x) => typeof x === 'string') ||
        typeof v.exam.startedAt !== 'number' ||
        !Number.isFinite(v.exam.startedAt) ||
        typeof v.exam.durationSeconds !== 'number' ||
        !Number.isFinite(v.exam.durationSeconds) ||
        v.exam.durationSeconds <= 0 ||
        !isRecord(v.exam.answers) ||
        !Object.values(v.exam.answers).every(
          (x) => typeof x === 'number' && Number.isInteger(x) && x >= 0 && x < 10,
        ) ||
        (v.exam.submittedAt !== undefined &&
          (typeof v.exam.submittedAt !== 'number' || !Number.isFinite(v.exam.submittedAt))))
    )
      return defaults();
    return { ...defaults(), ...v } as DemoState;
  } catch {
    return defaults();
  }
}
/**
 * 从浏览器存储恢复演示状态，解析失败时退回初始数据。
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
function restore(): DemoState {
  try {
    return parseDemoState(localStorage.getItem('kaoyan-demo-v1'));
  } catch {
    return defaults();
  }
}
export const useStudyStore = defineStore('study', () => {
  const state = ref<DemoState>(restore());
  const storageError = ref(false);
  watch(
    state,
    (value) => {
      try {
        localStorage.setItem('kaoyan-demo-v1', JSON.stringify(value));
        storageError.value = false;
      } catch {
        storageError.value = true;
      }
    },
    { deep: true },
  );
  const today = computed(() => localDate());
  const checkedIn = computed(() => state.value.checkins.includes(today.value));
  const wrongIds = computed(() => [
    ...new Set(state.value.attempts.filter((a) => !a.correct).map((a) => a.questionId)),
  ]);
  const correctRate = computed(() =>
    state.value.attempts.length
      ? Math.round(
          (state.value.attempts.filter((a) => a.correct).length / state.value.attempts.length) *
            100,
        )
      : 0,
  );
  const totalMinutes = computed(() => state.value.events.reduce((n, e) => n + e.minutes, 0));
  /**
   * 完成演示或真实学习打卡，并同步页面累计状态。
   */
  function checkin() {
    const date = localDate();
    if (!state.value.checkins.includes(date)) state.value.checkins.push(date);
  }
  /**
   * 完成演示课程单元并更新学习进度。
   *
   * @param id 当前操作定位的资源标识
   * @param subject 当前学习科目
   * @param minutes 当前流程的 minutes 输入，类型为 number
   */
  function completeUnit(id: string, subject: Subject, minutes: number) {
    if (!state.value.completedUnits.includes(id)) {
      state.value.completedUnits.push(id);
      state.value.events.push({ subject, minutes, date: localDate(), focused: false });
    }
  }
  /**
   * 恢复当前演示状态或交互的初始值。
   */
  function reset() {
    state.value = defaults();
  }
  return {
    state,
    today,
    checkedIn,
    wrongIds,
    correctRate,
    totalMinutes,
    storageError,
    checkin,
    completeUnit,
    reset,
  };
});
