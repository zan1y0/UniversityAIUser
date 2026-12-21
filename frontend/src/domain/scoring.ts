/** 把后端评分规则版本转成面向用户的中文说明，避免页面直接露出 objective-exact-v1 等调试标识。 */
export function scoringRubricLabel(version?: string | null): string {
  const value = (version ?? '').trim();
  if (!value) return '';
  if (value.startsWith('objective')) return '客观题精确评分';
  if (value.includes('subjective')) return '主观题智能评分';
  if (value.includes('ai') || value.includes('llm')) return 'AI 辅助评分';
  return '评分规则已生效';
}