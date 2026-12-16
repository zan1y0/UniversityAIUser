import type { RouteLocationRaw } from 'vue-router';
import type { SearchItem } from '../api/global-search';

/** 仅接收业务标识，不接收索引中的任意 URL。 */
export function searchResultRoute(
  item: Pick<SearchItem, 'bizType' | 'bizId' | 'parentId' | 'sourceTable'>,
  returnTo: string,
): RouteLocationRaw {
  const query = { returnTo };
  switch (item.bizType) {
    case 'QUESTION':
      return { name: 'question-detail', params: { id: item.bizId }, query };
    case 'ARTICLE':
      return { name: 'article-detail', params: { id: item.bizId }, query };
    case 'SCHOOL':
      return { name: 'school-detail', params: { id: item.bizId }, query };
    case 'MAJOR':
      if (!item.parentId) throw new Error('专业结果缺少学校标识');
      return { name: 'major-detail', params: { schoolId: item.parentId, id: item.bizId }, query };
    case 'COURSE':
      if (!['subjects', 'knowledge_trees'].includes(item.sourceTable))
        throw new Error('课程来源非法');
      return { name: 'course-detail', params: { source: item.sourceTable, id: item.bizId }, query };
  }
}
export function searchReturnPath(value: unknown): string {
  return typeof value === 'string' && (value === '/search' || value.startsWith('/search?'))
    ? value
    : '/search';
}
