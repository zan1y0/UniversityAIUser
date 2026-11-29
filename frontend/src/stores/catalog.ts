/**
 * 文件说明：学习目录状态仓库，加载和共享公共目录及个人资料关联数据。
 */
import { defineStore } from 'pinia';
import { ref } from 'vue';
import { isRecord } from '../api/client';
import type { Profile } from '../api/generated';
import { enumLabel } from '../domain/contract-ui';
/**
 * 契约表单中的资源引用选项，包含可提交的标识及可读名称。
 */
export interface ResourceOption {
  value: string;
  text: string;
  record: Record<string, unknown>;
}
export const useCatalogStore = defineStore('contract-catalog', () => {
  const resources = ref<Record<string, ResourceOption[]>>({});
  const profile = ref<Profile | null>(null);
  const versions = ref<Record<string, number>>({});
  const progressVersions = ref<Record<string, number>>({});
  const answerVersions = ref<Record<string, number>>({});
  /**
   * 把选择的附件加入待发送列表，并检查当前限制。
   *
   * @param kind 当前流程的 kind 输入，类型为 string
   * @param value 待校验、转换或保存的当前值
   * @param text 待展示、解析、发送或朗读的文本
   * @param record 当前流程的 record 输入，类型为 Record<string, unknown>
   */
  function add(kind: string, value: unknown, text: string, record: Record<string, unknown> = {}) {
    if (typeof value !== 'string' || !value) return;
    const list = (resources.value[kind] ||= []);
    const index = list.findIndex(
      (v) =>
        v.value === value && (kind !== 'optionId' || v.record.questionId === record.questionId),
    );
    const entry = { value, text: text || '已加载记录', record };
    if (index >= 0) list[index] = entry;
    else list.push(entry);
    if (typeof record.version === 'number') versions.value[value] = record.version;
    if (typeof record.contextVersion === 'number') versions.value[value] = record.contextVersion;
  }
  /**
   * 从接口或业务记录中收集可供表单选择的资源项。
   *
   * @param value 待校验、转换或保存的当前值
   * @param hint 当前流程的 hint 输入
   * @param parent 当前流程的 parent 输入，类型为 Record<string, unknown>
   */
  function collect(value: unknown, hint = '', parent?: Record<string, unknown>) {
    if (Array.isArray(value)) {
      value.forEach((v) => collect(v, hint, parent));
      return;
    }
    if (!isRecord(value)) return;
    const title = String(
      value.schoolName
        ? `${value.schoolName} · ${value.programName || value.major || ''}`
        : value.title ||
            value.name ||
            value.programName ||
            value.stem ||
            value.content ||
            value.text ||
            value.inputText ||
            value.scheduledDate ||
            '已加载记录',
    ).slice(0, 80);
    if ('user' in value && 'dailyMinutes' in value) profile.value = value as unknown as Profile;
    let kind = '';
    if ('schoolName' in value) kind = 'programId';
    else if ('discipline' in value) kind = 'subjectId';
    else if ('stem' in value) kind = 'questionId';
    else if ('depth' in value) kind = 'knowledgeId';
    else if ('role' in value) kind = 'messageId';
    else if ('contextVersion' in value) kind = 'conversationId';
    else if ('tasks' in value && 'targetDate' in value) kind = 'planId';
    else if ('scheduledDate' in value && 'minutes' in value) kind = 'taskId';
    else if ('firstQuestion' in value) kind = 'interviewId';
    else if ('attemptCount' in value && 'question' in value) kind = 'wrongItemId';
    else if ('deadlineAt' in value) kind = 'examSessionId';
    else if ('questions' in value) kind = 'practiceSessionId';
    else if ('questionCount' in value) kind = 'paperId';
    else if ('probability' in value) kind = 'evaluationId';
    else if ('confidence' in value && 'fileId' in value) kind = 'recognitionId';
    else if ('mimeType' in value) kind = 'fileId';
    else if ('category' in value && 'publishedAt' in value) kind = 'noticeId';
    else if ('read' in value) kind = 'notificationId';
    if (kind) add(kind, value.id, title, value);
    if (typeof value.subjectId === 'string' && ('nodes' in value || kind === 'subjectId'))
      add('subjectId', value.subjectId, hint || title, value);
    if (typeof value.shapeId === 'string' && ('previewUrl' in value || 'name' in value))
      add('shapeId', value.shapeId, title, value);
    if (kind === 'questionId') add('questionVersionId', value.versionId, title, value);
    if (kind === 'paperId') add('paperVersionId', value.versionId, title, value);
    if (typeof value.scoreSnapshotId === 'string')
      add('scoreSnapshotIds', value.scoreSnapshotId, `成绩 ${value.totalScore ?? ''}`, value);
    if (
      typeof value.questionId === 'string' &&
      typeof value.version === 'number' &&
      'savedAt' in value
    )
      answerVersions.value[value.questionId] = value.version;
    if (typeof value.planId === 'string' && typeof value.version === 'number')
      progressVersions.value[value.planId] = value.version;
    if (kind === 'planId')
      add('planId', value.id, `计划 · ${enumLabel(value.status)} · ${value.targetDate}`, value);
    for (const [key, child] of Object.entries(value)) {
      if (key === 'voices' && Array.isArray(child))
        child.forEach((v) => add('voice', v, String(v)));
      else if (key === 'bookIds' && Array.isArray(child))
        child.forEach((v, i) => add('bookId', v, `${title} · 参考书 ${i + 1}`));
      else if (key === 'options' && Array.isArray(child))
        child.forEach((v) => {
          if (isRecord(v)) add('optionId', v.id, String(v.text), { ...v, questionId: value.id });
        });
      else if (typeof child === 'object' && child !== null) collect(child, hint, value);
    }
  }
  /**
   * 按资源类型取得当前可用的引用选项。
   *
   * @param name 字段或显示名称
   * @param selectedQuestion 当前流程的 selectedQuestion 输入，类型为 string
   * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
   */
  function options(name: string, selectedQuestion?: string) {
    const key = name === 'programIds' ? 'programId' : name === 'optionIds' ? 'optionId' : name;
    const list = resources.value[key] || [];
    return key === 'optionId' && selectedQuestion
      ? list.filter((v) => v.record.questionId === selectedQuestion)
      : list;
  }
  /**
   * 恢复当前演示状态或交互的初始值。
   */
  function reset() {
    resources.value = {};
    versions.value = {};
    progressVersions.value = {};
    answerVersions.value = {};
    profile.value = null;
  }
  return {
    resources,
    profile,
    versions,
    progressVersions,
    answerVersions,
    add,
    collect,
    options,
    reset,
  };
});
