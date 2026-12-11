import { describe, expect, it } from 'vitest';
import type { KnowledgeRecommendation, MasteryEstimate } from '../../src/api/generated';
import {
  evidencedCount,
  knowledgeLabel,
  masteryBandText,
  masteryDegradedLabel,
  masteryPanelState,
  masteryPercent,
  masterySourceLabel,
  masteryText,
  masteryTone,
  recommendationConfidence,
  recommendationKnowledgeLabel,
  recommendationLink,
  recommendationReason,
  recommendationTitle,
} from '../../src/domain/mastery';

function item(patch: Partial<MasteryEstimate> = {}): MasteryEstimate {
  return {
    knowledgeId: 'k-1',
    sampleCount: 4,
    mastery: 0.5,
    confidence: 0.6,
    stddev: 0.1,
    weight: 0.8,
    source: 'model',
    modelVersion: 'kt-dkt-noid-v1',
    ...patch,
  };
}

function recommendation(patch: Partial<KnowledgeRecommendation> = {}): KnowledgeRecommendation {
  return {
    questionVersionId: 'qv-0001',
    knowledgeId: 'k-1',
    confidence: 0.6,
    stddev: null,
    weight: null,
    source: 'greedy',
    modelVersion: 'kt-greedy-v1',
    reason: { code: 'MODEL_RANK', message: '根据模型估计安排该知识点练习' },
    questionId: 'q-0001',
    rank: 1,
    ucbScore: null,
    ...patch,
  };
}

describe('掌握度面板五态', () => {
  it('加载中优先于其它状态', () => {
    expect(masteryPanelState({ loading: true, error: '失败', items: [item()] })).toBe('loading');
  });
  it('请求失败进入错误态，界面给重试入口而不是崩掉', () => {
    expect(masteryPanelState({ loading: false, error: '网络不可用', items: null })).toBe('error');
  });
  it('没有知识点时是空态', () => {
    expect(masteryPanelState({ loading: false, error: '', items: [] })).toBe('empty');
  });
  it('有知识点但全无证据时是「暂无证据」而不是全 0', () => {
    expect(masteryPanelState({ loading: false, error: '', items: [item({ mastery: null })] })).toBe(
      'no-evidence',
    );
  });
  it('至少一个知识点有估计时可展示', () => {
    expect(
      masteryPanelState({ loading: false, error: '', items: [item({ mastery: null }), item()] }),
    ).toBe('ready');
  });
});

describe('掌握度数值与误差带', () => {
  it('null 掌握度不渲染成 0', () => {
    expect(masteryPercent(null)).toBeNull();
    expect(masteryPercent(undefined)).toBeNull();
    expect(masteryText({ mastery: null })).toBe('暂无数据');
  });
  it('按百分比取整并给出误差带', () => {
    expect(masteryPercent(0.723)).toBe(72);
    expect(masteryText({ mastery: 0.723 })).toBe('72%');
    expect(masteryBandText({ stddev: 0.093 })).toBe('±9 个百分点');
  });
  it('规则口径没有方差时不伪造误差带', () => {
    expect(masteryBandText({ stddev: null })).toBeNull();
  });
  it('weight 偏低时弱化视觉，无权重时按强档处理', () => {
    expect(masteryTone({ mastery: 0.4, weight: 0.22 })).toBe('weak');
    expect(masteryTone({ mastery: 0.4, weight: 0.78 })).toBe('strong');
    expect(masteryTone({ mastery: 0.4, weight: null })).toBe('strong');
    expect(masteryTone({ mastery: null, weight: 0.78 })).toBe('muted');
  });
  it('统计有证据的知识点数量', () => {
    expect(evidencedCount([item(), item({ mastery: null })])).toBe(1);
  });
});

describe('来源与降级徽标', () => {
  it('四种来源都有中文徽标', () => {
    expect(masterySourceLabel('model')).toBe('模型估算');
    expect(masterySourceLabel('blend')).toBe('模型+规则');
    expect(masterySourceLabel('bandit')).toBe('在线策略');
    expect(masterySourceLabel('rule')).toBe('规则口径');
  });
  it('只有规则与贪心排序显示降级徽标', () => {
    expect(masteryDegradedLabel('rule')).toBe('规则降级');
    expect(masteryDegradedLabel('greedy')).toBe('降级排序');
    expect(masteryDegradedLabel('model')).toBeNull();
    expect(masteryDegradedLabel('blend')).toBeNull();
  });
});

describe('推荐卡片展示', () => {
  it('理由为空时给保守说明，不编造模型结论', () => {
    expect(recommendationReason(recommendation({ reason: { code: 'X', message: '  ' } }))).toBe(
      '按掌握度估计安排该知识点练习',
    );
    expect(recommendationReason(recommendation())).toBe('根据模型估计安排该知识点练习');
  });
  it('置信度为 null 时不显示 0%', () => {
    expect(recommendationConfidence(recommendation({ confidence: null }))).toBeNull();
    expect(recommendationConfidence(recommendation({ confidence: 0.68 }))).toBe('置信 68%');
  });
  it('标题用题目 ID 前缀，缺失时回退到版本 ID', () => {
    expect(recommendationTitle(recommendation())).toBe('题目 q-0001');
    expect(recommendationTitle(recommendation({ questionId: undefined }))).toBe('题目 qv-0001');
  });
  it('有题干时标题用题干，超长截断，不再显示同前缀 UUID', () => {
    expect(recommendationTitle(recommendation({ questionStem: 'This is the small town ______ we first met.' }))).toBe(
      'This is the small town ______ we first met.',
    );
    const long = 'a'.repeat(80);
    expect(recommendationTitle(recommendation({ questionStem: long }))).toBe(`${'a'.repeat(60)}…`);
    expect(
      recommendationTitle(
        recommendation({ questionId: '53000000-0000-4000-8000-000000000301', questionVersionId: '53000000-0000-4000-8000-000000000302' }),
      ),
    ).toBe('题目 000301');
  });
  it('知识点名优先用后端名称，缺字段时回退到 ID 尾段', () => {
    expect(knowledgeLabel(item({ knowledgeName: '顺序表' }))).toBe('顺序表');
    expect(knowledgeLabel(item({ knowledgeName: '   ' }))).toBe('知识点 k-1');
    expect(knowledgeLabel(item({ knowledgeId: '40000000-0000-4000-8000-000000000412' }))).toBe(
      '知识点 000412',
    );
    expect(recommendationKnowledgeLabel(recommendation({ knowledgeName: '线性表' }))).toBe('线性表');
    expect(recommendationKnowledgeLabel(recommendation())).toBeNull();
  });
  it('跳转只带白名单参数', () => {
    expect(recommendationLink('subject-1', recommendation())).toBe(
      '/practice?subjectId=subject-1&knowledgeId=k-1&questionVersionId=qv-0001',
    );
    expect(recommendationLink('', recommendation())).toBe(
      '/practice?knowledgeId=k-1&questionVersionId=qv-0001',
    );
  });
});
