import { describe, expect, it } from 'vitest';
import { apiDiscipline, programDiscipline } from '../../src/domain/majors';

describe('报考专业的课程分类', () => {
  it('人工智能、软件工程和计算机科学属于同一共享类别', () => {
    for (const major of ['人工智能', '软件工程', '计算机科学与技术', '计算机技术'])
      expect(programDiscipline({ major, programName: major })).toBe('计算机');
    expect(
      programDiscipline({ major: '智能方向', programName: '085410 智能方向 · 其他学院' }),
    ).toBe('计算机');
    expect(programDiscipline({ major: '金融学', programName: '金融学' })).toBe('金融');
    expect(programDiscipline({ major: '教育学', programName: '教育学' })).toBe('教育学（学硕）');
  });
  it('根据专业本身分类，学院名称不能改变专业归属', () => {
    expect(
      programDiscipline({ major: '人工智能', programName: '085410 人工智能 · 计算机学院' }),
    ).toBe('计算机');
    expect(programDiscipline({ major: '临床医学', programName: '临床医学' })).toBe('临床医学');
    expect(
      programDiscipline({ major: '材料与化工', programName: '材料与化工 · 人工智能学院' }),
    ).toBe('材料与化工');
    expect(programDiscipline({ major: '外国语言文学', programName: '外国语言文学' })).toBe('外国语言文学');
    expect(programDiscipline({ major: '临床医学', programName: '100201 临床医学 · 医学院' })).toBe('临床医学');
    expect(programDiscipline({ major: '学科教学', programName: '045101 学科教学 · 教育学院' })).toBe('教育硕士');
    expect(programDiscipline({ major: '人工智能', programName: '089901 人工智能 · 交叉学院' })).toBe('计算机');
    expect(programDiscipline({ major: '数据科学', programName: '0259S1 数据科学 · 统计学院' })).toBe('计算机');
    expect(programDiscipline({ major: '智能无人系统', programName: '089902 智能无人系统 · 交叉学院' })).toBe('航空航天与国防工程');
    expect(apiDiscipline('其他')).toBeNull();
  });
});
