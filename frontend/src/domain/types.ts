/** 个人主页选定的报考专业：选定院校专业后靠 programId 定位，未选定时只有学科。 */
export interface MajorChoice {
  /** 学科名（计算机 / 教育学 / 经管 / 医学）。 */
  discipline: string;
  /** 展示名称：选了院校专业是专业名，只选学科时是学科名。 */
  label: string;
  programId?: string;
  schoolName?: string;
  programName?: string;
  /** 考试年份，真实接口按年份发布专业目录与学科配置。 */
  year?: number;
}
export type Subject = '数学' | '英语' | '政治' | '专业课';
export type LoadState = 'idle' | 'loading' | 'success' | 'empty' | 'error' | 'cancelled';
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
export interface Attempt {
  questionId: string;
  selected: number;
  correct: boolean;
  time: string;
  kind: 'practice' | 'exam';
}
export interface PlanTask {
  id: string;
  title: string;
  subject: Subject;
  minutes: number;
  date: string;
  done: boolean;
}
export interface Plan {
  id: string;
  version: number;
  cycle: string;
  target: string;
  tasks: PlanTask[];
  createdAt: string;
}
export interface ExamSession {
  id: string;
  questionIds: string[];
  answers: Record<string, number>;
  startedAt: number;
  durationSeconds: number;
  submittedAt?: number;
}
export interface Notice {
  id: string;
  category: string;
  title: string;
  date: string;
  source: string;
  content: string;
  important: boolean;
}
export interface LearningEvent {
  subject: Subject;
  minutes: number;
  date: string;
  focused: boolean;
  /** 由「标记已学完」写入的事件记录来源知识点，取消完成状态时据此回退。 */
  unitId?: string;
}
export interface Message {
  id: string;
  role: 'assistant' | 'user';
  content: string;
}
export interface CourseUnit {
  id: string;
  title: string;
  tag: string;
  duration: number;
  content: string;
  points: string[];
}
