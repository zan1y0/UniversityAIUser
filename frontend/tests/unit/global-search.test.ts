import { describe, expect, it } from 'vitest';
import { searchResultRoute, searchReturnPath } from '../../src/domain/search-routes';
import { schemaIssues, schemas } from '../../src/api/schema';

describe('全局搜索业务标识与响应边界', () => {
  it('五种业务使用固定路由，专业绑定学校，忽略任意目标 URL', () => {
    for (const [bizType, name] of [['QUESTION', 'question-detail'], ['COURSE', 'course-detail'], ['ARTICLE', 'article-detail'], ['SCHOOL', 'school-detail'], ['MAJOR', 'major-detail']] as const) {
      expect(searchResultRoute({ bizType, bizId: 'id', parentId: 'school', sourceTable: 'subjects', url: 'https://evil.test' } as Parameters<typeof searchResultRoute>[0], '/search?q=人工智能')).toMatchObject({ name });
    }
    expect(() => searchResultRoute({ bizType: 'COURSE', bizId: 'id', parentId: null, sourceTable: 'users' } as unknown as Parameters<typeof searchResultRoute>[0], '/search')).toThrow();
    expect(() => searchResultRoute({ bizType: 'MAJOR', bizId: 'id', parentId: null, sourceTable: 'programs' }, '/search')).toThrow();
    expect(searchReturnPath('https://evil.test')).toBe('/search');
    expect(searchReturnPath('//evil.test')).toBe('/search');
    expect(searchReturnPath('/search?q=人工智能&type=COURSE')).toBe('/search?q=人工智能&type=COURSE');
  });
  it('高亮必须是字符串数组，错误结构不进入展示', () => {
    const item = { id: 'x', bizType: 'QUESTION', bizId: 'q', parentId: null, sourceTable: 'questions', title: '题目', summary: '摘要', tags: [], highlight: { title: ['<mark>关键词</mark>'] } };
    expect(schemaIssues(schemas.SearchItemDTO!, item)).toEqual([]);
    expect(schemaIssues(schemas.SearchItemDTO!, { ...item, highlight: { title: 'invalid' } }).length).toBeGreaterThan(0);
  });
});
