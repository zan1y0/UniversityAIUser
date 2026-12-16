import { describe, expect, it } from 'vitest';
import { programDiscipline } from '../../src/domain/majors';

describe('报考专业的课程分类', () => {
  it('根据专业本身分类，学院名称不能改变专业归属', () => {
    expect(
      programDiscipline({ major: '人工智能', programName: '085410 人工智能 · 计算机学院' }),
    ).toBe('计算机');
    expect(programDiscipline({ major: '临床医学', programName: '临床医学' })).toBe('医学');
    expect(
      programDiscipline({ major: '材料与化工', programName: '材料与化工 · 人工智能学院' }),
    ).toBe('其他');
    expect(programDiscipline({ major: '外国语言文学', programName: '外国语言文学' })).toBe('其他');
  });
});
