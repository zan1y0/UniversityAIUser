/**
 * 文件说明：教学接口封装，统一调用班级、指导关系、教学任务、作业及批改操作。
 */
import { execute } from './contract';
import type { TeachingBatchInput, TeachingClassTaskInput, TeachingTaskInput } from './generated';

export const teaching = {
  /**
   * 查询指导学生；调用 GET /api/v1/teacher/students，请求及响应由契约执行层校验。
   */
  students: () => execute('op087', {}),
  /**
   * 读取授权学习概况；调用 GET /api/v1/teacher/students/{id}/summary，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   */
  summary: (id: string) => execute('op088', { path: { id } }),
  /**
   * 老师查询教学任务；调用 GET /api/v1/teacher/tasks，请求及响应由契约执行层校验。
   */
  teacherTasks: () => execute('op089', {}),
  /**
   * 老师布置教学任务；调用 POST /api/v1/teacher/tasks，请求及响应由契约执行层校验。
   *
   * @param body 待提交的请求正文
   */
  create: (body: TeachingTaskInput) => execute('op090', { body }),
  /**
   * 老师取消自己的任务；调用 PATCH /api/v1/teacher/tasks/{id}/cancel，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   * @param version 请求期望的资源版本，用于并发更新检查
   */
  cancel: (id: string, version: number) => execute('op091', { path: { id }, body: { version } }),
  /**
   * 学生查询指导老师；调用 GET /api/v1/teaching/teachers，请求及响应由契约执行层校验。
   */
  teachers: () => execute('op092', {}),
  /**
   * 学生授权指导关系；调用 POST /api/v1/teaching/teachers/{id}，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   */
  connect: (id: string) => execute('op093', { path: { id } }),
  /**
   * 学生撤销指导关系；调用 DELETE /api/v1/teaching/teachers/{id}，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   */
  disconnect: (id: string) => execute('op094', { path: { id } }),
  /**
   * 学生查询自己的任务；调用 GET /api/v1/teaching/tasks，请求及响应由契约执行层校验。
   */
  studentTasks: () => execute('op095', {}),
  /**
   * 学生完成自己的任务；调用 PATCH /api/v1/teaching/tasks/{id}/complete，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   * @param version 请求期望的资源版本，用于并发更新检查
   */
  complete: (id: string, version: number) => execute('op096', { path: { id }, body: { version } }),
  /**
   * 查询自己的班级；调用 GET /api/v1/teacher/classes，请求及响应由契约执行层校验。
   */
  teacherClasses: () => execute('op101', {}),
  /**
   * 创建班级；调用 POST /api/v1/teacher/classes，请求及响应由契约执行层校验。
   *
   * @param name 字段或显示名称
   * @param code 业务错误码、验证码或班级码，按当前操作使用
   */
  createClass: (name: string, code: string) => execute('op102', { body: { name, code } }),
  /**
   * 查询已加入班级；调用 GET /api/v1/teaching/classes，请求及响应由契约执行层校验。
   */
  studentClasses: () => execute('op103', {}),
  /**
   * 按班级编号加入；调用 POST /api/v1/teaching/classes/join，请求及响应由契约执行层校验。
   *
   * @param code 业务错误码、验证码或班级码，按当前操作使用
   */
  joinClass: (code: string) => execute('op104', { body: { code } }),
  /**
   * 提交文本作业；调用 POST /api/v1/teaching/tasks/{id}/submission，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   * @param version 请求期望的资源版本，用于并发更新检查
   * @param content 作业、聊天或通知正文
   */
  submit: (id: string, version: number, content: string) =>
    execute('op105', { path: { id }, body: { version, content } }),
  /**
   * 批改作业并给分；调用 PATCH /api/v1/teacher/tasks/{id}/grade，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   * @param version 请求期望的资源版本，用于并发更新检查
   * @param score 老师提交的作业评分
   * @param feedback 老师提交的评语
   */
  grade: (id: string, version: number, score: number, feedback: string) =>
    execute('op106', { path: { id }, body: { version, score, feedback } }),
  /**
   * 退出班级；调用 DELETE /api/v1/teaching/classes/{id}，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   */
  leaveClass: (id: string) => execute('op107', { path: { id } }),
  /**
   * 向班级成员布置任务；调用 POST /api/v1/teacher/classes/{id}/tasks，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   * @param body 待提交的请求正文
   */
  publishToClass: (id: string, body: TeachingClassTaskInput) =>
    execute('op108', { path: { id }, body }),
  /**
   * 查看本人班级成员；调用 GET /api/v1/teacher/classes/{id}/students，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   */
  roster: (id: string) => execute('op109', { path: { id } }),
  /**
   * 向多个班级及选定学生发布同一教学任务；调用 POST /api/v1/teacher/tasks/publish，请求及响应由契约执行层校验。
   *
   * @param body 待提交的请求正文
   */
  publish: (body: TeachingBatchInput) => execute('op110', { body }),
  /**
   * 提交带附件的作业；调用 POST /api/v1/teaching/tasks/{id}/submission/attachment，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   * @param version 请求期望的资源版本，用于并发更新检查
   * @param content 作业、聊天或通知正文
   * @param file 用户选择或需要下载的文件
   * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
   */
  submitAttachment: (id: string, version: number, content: string, file: File) => {
    const body = new FormData();
    body.set('version', String(version));
    body.set('content', content);
    body.set('file', file);
    return execute('op111', { path: { id }, body });
  },
  /**
   * 下载所布置任务的作业附件；调用 GET /api/v1/teacher/tasks/{id}/submission/attachment，请求及响应由契约执行层校验。
   *
   * @param id 当前操作定位的资源标识
   * @param teacher 是否按教师身份访问作业附件
   */
  downloadAttachment: (id: string, teacher: boolean) =>
    teacher ? execute('op113', { path: { id } }) : execute('op112', { path: { id } }),
};
