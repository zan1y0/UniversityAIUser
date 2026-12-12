import { execute } from './contract';

/**
 * 学习数据与知识追踪的读取封装。
 * 掌握度接口默认按当前登录身份估算；教师端传入 studentId 时，后端校验有效指导关系后代查该学生。
 */
export const analytics = {
  mastery: (subjectId: string, studentId?: string) =>
    execute('op139', { query: studentId ? { subjectId, studentId } : { subjectId } }),

  /**
   * 教师端没有学生端的科目选择器，用数学知识树取得科目 ID（与练习页同一套数据）。
   */
  async mathSubjectId(year: number): Promise<string> {
    const tree = await execute('op025', { query: { subject: 'math', examType: 'math1', year } });
    return tree.subjectId;
  },
};
