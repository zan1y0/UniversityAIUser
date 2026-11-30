import type { StudyEventRecorder } from '../domain/study-events';

let recorder: StudyEventRecorder | undefined;

export function registerStudyRecorder(value: StudyEventRecorder) {
  recorder = value;
  return () => {
    if (recorder === value) recorder = undefined;
  };
}

/** 统计查询和退出前提交已记录区间，失败时由调用方决定提示或稍后重试。 */
export async function flushStudyEvents() {
  await recorder?.flush();
}
