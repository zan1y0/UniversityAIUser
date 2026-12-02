<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue';
import { useRoute } from 'vue-router';
import { useAppStore } from '../stores/app';
import { useSpeech } from '../composables/useSpeech';
import AppIcon from '../components/AppIcon.vue';
import type { Message } from '../domain/types';

const app = useAppStore();
const route = useRoute();
const greeting = '我们一起先分析题目条件和解题路径。把你的问题或已尝试的步骤告诉我吧。';
const messages = ref<Message[]>([
  { id: crypto.randomUUID(), role: 'assistant', content: greeting },
]);
const draft = ref('');
const busy = ref(false);
const log = ref<HTMLDivElement>();
const speech = useSpeech((text) => (draft.value += `${draft.value ? ' ' : ''}${text}`));

const prompts = computed(() =>
  messages.value.length === 1
    ? [
        ...(typeof route.query.question === 'string' ? [route.query.question] : []),
        '遇到极限题该怎样选择方法？',
        '这道题第二步为什么不能用洛必达？',
        '帮我检查一下我的解题思路',
      ]
    : [],
);

// 拍照搜题：演示模式只在本机预览，不读取图片内容。
const preview = ref('');
const filename = ref('');
const sizeLabel = ref('');
const recognized = ref('');
const confirmed = ref(false);
const fileError = ref('');
const confirming = ref(false);

function pick() {
  document.getElementById('qa-file')?.click();
}

function upload(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  fileError.value = '';
  if (!file) return;
  if (
    !['image/jpeg', 'image/png', 'image/webp'].includes(file.type) ||
    file.size > 10 * 1024 * 1024
  ) {
    fileError.value = '请选择不超过 10MB 的 JPG、PNG 或 WebP 图片。';
    input.value = '';
    return;
  }
  if (preview.value) URL.revokeObjectURL(preview.value);
  preview.value = URL.createObjectURL(file);
  filename.value = file.name;
  sizeLabel.value = `${(file.size / 1024 / 1024).toFixed(1)} MB`;
  recognized.value = '';
  confirmed.value = false;
  input.value = '';
}

function clearFile() {
  if (preview.value) URL.revokeObjectURL(preview.value);
  preview.value = '';
  filename.value = '';
  sizeLabel.value = '';
  recognized.value = '';
  confirmed.value = false;
}

function confirmText() {
  if (!recognized.value.trim()) return;
  confirmed.value = true;
  app.notify('题干已确认，可以发送');
}

function demoReply() {
  return `【演示解题思路】先明确题目条件和要求，再选择可用的知识点。
1. 列出已知条件，检查适用范围。
2. 写出中间步骤，并解释为什么使用这个方法。
3. 用边界或简单例子检验结果。
你可以补充自己的第一步推导，我会继续引导。演示回复为固定模板，不代表真实模型分析。`;
}

async function send(text = draft.value) {
  if (busy.value) return;
  const question = text.trim() || (confirmed.value ? recognized.value.trim() : '');
  if (!question) return;
  const heading =
    confirmed.value && recognized.value.trim()
      ? `题目图片已确认（${filename.value}）\n${recognized.value.trim()}\n\n${text.trim() || '这题该从哪里入手？'}`
      : question;
  messages.value.push({ id: crypto.randomUUID(), role: 'user', content: heading });
  draft.value = '';
  busy.value = true;
  clearFile();
  await nextTick();
  log.value?.scrollTo({ top: log.value.scrollHeight, behavior: 'smooth' });
  await new Promise((resolve) => setTimeout(resolve, 700));
  messages.value.push({ id: crypto.randomUUID(), role: 'assistant', content: demoReply() });
  busy.value = false;
  await nextTick();
  log.value?.scrollTo({ top: log.value.scrollHeight, behavior: 'smooth' });
}

function newChat() {
  speech.stop();
  messages.value = [{ id: crypto.randomUUID(), role: 'assistant', content: greeting }];
  draft.value = '';
  busy.value = false;
  clearFile();
}

onBeforeUnmount(() => {
  speech.stop();
  if (preview.value) URL.revokeObjectURL(preview.value);
});
</script>

<template>
  <section class="card chat">
    <header class="chat-head">
      <span class="chat-avatar"><AppIcon name="sparkles" :size="17" /></span>
      <div>
        <p class="chat-title">研途 AI</p>
        <p class="chat-sub">答疑会话 · 不会的题直接问，也可以拍下来</p>
      </div>
      <button class="text-btn" @click="newChat">新对话</button>
    </header>

    <div ref="log" class="messages" aria-live="polite" aria-relevant="additions">
      <div v-for="m in messages" :key="m.id" class="message" :class="m.role">
        <span class="message-avatar">
          <AppIcon v-if="m.role === 'assistant'" name="sparkles" :size="15" />
          <template v-else>我</template>
        </span>
        <div>
          <p>{{ m.content }}</p>
          <button
            v-if="m.role === 'assistant'"
            class="text-btn small"
            @click="speech.speak(m.content, 'zh-CN')"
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
        <p class="muted small">图片只在本机预览，还没有上传；请把题干核对一遍再发送。</p>
        <label class="attach-field">
          <span class="sr-only">题目文字</span>
          <textarea
            v-model="recognized"
            rows="2"
            maxlength="4000"
            placeholder="把图片里的题干录入这里，核对公式、选项与已知条件"
            :readonly="confirmed"
            @input="confirmed = false"
          ></textarea>
        </label>
        <button class="btn tiny" :disabled="!recognized.trim() || confirming" @click="confirmText">
          {{ confirmed ? '题干已确认' : '确认题干' }}
        </button>
      </div>
    </div>
    <p v-if="fileError" class="inline-error attach-error" role="alert">{{ fileError }}</p>

    <div v-if="prompts.length" class="chips">
      <button v-for="p in prompts" :key="p" class="chip" :disabled="busy" @click="send(p)">
        {{ p }}
      </button>
    </div>

    <form class="composer" @submit.prevent="send()">
      <input
        id="qa-file"
        class="sr-only"
        type="file"
        accept="image/jpeg,image/png,image/webp"
        aria-label="上传题目图片"
        @change="upload"
      />
      <div class="composer-box">
        <button type="button" class="icon-btn" aria-label="拍照搜题" title="拍照搜题" @click="pick">
          <AppIcon name="image" :size="17" />
        </button>
        <textarea
          v-model="draft"
          rows="1"
          maxlength="4000"
          aria-label="输入问题"
          placeholder="接着问：哪一步没懂，你的推导写到这里……"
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
        <button type="submit" class="btn send" :disabled="!draft.trim() && !confirmed">
          <AppIcon name="send" :size="15" />发送
        </button>
      </div>
    </form>
    <p class="chat-foot">AI 讲思路不直接给答案，回复可能出错，公式与依据请自己核对。</p>
  </section>
</template>

<style scoped>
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
.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 4px 20px 10px;
}
.chip {
  font-size: 11.5px;
  padding: 5px 11px;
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
