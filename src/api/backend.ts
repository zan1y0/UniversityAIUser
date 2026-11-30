import { execute, waitJob } from './contract';
import { clearCsrf, ApiError, isRecord, request } from './client';
import type {
  KnowledgeRecommendations,
  KnowledgeTree,
  MasteryEstimates,
  TrainingSequencePage,
} from './generated';
import type { User, School, Notice } from '../domain/types';

export const backend = {
  async avatarChat(
    text: string,
    contextId: string,
    signal = new AbortController().signal,
  ): Promise<string> {
    const accepted = await execute(
      'op014',
      { body: { text, contextId } },
      { key: crypto.randomUUID(), signal },
    );
    const result = await waitJob(accepted.jobId, signal);
    if (!result || result.kind !== 'avatarInteraction' || !result.text.trim())
      throw new ApiError('数字人回复暂不可用', 'INVALID_RESPONSE');
    return result.text;
  },
  async login(email: string, password: string): Promise<User> {
    return identity('/auth/login', { email, password });
  },
  async register(email: string, password: string, displayName: string, code: string,
    confirmPassword: string, acceptedTerms: boolean): Promise<User> {
    return identity('/auth/register', { email, password, displayName, code, confirmPassword, acceptedTerms });
  },
  async switchWorkspace(workspace: string): Promise<User> {
    return identity('/auth/workspace', { workspace });
  },
  async logout() {
    await request('/auth/logout', { method: 'POST' });
    clearCsrf();
  },
  async currentUser(): Promise<User> {
    return authUser(await request('/auth/me'));
  },
  async chat(
    text: string,
    _context: string,
    signal = new AbortController().signal,
  ): Promise<string> {
    const knowledge = await execute(
      'op025',
      { query: { subject: 'math', examType: 'math1', year: new Date().getFullYear() + 1 } },
      { signal },
    );
    const conversation = await execute(
      'op037',
      { body: { subjectId: knowledge.subjectId } },
      { key: crypto.randomUUID(), signal },
    );
    const key = crypto.randomUUID();
    const accepted = await execute(
      'op039',
      {
        path: { id: conversation.id },
        body: {
          text,
          subjectId: knowledge.subjectId,
          requestId: key,
          contextVersion: conversation.contextVersion,
        },
      },
      { key, signal },
    );
    const result = await waitJob(accepted.jobId, signal);
    if (!result || result.kind !== 'qa' || !result.message.guidance)
      throw new ApiError('答疑结果暂不可用');
    return [
      ...result.message.guidance.steps,
      ...result.message.guidance.hints,
      result.message.guidance.method,
    ].join('\n');
  },
  async schools(major: string, score: number): Promise<School[]> {
    const result = await execute('op019', {
      query: { major, score, year: new Date().getFullYear() + 1 },
    });
    return result.items.map((s) => ({
      id: s.id,
      name: s.schoolName,
      region: s.region,
      major: s.major,
      difficulty: { easy: '保底', medium: '稳妥', hard: '冲刺' }[s.difficulty],
      line: s.scoreLine ?? 0,
      enrollment: s.enrollment ?? 0,
      ratio: s.admissionRatio?.toString() || '暂无资料',
      scoreRange: '请参考历史指标',
      risk: '需要结合本人评估',
      source: s.sources.map((v) => v.publisher).join('、'),
    }));
  },
  async notices(_category: string): Promise<Notice[]> {
    const result = await execute('op075', { query: { year: new Date().getFullYear() + 1 } });
    return result.items.map((n) => ({
      id: n.id,
      category: n.category,
      title: n.title,
      date: n.publishedAt.slice(0, 10),
      source: n.sources.map((v) => v.publisher).join('、'),
      content: n.content,
      important: n.category === 'policy',
    }));
  },
  async questions(_userId: string): Promise<never> {
    throw new ApiError('请在练习页创建练习会话后获取题目。');
  },
  async plan(_userId: string) {
    return execute('op004', {});
  },
  async dashboard(_userId: string) {
    const to = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Shanghai' });
    const start = new Date();
    start.setDate(start.getDate() - 6);
    return execute('op072', {
      query: {
        from: start.toLocaleDateString('en-CA', { timeZone: 'Asia/Shanghai' }),
        to,
        timezone: 'Asia/Shanghai',
      },
    });
  },
  async subjectTree(
    subject: 'politics' | 'english' | 'math',
    examType: string,
    year: number,
    signal?: AbortSignal,
  ): Promise<KnowledgeTree> {
    return execute('op025', { query: { subject, examType, year } }, { signal });
  },
  async masteryEstimates(subjectId: string, signal?: AbortSignal): Promise<MasteryEstimates> {
    return execute('op139', { query: { subjectId } }, { signal });
  },
  async recommendations(
    subjectId: string,
    signal?: AbortSignal,
  ): Promise<KnowledgeRecommendations> {
    return execute('op140', { query: { subjectId } }, { signal });
  },
  async trainingSequence(
    subjectId: string | undefined,
    page: number,
    pageSize: number,
    asOf?: string,
    signal?: AbortSignal,
  ): Promise<TrainingSequencePage> {
    return execute(
      'op141',
      {
        query: {
          ...(subjectId ? { subjectId } : {}),
          page,
          pageSize,
          ...(asOf ? { asOf } : {}),
        },
      },
      { signal },
    );
  },
};

function authUser(value: unknown): User {
  if (!isRecord(value) || typeof value.id !== 'string' || typeof value.displayName !== 'string')
    throw new ApiError('登录响应缺少账号信息', 'INVALID_RESPONSE');
  if (!['STUDENT', 'TEACHER', 'ADMIN'].includes(String(value.activeRole)) || !Array.isArray(value.roles) || !Array.isArray(value.permissions)
      || !value.roles.every(v => typeof v === 'string') || !value.permissions.every(v => typeof v === 'string'))
    throw new ApiError('登录响应缺少角色权限信息', 'INVALID_RESPONSE');
  return { id: value.id, nickname: value.displayName, email: typeof value.email === 'string' ? value.email : undefined, activeRole: value.activeRole as User['activeRole'], roles: value.roles, permissions: value.permissions };
}

async function identity(path: string, body: object): Promise<User> {
  const user = authUser(await request(path, { method: 'POST', body }));
  clearCsrf();
  return user;
}
