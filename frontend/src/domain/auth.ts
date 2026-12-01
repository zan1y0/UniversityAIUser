/**
 * 文件说明：当前角色的前端访问规则，决定工作空间首页和路由可访问性。
 */
import type { User } from './types';

/**
 * 根据当前工作空间角色返回对应首页路径。
 *
 * @param user 当前登录用户身份
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function roleHome(user: User): string {
  if (user.activeRole === 'ADMIN') return '/admin';
  return user.activeRole === 'TEACHER' ? '/teacher' : '/dashboard';
}

/**
 * 判断当前角色能否访问指定页面路径，供前端导航守卫使用。
 *
 * @param user 当前登录用户身份
 * @param path 待请求或判断的接口、页面路径
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function allowedRolePath(user: User, path: string): boolean {
  if (['/login', '/activate', '/forbidden'].includes(path)) return true;
  if (path === '/account') return Boolean(user.activeRole);
  if (path === '/admin' || path.startsWith('/admin/')) return user.activeRole === 'ADMIN';
  if (user.activeRole === 'ADMIN') return false;
  if (path === '/messages') return ['STUDENT', 'TEACHER'].includes(user.activeRole || '');
  if (user.activeRole === 'TEACHER') return path === '/teacher';
  return path !== '/teacher';
}
