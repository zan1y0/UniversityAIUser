import { execute } from './contract';
import { request } from './client';
import type { SearchItemDTO } from './generated';

export type BizType = SearchItemDTO['bizType'];
export type SearchItem = Omit<SearchItemDTO, 'highlight'> & {
  highlight: Partial<Record<'title' | 'summary' | 'content', string[]>>;
};
export interface SearchPage {
  items: SearchItem[];
  total: number;
  hasMore: boolean;
  nextCursor: string | null;
}
export interface ResourceDetail {
  bizType: BizType;
  bizId: string;
  parentId: string | null;
  data: Record<string, unknown>;
}
export const globalSearchApi = {
  async search(
    keyword: string,
    types: BizType[],
    cursor: string | null,
    signal: AbortSignal,
  ): Promise<SearchPage> {
    return (await execute(
      'globalSearch',
      { body: { keyword, types, pageSize: 20, cursor } },
      { signal },
    )) as SearchPage;
  },
  async close(keyword: string, types: BizType[], cursor: string) {
    return execute('globalSearchClose', { body: { keyword, types, pageSize: 20, cursor } });
  },
  async detail(
    type: BizType,
    id: string,
    source: string,
    parent: string,
    signal: AbortSignal,
  ): Promise<ResourceDetail> {
    const key = encodeURIComponent(id);
    let path: string;
    switch (type) {
      case 'QUESTION':
        path = `/practice/questions/${key}`;
        break;
      case 'ARTICLE':
        path = `/news/notices/${key}`;
        break;
      case 'SCHOOL':
        path = `/schools/${key}`;
        break;
      case 'MAJOR':
        path = `/schools/programs/${key}?parentId=${encodeURIComponent(parent)}`;
        break;
      case 'COURSE':
        if (!['subjects', 'knowledge_trees'].includes(source)) throw new Error('课程来源无效');
        path = `/catalog/courses/${source}/${key}`;
        break;
      default:
        throw new Error('不支持的业务类型');
    }
    return (await request(path, { signal })) as ResourceDetail;
  },
};
