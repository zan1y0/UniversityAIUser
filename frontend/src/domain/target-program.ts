import { isRecord } from '../api/client';
import type { Program } from '../api/generated';
import type { MajorChoice } from './types';
import { programDiscipline } from './majors';

export type TargetProgram = Pick<Program, 'id' | 'schoolName' | 'programName' | 'major' | 'year'>;

/** 搜索摘要不能充当目标专业；只接受业务详情中的完整身份与年份。 */
export function readTargetProgram(value: unknown): TargetProgram | null {
  if (
    !isRecord(value) ||
    typeof value.id !== 'string' ||
    !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value.id) ||
    typeof value.schoolName !== 'string' ||
    !value.schoolName.trim() ||
    typeof value.programName !== 'string' ||
    !value.programName.trim() ||
    typeof value.major !== 'string' ||
    !value.major.trim() ||
    typeof value.year !== 'number' ||
    !Number.isInteger(value.year) ||
    value.year < 2000 ||
    value.year > 2100
  )
    return null;
  return {
    id: value.id,
    schoolName: value.schoolName,
    programName: value.programName,
    major: value.major,
    year: value.year,
  };
}

export function targetProgramChoice(program: TargetProgram): MajorChoice {
  return {
    programId: program.id,
    schoolName: program.schoolName,
    label: program.programName,
    programName: program.programName,
    discipline: programDiscipline(program),
    year: program.year,
  };
}
