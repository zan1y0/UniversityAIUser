/**
 * 专业类别映射从后端共享大纲同步，学校和招生年份不参与分类。
 */
import categories from '../data/professional-categories.json';

export interface MajorOption {
  key: string;
  api: 'computer' | 'education' | 'economicsManagement' | 'medicine' | 'engineering';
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
  const code = program.majorCode || program.programName.match(/^\s*(\d{6})\b/)?.[1];
  const byCode =
    code &&
    categories.categories.find((category) =>
      category.codePrefixes.some((prefix) => code.startsWith(prefix)),
    );
  if (byCode) return byCode.label;
  const text = (program.major || program.programName.split('·')[0] || '').toLocaleLowerCase();
  const byName = categories.categories.find((category) =>
    category.keywords.some((keyword) => text.includes(keyword.toLocaleLowerCase())),
  );
  if (byName) return byName.label;
  return '其他';
}
