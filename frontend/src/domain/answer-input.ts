import type { Answer, Question } from '../api/generated';

export type QuestionKind = Question['kind'];

export const KIND_LABEL: Record<QuestionKind, string> = {
  singleChoice: '单选',
  multipleChoice: '多选',
  text: '主观题',
  numeric: '填空',
};

export function isChoice(kind: QuestionKind): boolean {
  return kind === 'singleChoice' || kind === 'multipleChoice';
}

export function isLongText(kind: QuestionKind): boolean {
  return kind === 'text';
}

const NUMERIC = /^-?[0-9]{1,10}(\.[0-9]{1,6})?$/;

export function answerOf(
  kind: QuestionKind,
  picked: string[],
  text: string,
): { answer?: Answer; warning?: string } {
  if (isChoice(kind)) {
    if (!picked.length) return { warning: '请先选择选项' };
    return {
      answer:
        kind === 'multipleChoice'
          ? { kind: 'multipleChoice', optionIds: [...picked] }
          : { kind: 'singleChoice', optionId: picked[0]! },
    };
  }
  const trimmed = text.trim();
  if (!trimmed) return { warning: kind === 'numeric' ? '请先填写答案' : '请先写出你的解答' };
  if (kind === 'numeric') {
    if (!NUMERIC.test(trimmed)) return { warning: '数值答案请填写定点小数，最多 6 位小数' };
    return { answer: { kind: 'numeric', value: trimmed } };
  }
  return { answer: { kind: 'text', content: trimmed } };
}

export function textOf(answer: Answer | null | undefined): string {
  if (!answer) return '';
  if (answer.kind === 'text') return answer.content;
  if (answer.kind === 'numeric') return answer.value;
  if (answer.kind === 'singleChoice') return answer.optionId;
  return answer.optionIds.join('、');
}
