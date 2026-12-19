import { execute } from './contract';
import { ApiError } from './errors';
import type { TeachingBatchInput, TeachingClassTaskInput, TeachingTaskInput } from './generated';

export const teaching = {
  students: () => execute('op087', {}),
  summary: (id: string) => execute('op088', { path: { id } }),
  teacherTasks: () => execute('op089', {}),
  create: (body: TeachingTaskInput) => execute('op090', { body }),
  cancel: (id: string, version: number) => execute('op091', { path: { id }, body: { version } }),
  teachers: () => execute('op092', {}),
  connect: (id: string) => execute('op093', { path: { id } }),
  disconnect: (id: string) => execute('op094', { path: { id } }),
  studentTasks: () => execute('op095', {}),
  async studentTask(id: string) {
    try {
      return await execute('teachingTaskDetail', { path: { id } });
    } catch (failure) {
      if (!(failure instanceof ApiError) || failure.status !== 404) throw failure;
      // 兼容尚未重启的旧后端。只读取登录学生本人有权访问的任务列表。
      const { items } = await execute('op095', {});
      const task = items.find((item) => item.id === id);
      if (!task) throw failure;
      return task;
    }
  },
  complete: (id: string, version: number) => execute('op096', { path: { id }, body: { version } }),
  teacherClasses: () => execute('op101', {}),
  createClass: (name: string, code: string) => execute('op102', { body: { name, code } }),
  studentClasses: () => execute('op103', {}),
  joinClass: (code: string) => execute('op104', { body: { code } }),
  submit: (id: string, version: number, content: string) =>
    execute('op105', { path: { id }, body: { version, content } }),
  grade: (id: string, version: number, score: number, feedback: string) =>
    execute('op106', { path: { id }, body: { version, score, feedback } }),
  leaveClass: (id: string) => execute('op107', { path: { id } }),
  publishToClass: (id: string, body: TeachingClassTaskInput) =>
    execute('op108', { path: { id }, body }),
  roster: (id: string) => execute('op109', { path: { id } }),
  publish: (body: TeachingBatchInput) => execute('op110', { body }),
  submitAttachment: (id: string, version: number, content: string, input: File | { fileId: string }) => {
    const body = new FormData();
    body.set('version', String(version));
    body.set('content', content);
    if (input instanceof File) body.set('file', input);
    else body.set('fileId', input.fileId);
    return execute('op111', { path: { id }, body });
  },
};
