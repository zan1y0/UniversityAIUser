<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { execute, waitJob } from '../api/contract';
import { ApiError } from '../api/client';
import type { Conversation, QaMessage, QaMessageInput, Subject } from '../api/generated';
import { useAppStore } from '../stores/app';
import { useSpeech } from '../composables/useSpeech';
import AppIcon from '../components/AppIcon.vue';
import { apiDiscipline } from '../domain/majors';

const app = useAppStore();
const choice = computed(() => app.major);
const programId = computed(() => choice.value?.programId ?? '');
const discipline = computed(() => apiDiscipline(choice.value?.discipline ?? '计算机'));
const year = computed(() => choice.value?.year ?? 2026);

const subjects = ref<Subject[]>([]);
const subject = computed(() => subjects.value[0] ?? null);
const subjectId = computed(() => subject.value?.id ?? '');
const loadingSubjects = ref(false);

const conversation = ref<Conversation | null>(null);
const messages = ref<QaMessage[]>([]);
const draft = ref('');
const busy = ref(false);
const errorText = ref('');
const log = ref<HTMLDivElement>();
const speech = useSpeech((text) => (draft.value += `${draft.value ? ' ' : ''}${text}`));
const controller = ref(new AbortController());

const statusText: Record<string, string> = {
  queued: '排队中',
  running: '生成中',
  completed: '已完成',
  failed: '失败',
  failed_retryable: '可重试',
  cancelled: '已取消',
};

// 拍照搜题：先上传拿 fileId，再走识别任务，确认题干后随问题提交。
const preview = ref('');
const filename = ref('');
const sizeLabel = ref('');
const file = ref<File | null>(null);
const recognized = ref('');
const recognitionId = ref('');
const confirmed = ref(false);
const confirming = ref(false);
const fileError = ref('');

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

async function loadSubjects() {
  if (!programId.value) return;
  loadingSubjects.value = true;
  errorText.value = '';
  try {
    const data = await execute('op031', {
      query: {
        discipline: discipline.value,
        programId: programId.value,
        year: year.value,
      },
    });
    subjects.value = data.items;
    if (!data.items.length) errorText.value = '这个院校专业在当前年份下没有可答疑的学科。';
  } catch (error) {
    errorText.value = msg(error, '学科加载失败，请稍后重试');
  } finally {
    loadingSubjects.value = false;
  }
}

async function loadMessages() {
  if (!conversation.value) return;
  const page = await execute('op040', {
    path: { id: conversation.value.id },
    query: { page: 1, pageSize: 50 },
  });
  messages.value = page.items;
  await nextTick();
  scrollDown();
}

function scrollDown() {
  log.value?.scrollTo({ top: log.value.scrollHeight, behavior: 'smooth' });
}

function pick() {
  document.getElementById('qa-live-file')?.click();
}

function upload(event: Event) {
  const input = event.target as HTMLInputElement;
  const picked = input.files?.[0];
  fileError.value = '';
  if (!picked) return;
  if (
    !['image/jpeg', 'image/png', 'image/webp'].includes(picked.type) ||
    picked.size > 10 * 1024 * 1024
  ) {
    fileError.value = '请选择不超过 10MB 的 JPG、PNG 或 WebP 图片。';
    input.value = '';
    return;
  }
  if (preview.value) URL.revokeObjectURL(preview.value);
  preview.value = URL.createObjectURL(picked);
  filename.value = picked.name;
  sizeLabel.value = `${(picked.size / 1024 / 1024).toFixed(1)} MB`;
  file.value = picked;
  recognized.value = '';
  recognitionId.value = '';
  confirmed.value = false;
  input.value = '';
}

function clearFile() {
  if (preview.value) URL.revokeObjectURL(preview.value);
  preview.value = '';
  filename.value = '';
  sizeLabel.value = '';
  file.value = null;
  recognized.value = '';
  recognitionId.value = '';
  confirmed.value = false;
  fileError.value = '';
}

async function confirmText() {
  if (!recognized.value.trim() || confirming.value) return;
  if (!subjectId.value) {
    fileError.value = '还没有可答疑的学科，请先确认院校专业。';
    return;
  }
  confirming.value = true;
  fileError.value = '';
  try {
    if (!recognitionId.value) {
      if (!file.value) throw new Error('请重新选择题目图片');
      const form = new FormData();
      form.append('file', file.value);
      form.append('purpose', 'qaImage');
      const uploaded = await execute('op006', { body: form });
      const accepted = await execute('op038', {
        body: { fileId: uploaded.id, subjectId: subjectId.value },
      });
      const result = await waitJob(accepted.jobId, controller.value.signal);
      if (result && result.kind === 'recognition') {
        recognitionId.value = result.id;
        if (!recognized.value.trim() && result.text) recognized.value = result.text;
      }
    }
    confirmed.value = true;
    app.notify('题干已确认，可以发送');
  } catch (error) {
    fileError.value = msg(error, '题目识别失败，可以直接把题干打出来提问');
  } finally {
    confirming.value = false;
  }
}

async function send(text = draft.value) {
  if (busy.value) return;
  const question = text.trim();
  const confirmedText = recognized.value.trim();
  if (!question && !(confirmed.value && confirmedText)) return;
  if (!subjectId.value) {
    errorText.value = '还没有可答疑的学科，请先在个人主页确认院校专业。';
    return;
  }
  busy.value = true;
  errorText.value = '';
  try {
    if (!conversation.value)
      conversation.value = await execute(
        'op037',
        { body: { subjectId: subjectId.value } },
        { key: crypto.randomUUID() },
      );
    const body = (
      confirmed.value && recognitionId.value && confirmedText
        ? {
            subjectId: subjectId.value,
            recognitionId: recognitionId.value,
            confirmedText,
            requestId: crypto.randomUUID(),
            contextVersion: conversation.value.contextVersion,
          }
        : {
            subjectId: subjectId.value,
            text: question || confirmedText,
            requestId: crypto.randomUUID(),
            contextVersion: conversation.value.contextVersion,
          }
    ) as QaMessageInput;
    const accepted = await execute(
      'op039',
      { path: { id: conversation.value.id }, body },
      { key: crypto.randomUUID() },
    );
    draft.value = '';
    clearFile();
    await loadMessages();
    scrollDown();
    await waitJob(accepted.jobId, controller.value.signal);
    await loadMessages();
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') return;
    errorText.value = msg(error, '答疑失败，请稍后重试');
  } finally {
    busy.value = false;
    await nextTick();
    scrollDown();
  }
}

function newChat() {
  controller.value.abort();
  controller.value = new AbortController();
  speech.stop();
  conversation.value = null;
  messages.value = [];
  draft.value = '';
  busy.value = false;
  errorText.value = '';
  clearFile();
}

function guidanceText(m: QaMessage): string {
  const g = m.guidance;
  if (!g) return '';
  const steps = g.steps.map((s, i) => `${i + 1}. ${s}`).join('\n');
  const hints = g.hints.length ? `\n提示：${g.hints.join('；')}` : '';
  return `${g.method}\n${steps}${hints}`;
}

watch(
  () => [programId.value, discipline.value, year.value].join('|'),
  async () => {
    newChat();
    subjects.value = [];
    await loadSubjects();
  },
  { immediate: true },
);

onBeforeUnmount(() => {
  controller.value.abort();
  speech.stop();
  if (preview.value) URL.revokeObjectURL(preview.value);
});
</script>

<template>
  <section v-if="!programId" class="card empty">
    <h2>还没有选定院校专业</h2>
    <p class="muted">
      答疑要跟你的专业课对上，先在个人主页选好报考专业和院校，这里才知道该讲哪门课。
    </p>
    <RouterLink to="/profile" class="btn secondary">去个人主页选择专业</RouterLink>
  </section>

  <section v-else class="card chat">
    <header class="chat-head">
      <span class="chat-avatar"><AppIcon name="sparkles" :size="17" /></span>
      <div>
        <p class="chat-title">研途 AI</p>
        <p class="chat-sub">
          答疑会话 · {{ subject?.name || (loadingSubjects ? '正在读取学科…' : '学科未就绪') }}
        </p>
      </div>
      <button class="text-btn" @click="newChat">新对话</button>
    </header>

    <div ref="log" class="messages" aria-live="polite" aria-relevant="additions">
      <div v-if="!messages.length && !busy" class="welcome">
        <p>我们一起先分析题目条件和解题路径。把你的问题或已尝试的步骤告诉我吧。</p>
        <p class="muted small">同一个会话里可以连续追问，上下文会跟着累积。</p>
      </div>
      <div v-for="m in messages" :key="m.id" class="message" :class="m.role">
        <span class="message-avatar">
          <AppIcon v-if="m.role === 'assistant'" name="sparkles" :size="15" />
          <template v-else>我</template>
        </span>
        <div>
          <p v-if="m.role === 'user'">{{ m.inputText }}</p>
          <template v-else>
            <p v-if="m.guidance">{{ guidanceText(m) }}</p>
            <p v-else-if="m.status !== 'completed'" class="muted small">
              {{ statusText[m.status] || m.status }}
            </p>
          </template>
          <button
            v-if="m.role === 'assistant' && m.guidance"
            class="text-btn small"
            @click="speech.speak(guidanceText(m), 'zh-CN')"
          >
            <AppIcon name="volume" :size="13" />朗读
          </button>
        </div>
      </div>
      <p v-if="busy" class="muted small thinking" role="status">正在整理思路…</p>
    </div>

    <div v-if="preview" class="attach">
      <img :src="preview" class="attach-thumb" alt="待提问题目的本地预览" />
      <div class="attach-body">
        <div class="attach-meta">
          <span>{{ filename }} · {{ sizeLabel }}</span>
          <button class="text-btn" @click="clearFile">移除</button>
        </div>
        <p class="muted small">识别结果只作为题干草稿，请核对公式与已知条件后再发送。</p>
        <label class="attach-field">
          <span class="sr-only">题目文字</span>
          <textarea
            v-model="recognized"
            rows="2"
            maxlength="10000"
            placeholder="把图片里的题干录入这里，核对公式、选项与已知条件"
            :readonly="confirmed"
            @input="confirmed = false"
          ></textarea>
        </label>
        <button class="btn tiny" :disabled="!recognized.trim() || confirming" @click="confirmText">
          {{ confirming ? '识别中…' : confirmed ? '题干已确认' : '确认题干' }}
        </button>
      </div>
    </div>
    <p v-if="fileError" class="inline-error attach-error" role="alert">{{ fileError }}</p>
    <p v-if="errorText" class="inline-error attach-error" role="alert">{{ errorText }}</p>

    <form class="composer" @submit.prevent="send()">
      <input
        id="qa-live-file"
        class="sr-only"
        type="file"
        accept="image/jpeg,image/png,image/webp"
        aria-label="上传题目图片"
        @change="upload"
      />
      <div class="composer-box">
        <button
          type="button"
          class="icon-btn"
          aria-label="拍照搜题"
          title="拍照搜题"
          :disabled="busy"
          @click="pick"
        >
          <AppIcon name="image" :size="17" />
        </button>
        <textarea
          v-model="draft"
          rows="1"
          maxlength="4000"
          aria-label="输入问题"
          placeholder="接着问：哪一步没懂，你的推导写到这里……"
          :disabled="busy"
          @keydown.ctrl.enter.prevent="send()"
        ></textarea>
        <button
          type="button"
          class="icon-btn"
          :aria-label="speech.listening.value ? '停止录音' : '语音输入'"
          :class="{ recording: speech.listening.value }"
          @click="speech.listen('zh-CN')"
        >
          <AppIcon name="mic" :size="17" />
        </button>
        <button type="submit" class="btn send" :disabled="busy || (!draft.trim() && !confirmed)">
          <AppIcon name="send" :size="15" />发送
        </button>
      </div>
    </form>
    <p class="chat-foot">
      AI 讲思路不直接给答案，回复可能出错，公式与依据请自己核对；图片识别结果需要你确认后再使用。
    </p>
  </section>
</template>

<style scoped>
.empty {
  padding: 28px 24px;
}
.empty h2 {
  margin: 0 0 6px;
}
.empty p {
  margin: 0 0 14px;
  font-size: 12.5px;
  line-height: 1.8;
  max-width: 560px;
}
.chat {
  display: flex;
  flex-direction: column;
  flex: 1 1 auto;
  min-height: 520px;
  padding: 0;
  overflow: hidden;
}
.chat-head {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 13px 20px;
  border-bottom: 1px solid var(--c-line);
}
.chat-avatar {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  color: var(--primary);
  background: var(--c-accent-soft);
}
.chat-title {
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text);
}
.chat-sub {
  margin: 2px 0 0;
  font-size: 11px;
  color: var(--c-muted);
}
.chat-head .text-btn {
  margin-left: auto;
}
.messages {
  flex: 1;
  height: auto;
  padding: 16px 20px 6px;
  scroll-behavior: smooth;
}
.welcome {
  margin: 0 0 12px 39px;
}
.welcome p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.8;
}
.message {
  margin: 0 0 12px;
}
.message > div {
  max-width: 86%;
  padding: 10px 13px;
  border-radius: 2px 10px 10px 10px;
}
.message.user > div {
  border-radius: 10px 2px 10px 10px;
}
.message p {
  line-height: 1.75;
}
.message.user .message-avatar {
  background: #eef1f5;
  color: #64748b;
  font-size: 11px;
}
.thinking {
  margin: 0 0 10px 39px;
}
.attach {
  display: flex;
  gap: 12px;
  padding: 12px 20px;
  border-top: 1px solid var(--c-line);
  background: #fbfcfe;
}
.attach-thumb {
  width: 46px;
  height: 46px;
  border-radius: 8px;
  object-fit: cover;
  border: 1px solid var(--c-line);
  flex: none;
}
.attach-body {
  flex: 1;
  min-width: 0;
}
.attach-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 12px;
  color: var(--c-text);
}
.attach-body .small {
  margin: 3px 0 6px;
}
.attach-field textarea {
  width: 100%;
  min-height: 48px;
  padding: 7px 9px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text);
  background: #fff;
  border: 1px solid var(--c-line);
  border-radius: 8px;
  resize: vertical;
}
.attach-body .btn {
  margin-top: 7px;
  padding: 5px 12px;
  font-size: 12px;
}
.attach-error {
  padding: 0 20px 8px;
}
.composer {
  display: flex;
  gap: 10px;
  padding: 10px 20px 4px;
  border-top: 1px solid var(--c-line);
}
.composer-box {
  flex: 1;
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 6px 8px;
  background: #fff;
  border: 1px solid var(--c-line);
  border-radius: 12px;
}
.composer-box textarea {
  flex: 1;
  min-height: 34px;
  max-height: 110px;
  padding: 7px 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--c-text);
  border: 0;
  resize: none;
  background: transparent;
}
.composer-box textarea:focus {
  outline: 0;
}
.composer-box .icon-btn {
  margin-bottom: 4px;
}
.send {
  margin-bottom: 1px;
  gap: 6px;
}
.chat-foot {
  margin: 0;
  padding: 4px 20px 12px;
  font-size: 10.5px;
  text-align: center;
  color: var(--c-muted);
}
</style>
