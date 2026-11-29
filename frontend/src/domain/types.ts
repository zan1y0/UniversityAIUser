/**
 * 文件说明：前端业务类型定义，描述用户、学习资源、计划、作答及页面状态等数据。
 */
/**
 * 前端运行模式，区分演示数据与真实后端接口。
 */
export type AppMode = 'demo' | 'live';
/**
 * 页面使用的学习科目名称联合类型。
 */
export type Subject = '数学' | '英语' | '政治' | '专业课';
/**
 * 异步页面状态，区分初始、加载、成功、空结果、错误和取消。
 */
export type LoadState = 'idle' | 'loading' | 'success' | 'empty' | 'error' | 'cancelled';
/**
 * 页面当前用户身份，包含角色、有效权限和账号展示字段。
 */
export interface User {
  id: string;
  nickname: string;
  email?: string;
  activeRole?: 'STUDENT' | 'TEACHER' | 'ADMIN';
  roles?: string[];
  permissions?: string[];
  targetSchool?: string;
  targetMajor?: string;
}
/**
 * 院校列表和演示页面使用的专业概览数据。
 */
export interface School {
  id: string;
  name: string;
  region: string;
  major: string;
  difficulty: string;
  line: number;
  enrollment: number;
  ratio: string;
  scoreRange: string;
  risk: string;
  source: string;
}
/**
 * 页面练习或考试使用的题目与答案类型。
 */
export interface Question {
  id: string;
  subject: Subject;
  topic: string;
  stem: string;
  options: string[];
  answer: number;
  explanation: string;
}
/**
 * 前端练习作答及判定结果。
 */
export interface Attempt {
  questionId: string;
  selected: number;
  correct: boolean;
  time: string;
  kind: 'practice' | 'exam';
}
/**
 * 前端学习计划任务，记录内容、时间、优先级和完成状态。
 */
export interface PlanTask {
  id: string;
  title: string;
  subject: Subject;
  minutes: number;
  date: string;
  done: boolean;
}
/**
 * 前端学习计划视图，组合任务和学习目标。
 */
export interface Plan {
  id: string;
  version: number;
  cycle: string;
  target: string;
  tasks: PlanTask[];
  createdAt: string;
}
/**
 * 前端考试会话状态，组合试卷、答案和截止时间等数据。
 */
export interface ExamSession {
  id: string;
  questionIds: string[];
  answers: Record<string, number>;
  startedAt: number;
  durationSeconds: number;
  submittedAt?: number;
}
/**
 * 页面展示的政策或院校通知。
 */
export interface Notice {
  id: string;
  category: string;
  title: string;
  date: string;
  source: string;
  content: string;
  important: boolean;
}
/**
 * 前端学习行为事件，用于本地学习统计与展示。
 */
export interface LearningEvent {
  subject: Subject;
  minutes: number;
  date: string;
  focused: boolean;
}
/**
 * 助手聊天消息的内容、方向和处理状态。
 */
export interface Message {
  id: string;
  role: 'assistant' | 'user';
  content: string;
}
/**
 * 学习课程单元及完成状态数据。
 */
export interface CourseUnit {
  id: string;
  title: string;
  tag: string;
  duration: number;
  content: string;
  points: string[];
}
