import { execute } from '../api/contract';
import type { KnowledgeTree } from '../api/generated';

export type PublicSubjectKey = 'politics' | 'english' | 'math';

export interface PublicSubject {
  key: PublicSubjectKey;
  label: string;
  examTypes: string[];
}

export const PUBLIC_SUBJECTS: PublicSubject[] = [
  { key: 'politics', label: '政治', examTypes: ['politics', '考研大纲'] },
  { key: 'english', label: '英语', examTypes: ['english', '考研大纲'] },
  { key: 'math', label: '数学', examTypes: ['math1', '考研大纲'] },
];

export function publicSubject(key: string): PublicSubject | undefined {
  return PUBLIC_SUBJECTS.find((item) => item.key === key);
}

export function subjectLabel(key: string): string {
  return publicSubject(key)?.label ?? key;
}

function candidateYears(): number[] {
  const year = new Date().getFullYear();
  return [year + 1, year];
}

function candidateExamTypes(key: PublicSubjectKey): string[] {
  return publicSubject(key)?.examTypes ?? ['考研大纲'];
}

const cache = new Map<string, KnowledgeTree>();

export async function resolveSubjectTree(
  key: PublicSubjectKey,
  signal?: AbortSignal,
): Promise<KnowledgeTree> {
  const cached = cache.get(key);
  if (cached) return cached;
  let lastError: unknown;
  for (const examType of candidateExamTypes(key)) {
    for (const year of candidateYears()) {
      try {
        const tree = await execute(
          'op025',
          { query: { subject: key, examType, year } },
          { signal },
        );
        cache.set(key, tree);
        return tree;
      } catch (error) {
        lastError = error;
        if (signal?.aborted) throw error;
      }
    }
  }
  throw lastError instanceof Error
    ? lastError
    : new Error(`未能加载${subjectLabel(key)}知识体系`);
}

export function clearSubjectCache(): void {
  cache.clear();
}
