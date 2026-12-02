/**
 * 专业课支持的学科门类。
 * 演示数据用中文键（src/data/demo.ts 的 professionalCourses），
 * 真实接口要用小驼峰枚举（op031 的 discipline）。
 */
export interface MajorOption {
  key: string;
  api: 'computer' | 'education' | 'economicsManagement' | 'medicine';
  label: string;
}

export const majors: MajorOption[] = [
  { key: '计算机', api: 'computer', label: '计算机' },
  { key: '教育学', api: 'education', label: '教育学' },
  { key: '经管', api: 'economicsManagement', label: '经管' },
  { key: '医学', api: 'medicine', label: '医学' },
];

export function apiDiscipline(key: string): MajorOption['api'] {
  return majors.find((major) => major.key === key)?.api ?? 'computer';
}

export function majorLabel(key: string): string {
  return majors.find((major) => major.key === key)?.label ?? key;
}