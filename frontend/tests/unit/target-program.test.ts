import { describe, expect, it } from 'vitest';
import { readTargetProgram, targetProgramChoice } from '../../src/domain/target-program';

const program = {
  id: '00000002-1111-4111-8111-111111111111',
  schoolName: '上海交通大学',
  programName: '081200 计算机科学与技术 · 计算机学院',
  major: '计算机科学与技术',
  year: 2026,
};

describe('搜索详情的目标报考专业', () => {
  it('院校、专业、年份与数据库标识一并保留', () => {
    expect(readTargetProgram(program)).toEqual(program);
    expect(targetProgramChoice(program)).toMatchObject({
      programId: program.id,
      schoolName: program.schoolName,
      programName: program.programName,
      year: 2026,
      discipline: '计算机',
    });
    expect(
      targetProgramChoice({
        ...program,
        id: '00000003-1111-4111-8111-111111111111',
        schoolName: '另一大学',
      }).programId,
    ).not.toBe(program.id);
  });
  it('只有搜索摘要或不完整资料时不能设为目标', () => {
    for (const value of [
      null,
      { title: program.programName },
      { ...program, id: 'MAJOR:programs:summary' },
      { ...program, year: '2026' },
      { ...program, year: 0 },
      { ...program, schoolName: '' },
    ]) {
      expect(readTargetProgram(value)).toBeNull();
    }
  });
});
