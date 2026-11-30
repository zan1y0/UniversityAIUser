import type { StudyEvent } from '../api/generated';

export type StudyType = StudyEvent['type'];
const IDLE_MS = 2 * 60_000;
const STORAGE_PREFIX = 'kaoyan-study-events:';

/** 按账号保存待上报区间；重试复用 eventId，后台、闲置和休眠时间不累计。 */
export class StudyEventRecorder {
  private owner: string | null = null;
  private type: StudyType | null = null;
  private visible = true;
  private start: number | null = null;
  private lastActivity = 0;
  private pending: StudyEvent[] = [];
  private sending?: Promise<void>;
  private controller = new AbortController();

  constructor(
    private readonly send: (event: StudyEvent, signal: AbortSignal) => Promise<unknown>,
    private readonly storage: Pick<Storage, 'getItem' | 'setItem'>,
    private readonly now = Date.now,
    private readonly uuid = () => crypto.randomUUID(),
  ) {}

  setContext(owner: string | null, type: StudyType | null) {
    this.checkpoint();
    if (owner !== this.owner) {
      this.controller.abort();
      this.controller = new AbortController();
      this.owner = owner;
      this.pending = this.restore(owner);
      this.sending = undefined;
    }
    this.type = type;
    this.lastActivity = this.now();
    this.start = this.owner && type && this.visible ? this.lastActivity : null;
  }

  setVisible(visible: boolean) {
    this.checkpoint();
    this.visible = visible;
    this.lastActivity = this.now();
    this.start = this.owner && this.type && visible ? this.lastActivity : null;
  }

  activity() {
    const now = this.now();
    if (now - this.lastActivity >= IDLE_MS) this.checkpoint();
    this.lastActivity = now;
    if (this.start === null && this.owner && this.type && this.visible) this.start = now;
  }

  checkpoint() {
    const now = this.now();
    if (this.start === null || !this.owner || !this.type) return;
    const end = Math.min(now, this.lastActivity + IDLE_MS);
    if (end - this.start >= 1000) {
      this.pending.push({
        eventId: this.uuid(),
        type: this.type,
        startAt: new Date(this.start).toISOString(),
        endAt: new Date(end).toISOString(),
        taskId: null,
        focusSelfReport: null,
      });
      this.save(this.owner, this.pending);
      this.start = end;
    }
    if (now > end || now < this.start) this.start = null;
  }

  flush(): Promise<void> {
    this.checkpoint();
    if (this.sending) return this.sending;
    const owner = this.owner,
      pending = this.pending,
      signal = this.controller.signal;
    if (!owner || !pending.length) return Promise.resolve();
    const work = (async () => {
      while (pending.length && !signal.aborted) {
        await this.send(pending[0]!, signal);
        pending.shift();
        this.save(owner, pending);
      }
    })();
    const sending = work.finally(() => {
      if (this.sending === sending) this.sending = undefined;
    });
    this.sending = sending;
    return sending;
  }

  private save(owner: string, pending: StudyEvent[]) {
    try {
      this.storage.setItem(STORAGE_PREFIX + owner, JSON.stringify(pending));
    } catch {
      /* 存储不可用时，当前页面内仍保留未提交区间。 */
    }
  }

  private restore(owner: string | null): StudyEvent[] {
    if (!owner) return [];
    try {
      const value: unknown = JSON.parse(this.storage.getItem(STORAGE_PREFIX + owner) || '[]');
      if (!Array.isArray(value)) return [];
      return value.filter((event): event is StudyEvent => {
        if (!event || typeof event !== 'object') return false;
        const start = Date.parse(event.startAt),
          end = Date.parse(event.endAt);
        return (
          typeof event.eventId === 'string' &&
          /^[0-9a-f-]{36}$/i.test(event.eventId) &&
          ['reading', 'practice', 'qa', 'mockExam', 'interview'].includes(event.type) &&
          Number.isFinite(start) &&
          Number.isFinite(end) &&
          end > start &&
          end - start <= 86400_000 &&
          end <= this.now() + 60_000 &&
          event.taskId === null &&
          event.focusSelfReport === null
        );
      });
    } catch {
      return [];
    }
  }
}

export function studyType(path: string): StudyType | null {
  return (
    (
      {
        '/public-courses': 'reading',
        '/professional-courses': 'reading',
        '/practice': 'practice',
        '/qa': 'qa',
        '/exams': 'mockExam',
        '/interview': 'interview',
      } as Record<string, StudyType>
    )[path] ?? null
  );
}
