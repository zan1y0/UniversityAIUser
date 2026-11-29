/**
 * 文件说明：学习业务纯函数，处理本地日期、计划、练习和考试等页面计算。
 */
import type { ExamSession, PlanTask, Question, Subject } from './types';

/**
 * 按本地日期构造 YYYY-MM-DD 字符串，避免 UTC 转换造成日期偏移。
 *
 * @param date 参与日期计算的时间对象
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function localDate(date = new Date()): string {
  /**
   * 为日期或时间数字补齐两位。
   *
   * @param n 当前流程的 n 输入，类型为 number
   */
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}
/**
 * 根据服务端截止时间计算剩余秒数，并处理已到期边界。
 *
 * @param session 当前流程的 session 输入，类型为 ExamSession
 * @param now 用于本次计算的当前时刻
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function remainingSeconds(session: ExamSession, now = Date.now()): number {
  return session.submittedAt
    ? 0
    : Math.max(0, Math.ceil((session.startedAt + session.durationSeconds * 1000 - now) / 1000));
}
/**
 * 按题型比较已提交答案，计算演示练习或考试成绩。
 *
 * @param questions 当前练习或考试题目列表
 * @param answers 用户已填写的答案集合
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function gradeQuestions(questions: Question[], answers: Record<string, number>) {
  const correct = questions.filter((q) => answers[q.id] === q.answer).length;
  return {
    correct,
    total: questions.length,
    score: questions.length ? Math.round((correct / questions.length) * 100) : 0,
  };
}
/**
 * 根据学习目标和时长生成演示计划任务列表。
 *
 * @param cycle 当前流程的 cycle 输入，类型为 string
 * @param hours 当前流程的 hours 输入，类型为 number
 * @param start 当前流程的 start 输入，类型为 string
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function createTasks(cycle: string, hours: number, start: string): PlanTask[] {
  const days = cycle === '日计划' ? 1 : cycle === '周计划' ? 7 : 30;
  const subjects: Subject[] = ['数学', '英语', '政治', '专业课'];
  const titles = [
    '专题练习与错题复盘',
    '词汇记忆与长难句',
    '知识框架与考点回顾',
    '参考书与真题考点',
  ];
  return Array.from({ length: days * 4 }, (_, i) => {
    const date = new Date(`${start}T12:00:00`);
    date.setDate(date.getDate() + Math.floor(i / 4));
    return {
      id: crypto.randomUUID(),
      title: titles[i % 4]!,
      subject: subjects[i % 4]!,
      minutes: Math.round((hours * 60) / 4),
      date: localDate(date),
      done: false,
    };
  });
}
