/**
 * 学生名册的副标题：真实库里历史账号的 login_name 存的是 `email:<用户ID>`，
 * 直接渲染会让老师在班级名册里看到一串 UUID。这里统一收敛：
 * 形如 `email:<id>` 的历史格式不展示，其余（学号等）原样展示。
 */
export function studentSubLabel(loginName?: string | null): string {
  if (!loginName) return '';
  return loginName.startsWith('email:') ? '' : loginName;
}
