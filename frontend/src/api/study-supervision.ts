/**
 * 文件说明：学习督促接口封装，读取模式和状态并提交任务督促动作。
 */
import { execute } from './contract';
import { ApiError } from './client';
import type {
  StudyMode,
  StudyReminderCard,
  StudyReminderAction,
  StudySupervisionTaskAction,
} from './generated';
export type { StudyMode, StudySupervisionState } from './generated';
/**
 * 学习提醒卡片允许的动作编码。
 */
export type StudyAction = StudyReminderAction;
/**
 * 学习督促任务允许执行的动作编码。
 */
export type TaskAction = StudySupervisionTaskAction;

export const studyModes = {
  SCHOLAR: {
    label: '学霸模式',
    primary: '开始推荐任务',
    description: '晚 5 分钟提醒，给出清晰的下一步。',
  },
  GENTLE: {
    label: '温柔模式',
    primary: '先学 5 分钟',
    description: '晚 10 分钟提醒，从一个小步骤开始。',
  },
  STRICT: {
    label: '严管模式',
    primary: '立即开始计时',
    description: '到点提醒，5 分钟后可追加提醒。',
  },
} as const;

export const studySupervision = {
  /**
   * 读取督学模式；调用 GET /api/v1/study-mode，请求及响应由契约执行层校验。
   *
   * @param signal 用于取消请求或异步等待的 AbortSignal
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async mode(signal: AbortSignal) {
    try {
      return (await execute('op097', {}, { signal })).mode;
    } catch (error) {
      if (!canTryLegacySettings(error)) throw error;
      const preferences = await execute('op012', {}, { signal });
      return preferences.mode.toUpperCase() as StudyMode;
    }
  },
  /**
   * 读取数字人督学状态；调用 GET /api/v1/study-supervision，请求及响应由契约执行层校验。
   *
   * @param date 参与日期计算的时间对象
   * @param signal 用于取消请求或异步等待的 AbortSignal
   */
  state: (date: string, signal: AbortSignal) => execute('op099', { query: { date } }, { signal }),
  /**
   * 保存督学模式；调用 PUT /api/v1/study-mode，请求及响应由契约执行层校验。
   *
   * @param mode 目标学习模式或运行模式
   * @param signal 用于取消请求或异步等待的 AbortSignal
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async save(mode: StudyMode, signal: AbortSignal) {
    try {
      return await execute('op098', { body: { mode } }, { signal });
    } catch (error) {
      if (!canTryLegacySettings(error)) throw error;
      const preferences = await execute('op012', {}, { signal });
      const legacyMode = mode.toLowerCase() as typeof preferences.mode;
      if (preferences.mode === legacyMode) return { mode };
      const updated = await execute(
        'op013',
        {
          body: { ...preferences, mode: legacyMode },
        },
        { signal },
      );
      return { mode: updated.mode.toUpperCase() as StudyMode };
    }
  },
  /**
   * 执行数字人督学操作；调用 PUT /api/v1/study-supervision/tasks/{taskId}，请求及响应由契约执行层校验。
   *
   * @param taskId 目标任务标识
   * @param body 待提交的请求正文
   * @param signal 用于取消请求或异步等待的 AbortSignal
   */
  act: (taskId: string, body: TaskAction, signal: AbortSignal) =>
    execute('op100', { path: { taskId }, body }, { signal }),
};

/**
 * 判断错误是否表示后端尚未提供学习督促接口。
 *
 * @param error 当前请求或业务操作失败原因
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function missingStudyEndpoint(error: unknown) {
  return error instanceof ApiError && (error.status === 404 || error.status === 405);
}

/**
 * 根据失败状态决定是否可以尝试兼容旧设置接口。
 *
 * @param error 当前请求或业务操作失败原因
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
function canTryLegacySettings(error: unknown) {
  // Older servers route unknown endpoints through their generic error handler.
  return missingStudyEndpoint(error) ||
    (error instanceof ApiError && error.status === 500 && error.code === 'INTERNAL_ERROR');
}

/**
 * 将时间转换为上海时区的表单输入表示，避免浏览器时区差异。
 *
 * @param at 当前流程的 at 输入，类型为 string | number
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function shanghaiInput(at: string | number = Date.now()) {
  const millis = typeof at === 'string' ? Date.parse(at) : at;
  return new Date(millis + 8 * 3600_000).toISOString().slice(0, 16);
}

const sampleTitle = '英语长难句';
export const supervisionPreview = {
  SCHOLAR: {
    action: 'START_RECOMMENDED',
    text: '接下来学「英语长难句」。先确定一个可验收的小目标。',
    feedback: '已完成「英语长难句」。实际学习 20 分钟。',
  },
  GENTLE: {
    action: 'START_FIVE',
    text: '「英语长难句」可以从一小步开始：先读一句，找出主谓宾。先试 5 分钟。',
    feedback: '你完成了「英语长难句」，又推进了一项学习计划。可以继续学一小步，也可以先休息。',
  },
  STRICT: {
    action: 'START_TIMER',
    text: '「英语长难句」计划 10:00 开始，当前尚未开始。请立即计时或调整时间。',
    feedback:
      '「英语长难句」已完成。剩余 2 项任务。待办：数学练习、政治知识点复习。最近计划时间：11:00。',
  },
} as const;
/**
 * 根据模式和时间条件构造督促预览卡片。
 *
 * @param mode 目标学习模式或运行模式
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function previewCard(mode: StudyMode): StudyReminderCard {
  const sample = supervisionPreview[mode];
  return {
    taskId: 'preview',
    sourceTaskId: 'preview',
    title: sampleTitle,
    scheduledAt: '',
    scheduledLabel: '10:00',
    round: 1,
    action: sample.action,
    text: sample.text,
    priority: 2,
    minutes: 20,
  };
}
