import type { KnowledgeRecommendation, MasteryEstimate } from '../api/generated';

/** 掌握度面板的展示状态：加载中、出错、无知识点、有知识点但全无作答证据、可展示。 */
export type MasteryPanelState = 'loading' | 'error' | 'empty' | 'no-evidence' | 'ready';

/** 掌握度条目的视觉档位：weight 偏低时弱化，避免把融合值当成模型定论。 */
export type MasteryTone = 'strong' | 'weak' | 'muted';

export interface MasteryPanelInput {
  loading: boolean;
  error?: string;
  items?: MasteryEstimate[] | null;
}

/**
 * 归纳掌握度面板状态。注意「有知识点但 mastery 全为 null」与「完全没有知识点」是两种空态：
 * 前者说明还没有作答证据，不能渲染成 0。
 */
export function masteryPanelState(input: MasteryPanelInput): MasteryPanelState {
  if (input.loading) return 'loading';
  if (input.error) return 'error';
  const items = input.items || [];
  if (!items.length) return 'empty';
  return items.some((item) => item.mastery !== null && item.mastery !== undefined)
    ? 'ready'
    : 'no-evidence';
}

/** mastery 为 null 时返回 null，界面据此显示「暂无数据」而不是 0。 */
export function masteryPercent(value: number | null | undefined): number | null {
  return value === null || value === undefined ? null : Math.round(value * 100);
}

/** 误差带：用 stddev 给出 ±百分点，没有 stddev（规则口径）时返回 null。 */
export function masteryBand(stddev: number | null | undefined): number | null {
  return stddev === null || stddev === undefined ? null : Math.max(0, Math.round(stddev * 100));
}

/** 掌握度百分比文本，null 走「暂无数据」文案。 */
export function masteryText(item: Pick<MasteryEstimate, 'mastery'>): string {
  const percent = masteryPercent(item.mastery);
  return percent === null ? '暂无数据' : `${percent}%`;
}

/** 误差带文本，例如「±13 个百分点」；规则口径没有方差时返回 null。 */
export function masteryBandText(item: Pick<MasteryEstimate, 'stddev'>): string | null {
  const band = masteryBand(item.stddev);
  return band === null ? null : `±${band} 个百分点`;
}

/** weight 低于 0.4 说明模型占比很低，界面上弱化这一行。 */
export function masteryTone(item: Pick<MasteryEstimate, 'mastery' | 'weight'>): MasteryTone {
  if (item.mastery === null || item.mastery === undefined) return 'muted';
  if (item.weight === null || item.weight === undefined) return 'strong';
  return item.weight < 0.4 ? 'weak' : 'strong';
}

/** 来源徽标文案，与契约里的 source 取值一一对应。 */
export function masterySourceLabel(source: string): string {
  switch (source) {
    case 'model':
      return '模型估算';
    case 'blend':
      return '模型+规则';
    case 'bandit':
      return '在线策略';
    case 'greedy':
      return '贪心排序';
    case 'rule':
    default:
      return '规则口径';
  }
}

/** 降级徽标：规则口径与贪心排序都属于降级路径，其余来源不显示徽标。 */
export function masteryDegradedLabel(source: string): string | null {
  if (source === 'rule') return '规则降级';
  if (source === 'greedy') return '降级排序';
  return null;
}

/** 将后端算法/模型版本编码转成面向用户的中文依据，避免把调试标识直接显示在页面上。 */
export function modelVersionLabel(version?: string | null): string {
  const value = (version ?? '').trim();
  if (!value) return '暂无估算依据';
  if (value.includes('interval-union') || value.includes('self-report'))
    return '学习记录按时间段去重汇总';
  if (value.includes('empirical-correct-rate')) return '历史作答正确率';
  if (value.startsWith('dkt') || value.startsWith('gkt') || value.startsWith('kt-'))
    return '知识点掌握模型';
  if (value.startsWith('local-fixed')) return '本地固定讲解';
  return '智能学情分析';
}

/**
 * ID 兜底展示：库里 UUID 同前缀（40000000…/53000000…），取前 8 位会全一样，
 * 所以短 ID 原样显示，长 ID 只保留末 6 位。
 */
function shortId(id: string): string {
  return id.length <= 12 ? id : id.slice(-6);
}

/** 知识点展示名：优先用后端从知识树带回来的真实名称，缺字段才回退到 ID 尾段。 */
export function knowledgeLabel(
  item: Pick<MasteryEstimate, 'knowledgeId' | 'knowledgeName'>,
): string {
  const name = item.knowledgeName;
  return typeof name === 'string' && name.trim() ? name.trim() : `知识点 ${shortId(item.knowledgeId)}`;
}

/** 推荐卡片的标题：优先用题库里的题干，缺字段才回退到题目 ID。 */
export function recommendationTitle(item: KnowledgeRecommendation): string {
  const stem = item.questionStem;
  if (typeof stem === 'string' && stem.trim()) {
    const text = stem.trim();
    return text.length > 60 ? `${text.slice(0, 60)}…` : text;
  }
  const id = item.questionId || item.questionVersionId;
  return `题目 ${shortId(id)}`;
}

/** 推荐卡片上的知识点名，后端没给名称时返回 null，界面直接不渲染这一行。 */
export function recommendationKnowledgeLabel(item: KnowledgeRecommendation): string | null {
  const name = item.knowledgeName;
  return typeof name === 'string' && name.trim() ? name.trim() : null;
}

/** 推荐理由文案，缺失时给出保守说明，不编造模型结论。 */
export function recommendationReason(item: KnowledgeRecommendation): string {
  const message = item.reason?.message;
  return typeof message === 'string' && message.trim() ? message : '按掌握度估计安排该知识点练习';
}

/** 推荐卡片的置信度文本；没有置信度时不显示，而不是显示 0%。 */
export function recommendationConfidence(item: KnowledgeRecommendation): string | null {
  const percent = masteryPercent(item.confidence);
  return percent === null ? null : `置信 ${percent}%`;
}

/** 只带白名单参数跳转练习页，避免把内部字段带进 URL。 */
export function recommendationLink(subjectId: string, item: KnowledgeRecommendation): string {
  const params = new URLSearchParams();
  if (subjectId) params.set('subjectId', subjectId);
  params.set('knowledgeId', item.knowledgeId);
  if (item.questionVersionId) params.set('questionVersionId', item.questionVersionId);
  return `/practice?${params.toString()}`;
}

/** 统计有证据的知识点数，用于区块标题旁的说明文案。 */
export function evidencedCount(items: MasteryEstimate[]): number {
  return items.filter((item) => item.mastery !== null && item.mastery !== undefined).length;
}
