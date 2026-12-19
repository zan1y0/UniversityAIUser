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
//真正发送请求的地方，把关键词、分类、每页数量和游标，发送到后端的 /api/v1/global-search 接口
export const globalSearchApi = {
  async search(
    keyword: string,
    types: BizType[],
    cursor: string | null,
    signal: AbortSignal,
  ): Promise<SearchPage> {
    return (await execute(//execute() 根据接口契约找到地址，再通过client.ts 的 fetch() 发送 HTTP 请求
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
