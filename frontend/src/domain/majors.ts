/**
 * 专业课支持的学科门类。
 * 专业课目录用中文键（见 src/data/professional-catalog.ts），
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

/** 只按专业本身识别课程分类，学院名称和上一次选择不能决定专业归属。 */
export function programDiscipline(program: { major: string; programName: string }): string {
  const text = program.major || program.programName.split('·')[0] || '';
  if (/医学|临床|护理|药学|口腔|中医|公共卫生/.test(text)) return '医学';
  if (/教育|心理/.test(text)) return '教育学';
  if (/经济|管理|金融|会计|工商|审计|统计|国际商务/.test(text)) return '经管';
  if (/计算机|软件|电子信息|人工智能|网络空间|数据科学/.test(text)) return '计算机';
  return '其他';
}
