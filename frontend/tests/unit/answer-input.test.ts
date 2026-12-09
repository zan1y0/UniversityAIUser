import { describe, expect, it } from 'vitest';
import { KIND_LABEL, answerOf, isChoice, textOf } from '../../src/domain/answer-input';

describe('answer-input', () => {
  it('选择题未选时不生成答案', () => {
    expect(answerOf('singleChoice', [], '').answer).toBeUndefined();
    expect(answerOf('multipleChoice', [], '').warning).toBe('请先选择选项');
  });

  it('单选题取第一个选项', () => {
    expect(answerOf('singleChoice', ['A'], '')).toEqual({
      answer: { kind: 'singleChoice', optionId: 'A' },
    });
  });

  it('多选题保留全部选项', () => {
    const built = answerOf('multipleChoice', ['A', 'C'], '');
    expect(built.answer).toEqual({ kind: 'multipleChoice', optionIds: ['A', 'C'] });
  });

  it('主观题去空格后提交文本', () => {
    expect(answerOf('text', [], '  解答  ').answer).toEqual({ kind: 'text', content: '解答' });
    expect(answerOf('text', [], '   ').warning).toBe('请先写出你的解答');
  });

  it('填空题只接受定点小数', () => {
    expect(answerOf('numeric', [], ' -12.5 ').answer).toEqual({ kind: 'numeric', value: '-12.5' });
    expect(answerOf('numeric', [], '1e5').warning).toContain('定点小数');
    expect(answerOf('numeric', [], '1.2345678').warning).toContain('定点小数');
  });

  it('题型标签与选择题判定', () => {
    expect(KIND_LABEL.text).toBe('主观题');
    expect(isChoice('singleChoice')).toBe(true);
    expect(isChoice('multipleChoice')).toBe(true);
    expect(isChoice('text')).toBe(false);
  });

  it('回显文本覆盖四种题型', () => {
    expect(textOf({ kind: 'text', content: '答' })).toBe('答');
    expect(textOf({ kind: 'numeric', value: '3.5' })).toBe('3.5');
    expect(textOf({ kind: 'singleChoice', optionId: 'B' })).toBe('B');
    expect(textOf({ kind: 'multipleChoice', optionIds: ['A', 'B'] })).toBe('A、B');
  });
});
