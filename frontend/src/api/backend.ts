/**
 * 文件说明：面向页面的后端业务适配层，调用契约接口并将返回数据转换为页面使用的结构。
 */
import { execute, waitJob } from './contract';
import { clearCsrf, ApiError, isRecord, request } from './client';
import type {
  ComparisonInput,
  ProgramComparison,
  ProgramRecommendations,
  RecommendationInput,
  SchoolOptions,
} from './generated';
import type { User, School, Notice } from '../domain/types';

export const backend = {
  /**
   * 处理助手文字、语音或附件交互，提交到对应后端操作并取得助手响应。
   *
   * @param text 待展示、解析、发送或朗读的文本
   * @param contextId 当前流程的 contextId 输入，类型为 string
   * @param signal 用于取消请求或异步等待的 AbortSignal
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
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
  /**
   * 提交账号登录请求，并在成功后保存当前用户和页面会话状态。
   *
   * @param email 账号或新邮箱地址
   * @param password 待提交口令，不应记录日志
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async login(email: string, password: string): Promise<User> {
    return identity('/auth/login', { email, password });
  },
  /**
   * 提交邮箱注册信息，使用后端返回身份初始化当前登录状态。
   *
   * @param email 账号或新邮箱地址
   * @param password 待提交口令，不应记录日志
   * @param displayName 当前流程的 displayName 输入，类型为 string
   * @param code 业务错误码、验证码或班级码，按当前操作使用
   * @param confirmPassword 当前流程的 confirmPassword 输入，类型为 string
   * @param acceptedTerms 当前流程的 acceptedTerms 输入，类型为 boolean
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async register(email: string, password: string, displayName: string, code: string,
    confirmPassword: string, acceptedTerms: boolean): Promise<User> {
    return identity('/auth/register', { email, password, displayName, code, confirmPassword, acceptedTerms });
  },
  /**
   * 切换到用户已经拥有的工作空间角色，更新身份及对应首页。
   *
   * @param workspace 当前流程的 workspace 输入，类型为 string
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async switchWorkspace(workspace: string): Promise<User> {
    return identity('/auth/workspace', { workspace });
  },
  /**
   * 调用退出接口并清理本地身份、CSRF 和相关页面状态。
   */
  async logout() {
    await request('/auth/logout', { method: 'POST' });
    clearCsrf();
  },
  /**
   * 查询当前登录身份，取得当前角色、可选角色及有效权限。
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async currentUser(): Promise<User> {
    return authUser(await request('/auth/me'));
  },
  /**
   * 发送聊天或助手交互请求，按实际接口处理返回内容。
   *
   * @param text 待展示、解析、发送或朗读的文本
   * @param _context 当前流程的 _context 输入，类型为 string
   * @param signal 用于取消请求或异步等待的 AbortSignal
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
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
  /**
   * 按筛选条件查询院校专业分页结果。
   *
   * @param major 当前流程的 major 输入，类型为 string
   * @param score 老师提交的作业评分
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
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
  /**
   * 取得可选年份、地区及专业等择校表单条件。
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async schoolOptions(): Promise<SchoolOptions> {
    return execute('schoolOptions', { query: {} });
  },
  /**
   * 提交个人报考条件，取得有数据证据的择校推荐结果。
   *
   * @param input 已收集的页面输入或待校验请求
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async recommendSchools(input: RecommendationInput): Promise<ProgramRecommendations> {
    return execute('op020', { body: input });
  },
  /**
   * 提交已选专业标识，取得指标对比和来源证据。
   *
   * @param input 已收集的页面输入或待校验请求
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async compareSchools(input: ComparisonInput): Promise<ProgramComparison> {
    return execute('op022', { body: input });
  },
  /**
   * 读取当前用户可见的通知列表或公开政策通知。
   *
   * @param _category 当前流程的 _category 输入，类型为 string
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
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
  /**
   * 读取符合当前科目和筛选条件的题目。
   *
   * @param _userId 当前流程的 _userId 输入，类型为 string
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async questions(_userId: string): Promise<never> {
    throw new ApiError('请在练习页创建练习会话后获取题目。');
  },
  /**
   * 读取当前用户学习计划及任务信息。
   *
   * @param _userId 当前流程的 _userId 输入，类型为 string
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
  async plan(_userId: string) {
    return execute('op004', {});
  },
  /**
   * 读取当前用户学习概览数据。
   *
   * @param _userId 当前流程的 _userId 输入，类型为 string
   * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
   */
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
};

/**
 * 把后端认证响应转换为页面使用的 User，校验必要字段。
 *
 * @param value 待校验、转换或保存的当前值
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
function authUser(value: unknown): User {
  if (!isRecord(value) || typeof value.id !== 'string' || typeof value.displayName !== 'string')
    throw new ApiError('登录响应缺少账号信息', 'INVALID_RESPONSE');
  if (!['STUDENT', 'TEACHER', 'ADMIN'].includes(String(value.activeRole)) || !Array.isArray(value.roles) || !Array.isArray(value.permissions)
      || !value.roles.every(v => typeof v === 'string') || !value.permissions.every(v => typeof v === 'string'))
    throw new ApiError('登录响应缺少角色权限信息', 'INVALID_RESPONSE');
  return { id: value.id, nickname: value.displayName, email: typeof value.email === 'string' ? value.email : undefined, activeRole: value.activeRole as User['activeRole'], roles: value.roles, permissions: value.permissions };
}

/**
 * 校验并提取统一响应中的账号身份字段。
 *
 * @param path 待请求或判断的接口、页面路径
 * @param body 待提交的请求正文
 * @returns 异步操作结果；失败时由调用方展示错误或继续抛出
 */
async function identity(path: string, body: object): Promise<User> {
  const user = authUser(await request(path, { method: 'POST', body }));
  clearCsrf();
  return user;
}
