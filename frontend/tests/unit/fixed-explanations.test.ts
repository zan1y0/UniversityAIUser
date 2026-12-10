import { describe, expect, it } from 'vitest';
import { fixedExplanation, FIXED_MODEL_VERSION } from '../../src/data/fixed-explanations';

describe('未接入模型时的本地固定讲解', () => {
  it('已整理的章节返回结构化讲解，且标记为本地来源', () => {
    const result = fixedExplanation({ name: '概率论与数理统计', depth: 1, parentId: null }, 'standard');
    expect(result.kind).toBe('explanation');
    expect(result.modelVersion).toBe(FIXED_MODEL_VERSION);
    expect(result.steps.length).toBeGreaterThanOrEqual(3);
    expect(result.steps.every((step) => step.trim().length > 0)).toBe(true);
    expect(result.title).toContain('概率论与数理统计');
    expect(result.title).toContain('标准级');
  });

  it('未整理的节点走通用路径，并带上所属章节名称', () => {
    const result = fixedExplanation(
      { name: '随机事件的独立性', depth: 2, parentId: 'p1' },
      'basic',
      '概率论与数理统计',
    );
    expect(result.steps.length).toBeGreaterThanOrEqual(3);
    expect(result.summary).toContain('概率论与数理统计 / 随机事件的独立性');
    expect(result.title).toContain('基础级');
    expect(result.method).toBe('本地固定讲解');
  });

  it('层级缺省时按标准级处理，不会产生未定义字段', () => {
    const result = fixedExplanation({ name: '线性代数', depth: 1, parentId: null }, 'unknown');
    expect(result.title).toContain('标准级');
    expect(result.steps.every((step) => typeof step === 'string')).toBe(true);
    expect(Array.isArray(result.hints)).toBe(true);
  });
});
