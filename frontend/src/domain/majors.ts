/**
 * 专业类别映射从后端共享大纲同步，学校和招生年份不参与分类。
 */
import categories from '../data/professional-categories.json';
import type { Subject } from '../api/generated';

export interface MajorOption {
  key: string;
  api: Subject['discipline'];
  label: string;
}

export const majors: MajorOption[] = categories.categories.map((category) => ({
  key: category.label,
  api: category.key as MajorOption['api'],
  label: category.label,
}));

export function apiDiscipline(key: string): MajorOption['api'] | null {
  return majors.find((major) => major.key === key)?.api ?? null;
}

export function majorLabel(key: string): string {
  return majors.find((major) => major.key === key)?.label ?? key;
}

/** 只按专业本身识别课程分类，学院名称和上一次选择不能决定专业归属。 */
export function programDiscipline(program: {
  major: string;
  programName: string;
  majorCode?: string;
}): string {
  const code = codeOf(program.majorCode || '') || codeOf(program.programName);
  const text = (program.major || program.programName.split('·')[0] || '').trim().toLocaleLowerCase();
  const rules = categories.majorNameRules as Array<{
    keyword: string;
    category: string;
    codes?: string[] | null;
  }>;
  const rule = rules.find(
    (item) =>
      text.includes(item.keyword.toLocaleLowerCase()) &&
      (!item.codes || (!!code && item.codes.some((prefix) => code.startsWith(prefix)))),
  );
  if (rule) return categories.categories.find((category) => category.key === rule.category)?.label ?? '其他';
  let byCode = null as (typeof categories.categories)[number] | null;
  let longest = 0;
  if (code) {
    for (const category of categories.categories)
      for (const prefix of category.codePrefixes)
        if (code.startsWith(prefix) && prefix.length > longest) {
          byCode = category;
          longest = prefix.length;
        }
  }
  if (byCode) return byCode.label;
  const byName = categories.categories.find((category) =>
    category.keywords.some((keyword) => text.includes(keyword.toLocaleLowerCase())),
  );
  if (byName) return byName.label;
  return '其他';
}

function codeOf(value: string): string {
  return value.match(/^\s*(\d{2,6}(?:[A-Za-z]\d)?)/)?.[1]?.toUpperCase() ?? '';
}
