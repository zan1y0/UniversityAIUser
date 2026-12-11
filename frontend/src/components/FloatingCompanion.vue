<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, nextTick, ref } from 'vue';
import { Camera, Mail, ArrowUp, Volume2, X, Aperture, Settings } from 'lucide-vue-next';
import { backend } from '../api/backend';
import { execute, waitJob } from '../api/contract';
import { useAppStore } from '../stores/app';
import { useSpeech } from '../composables/useSpeech';
import { studyModes, type StudyMode } from '../api/study-supervision';
import SupervisionPanel from './SupervisionPanel.vue';
const app = useAppStore(),
  open = ref(false),
  blink = ref(false),
  busy = ref(false),
  busyText = ref('正在发送…'),
  draft = ref(''),
  error = ref('');
const size = 82,
  x = ref(0),
  y = ref(0),
  width = ref(innerWidth),
  height = ref(innerHeight);
const panel = computed(() => ({
  left:
    Math.max(8, Math.min(x.value + size - 540, width.value - Math.min(540, width.value - 16) - 8)) +
    'px',
  ...(y.value > height.value / 2
    ? { bottom: height.value - y.value + 6 + 'px' }
    : { top: y.value + size + 6 + 'px' }),
  maxHeight:
    Math.max(100, (y.value > height.value / 2 ? y.value : height.value - y.value - size) - 16) +
    'px',
}));
let positioned = false;
function position(a: number, b: number) {
  x.value = Math.max(4, Math.min(a, width.value - size - 4));
  y.value = Math.max(4, Math.min(b, height.value - size - 4));
}
function resize() {
  width.value = innerWidth;
  height.value = innerHeight;
  position(
    positioned ? x.value : innerWidth - size - 20,
    positioned ? y.value : innerHeight - size - 22,
  );
}
let gesture: { id: number; a: number; b: number; sx: number; sy: number } | undefined,
  dragged = false;
function down(e: PointerEvent) {
  if (!e.isPrimary || e.button !== 0) return;
  dragged = false;
  gesture = { id: e.pointerId, a: e.clientX, b: e.clientY, sx: x.value, sy: y.value };
  (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
}
function move(e: PointerEvent) {
  if (gesture?.id !== e.pointerId || !gesture) return;
  const dx = e.clientX - gesture.a,
    dy = e.clientY - gesture.b;
  if (Math.hypot(dx, dy) > 5) dragged = true;
  if (dragged) {
    positioned = true;
    position(gesture.sx + dx, gesture.sy + dy);
  }
}
let timer: ReturnType<typeof setTimeout>;
function toggle(e: MouseEvent) {
  if (dragged && e.detail) {
    dragged = false;
    return;
  }
  open.value = !open.value;
  blink.value = true;
  clearTimeout(timer);
  timer = setTimeout(() => (blink.value = false), 300);
  if (!open.value) {
    speech.stop();
    stopCamera();
  }
}
type Attachment = { file: File; url: string; id?: string };
type Message = { who: string; text: string; attachments?: Attachment[] };
const contextId = crypto.randomUUID(),
  cancel = new AbortController(),
  messages = ref<Message[]>([]),
  log = ref<HTMLElement>();
const speech = useSpeech((text) => {
  draft.value = (draft.value + ' ' + text).trim().slice(0, 4000);
});
const settingsOpen = ref(false);
const studyMode = ref<StudyMode>('GENTLE');
const reminderCount = ref(0);
const studyMotion = ref<StudyMode>();
let motionTimer: ReturnType<typeof setTimeout>;
function supervisionStatus(mode: StudyMode, count: number) {
  studyMode.value = mode;
  if (count > reminderCount.value && open.value) log.value?.scrollTo(0, 0);
  reminderCount.value = count;
}
function animateStudy(mode: StudyMode) {
  clearTimeout(motionTimer);
  studyMotion.value = mode;
  motionTimer = setTimeout(() => (studyMotion.value = undefined), 560);
}
function showSettings(show: boolean) {
  settingsOpen.value = show;
  if (show) void nextTick(() => log.value?.scrollTo(0, 0));
}
const files = ref<Attachment[]>([]),
  video = ref<HTMLVideoElement>(),
  cameraOpen = ref(false);
let stream: MediaStream | undefined,
  cameraVersion = 0;
function stopCamera() {
  cameraVersion++;
  stream?.getTracks().forEach((track) => track.stop());
  stream = undefined;
  cameraOpen.value = false;
}
function add(file: File) {
  if (!file.size || file.size > 10485760) {
    error.value = '请选择非空且不超过 10 MiB 的文件';
    return;
  }
  files.value.push({ file, url: URL.createObjectURL(file) });
}
function remove(i: number) {
  const item = files.value.splice(i, 1)[0];
  if (item) URL.revokeObjectURL(item.url);
}
function select(e: Event) {
  error.value = '';
  const el = e.target as HTMLInputElement;
  Array.from(el.files || []).forEach(add);
  el.value = '';
}
async function startCamera() {
  if (cameraOpen.value) {
    stopCamera();
    return;
  }
  error.value = '';
  const version = ++cameraVersion;
  cameraOpen.value = true;
  try {
    const media = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: 'environment' },
      audio: false,
    });
    if (version !== cameraVersion) {
      media.getTracks().forEach((t) => t.stop());
      return;
    }
    stream = media;
    await nextTick();
    if (video.value) video.value.srcObject = media;
  } catch {
    if (version === cameraVersion) {
      stopCamera();
      error.value = '未能打开相机，请检查摄像头权限，或用信封选择照片。';
    }
  }
}
function capture() {
  const v = video.value;
  if (!v?.videoWidth) return;
  const c = document.createElement('canvas');
  c.width = v.videoWidth;
  c.height = v.videoHeight;
  c.getContext('2d')?.drawImage(v, 0, 0);
  c.toBlob(
    (blob) => {
      if (blob && !cancel.signal.aborted)
        add(new File([blob], '拍照-' + Date.now() + '.jpg', { type: 'image/jpeg' }));
    },
    'image/jpeg',
    0.88,
  );
  stopCamera();
}
async function send() {
  const text = draft.value.trim(),
    attachments = [...files.value];
  if ((!text && !attachments.length) || busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    const history = messages.value
      .slice(-6)
      .map((m) => m.who + '：' + m.text)
      .join('\n');
    messages.value.push({ who: '我', text, attachments });
    files.value = [];
    draft.value = '';
    await nextTick();
    log.value?.scrollTo(0, log.value.scrollHeight);
    const image = attachments.find((a) => a.file.type.startsWith('image/'));
    let recognized = '';
    if (app.mode === 'live' && image) {
      busyText.value = '正在识别图片中的题目…';
      const form = new FormData();
      form.append('file', image.file);
      form.append('purpose', 'qaImage');
      const uploaded = await execute(
        'op006',
        { body: form },
        { key: crypto.randomUUID(), signal: cancel.signal },
      );
      const accepted = await execute(
        'op038',
        { body: { fileId: uploaded.id } },
        { key: crypto.randomUUID(), signal: cancel.signal },
      );
      const result = await waitJob(accepted.jobId, cancel.signal);
      recognized = result && result.kind === 'recognition' ? (result.text ?? '').trim() : '';
    }
    if (!text) {
      if (app.mode === 'live' && recognized) {
        busyText.value = '正在整理答案与解析…';
        const reply = await backend.avatarChat(
          `我发来的图片里是一道题：${recognized}\n请直接给出这道题的答案和解析：先给结论，再分步骤说明依据，最后加一句易错提醒。不要说无法查看图片。`,
          contextId,
          cancel.signal,
        );
        messages.value.push({ who: '研小途', text: reply });
        return;
      }
      messages.value.push({
        who: '研小途',
        text: app.mode === 'live'
          ? '图片我收到了，但没读出里面的题目。换一张更清晰的图，或把题目用文字发给我。'
          : '演示模式不会识别图片内容。把题目用文字发给我，我会按步骤讲思路。',
      });
      return;
    }
    let reply = '演示回复：我们先选一个今天能完成的小目标吧。';
    if (app.mode === 'live') {
      const ask = recognized ? `${text}\n\n（附图片题目：${recognized}）` : text;
      const room = 4000 - ask.length - 8;
      const input = history && room > 0 ? history.slice(-room) + '\n当前问题：' + ask : ask;
      reply = await backend.avatarChat(input, contextId, cancel.signal);
    }
    messages.value.push({ who: '研小途', text: reply });
  } catch (e) {
    if (!cancel.signal.aborted) error.value = e instanceof Error ? e.message : '发送失败';
  } finally {
    busy.value = false;
    busyText.value = '正在发送…';
    await nextTick();
    log.value?.scrollTo(0, log.value.scrollHeight);
  }
}
onBeforeUnmount(() => {
  stopCamera();
  for (const item of [...files.value, ...messages.value.flatMap((m) => m.attachments || [])])
    URL.revokeObjectURL(item.url);
});
onMounted(() => {
  resize();
  window.addEventListener('resize', resize);
});
onBeforeUnmount(() => {
  clearTimeout(timer);
  clearTimeout(motionTimer);
  cancel.abort();
  window.removeEventListener('resize', resize);
});
</script>
<template>
  <button
    class="orb"
    :class="{ awake: open, blink }"
    :data-study-motion="studyMotion"
    :style="{ left: x + 'px', top: y + 'px' }"
    :aria-expanded="open"
    :aria-description="reminderCount ? '有 ' + reminderCount + ' 项督学提醒' : undefined"
    aria-label="研小途，切换对话"
    @pointerdown="down"
    @pointermove="move"
    @pointerup="gesture = undefined"
    @pointercancel="gesture = undefined"
    @click="toggle"
  >
    <svg viewBox="0 0 120 120" aria-hidden="true">
      <defs>
        <radialGradient id="shell" cx=".32" cy=".22" r=".85">
          <stop stop-color="white" />
          <stop offset=".5" stop-color="#F3F4F6" />
          <stop offset=".78" stop-color="#9CA3AF" />
          <stop offset="1" stop-color="#4B5563" />
        </radialGradient>
        <linearGradient id="visor" x2=".8" y2="1">
          <stop stop-color="#4c9caa" />
          <stop offset=".4" stop-color="#111827" />
          <stop offset="1" stop-color="#091123" />
        </linearGradient>
      </defs>
      <circle cx="60" cy="60" r="54" fill="url(#shell)" stroke="#9da6b2" />
      <path d="M39 14 Q55 9 73 15 L66 21 Q53 23 39 20Z" fill="#D1D5DB" stroke="#7de7ec" />
      <path
        d="M13 45 Q22 23 55 25 Q82 26 94 49 Q107 77 81 89 Q53 103 24 85 Q5 73 13 45Z"
        fill="url(#visor)"
        stroke="#6B7280"
        stroke-width="2"
      />
      <path d="M20 48 Q28 31 47 31" fill="none" stroke="#b8d4ee" opacity=".45" stroke-width="3" />
      <g class="eyes">
        <ellipse cx="34" cy="53" rx="6" ry="10" />
        <ellipse cx="65" cy="58" rx="8" ry="11" />
      </g>
      <path
        d="M40 72 Q46 78 53 73"
        class="smile"
        fill="none"
        stroke-width="2.5"
        stroke-linecap="round"
      />
      <ellipse cx="101" cy="67" rx="12" ry="20" fill="url(#shell)" stroke="#6B7280" />
      <ellipse cx="102" cy="67" rx="8" ry="15" fill="#6B7280" stroke="#88f5ff" stroke-width="2" />
      <path d="M42 104 Q64 112 84 98" fill="none" stroke="#8af8ff" />
    </svg>
    <span v-if="reminderCount" class="reminder-count" aria-hidden="true">{{ reminderCount }}</span>
  </button>
  <section v-show="open" class="orb-panel" :style="panel" aria-label="研小途对话">
    <header>
      <span class="dot"></span><strong>研小途</strong
      ><small class="mode-badge" :data-mode="studyMode">{{ studyModes[studyMode].label }}</small
      ><button
        aria-label="收起对话"
        @click="
          open = false;
          speech.stop();
          stopCamera();
        "
      >
        <X :size="18" />
      </button>
    </header>
    <div ref="log" class="orb-log" aria-live="polite">
      <SupervisionPanel
        :demo="app.mode === 'demo'"
        :settings="settingsOpen"
        :open="open"
        @status="supervisionStatus"
        @motion="animateStudy"
        @speak="speech.speak"
        @show-tasks="showSettings(true)"
      />
      <p v-if="!messages.length" class="welcome">今天想先完成什么小目标？</p>
      <article v-for="(m, i) in messages" :key="i" :class="{ mine: m.who === '我' }">
        <small>{{ m.who }}</small>
        <div class="bubble">
          {{ m.text
          }}<a
            v-for="item in m.attachments"
            :key="item.url"
            :href="item.url"
            :download="item.file.name"
            ><Mail :size="15" /> {{ item.file.name }}</a
          >
        </div>
        <button v-if="m.who === '研小途'" aria-label="朗读回复" @click="speech.speak(m.text)">
          <Volume2 :size="15" />
        </button>
      </article>
      <p v-if="busy">{{ busyText }}</p>
    </div>
    <div class="composer">
      <div v-if="cameraOpen" class="preview">
        <video ref="video" autoplay playsinline muted /><button @click="capture">
          <Aperture :size="17" /> 拍摄</button
        ><button @click="stopCamera">取消</button>
      </div>
      <small v-if="error || speech.error.value" role="alert">{{
        error || speech.error.value
      }}</small>
      <small v-if="files.length"
        >研小途只读文字，附件不会上传；读图请用「AI 答疑」的拍照搜题。</small
      >
      <div class="chips">
        <span v-for="(item, i) in files" :key="item.url"
          >{{ item.file.name }}
          <button :disabled="busy" aria-label="移除附件" @click="remove(i)"><X :size="14" /></button
        ></span>
      </div>
      <textarea
        v-model="draft"
        :disabled="busy"
        maxlength="4000"
        rows="2"
        aria-label="给研小途发送消息"
        placeholder="给研小途发送消息…"
        @keydown.ctrl.enter.prevent="send"
      />
      <div class="tools">
        <button class="pill" :disabled="busy" :aria-pressed="cameraOpen" @click="startCamera">
          <Camera :size="18" />拍照
        </button>
        <button
          class="pill"
          type="button"
          :aria-expanded="settingsOpen"
          @click="showSettings(!settingsOpen)"
        >
          <Settings :size="18" />设置
        </button>
        <label class="mail" title="添加文件或图片"
          ><Mail :size="21" /><input
            type="file"
            aria-label="添加文件或图片"
            multiple
            :disabled="busy"
            @change="select"
        /></label>
        <button
          class="send"
          aria-label="发送"
          title="发送"
          :disabled="busy || (!draft.trim() && !files.length)"
          @click="send"
        >
          <ArrowUp :size="21" />
        </button>
      </div>
    </div>
  </section>
</template>
<style scoped>
.orb {
  position: fixed;
  z-index: 1001;
  width: 82px;
  height: 82px;
  padding: 0;
  border: 0;
  background: transparent;
  touch-action: none;
  user-select: none;
  cursor: grab;
  filter: drop-shadow(0 5px 5px #10233a42);
}
.orb:active {
  cursor: grabbing;
}
.orb svg {
  display: block;
  width: 100%;
  pointer-events: none;
}
.reminder-count {
  position: absolute;
  top: 5px;
  right: 2px;
  min-width: 21px;
  padding: 2px 4px;
  border-radius: 12px;
  background: #fef3c7;
  color: #92400e;
  font-weight: 700;
}
.orb-panel .mode-badge {
  padding: 3px 9px;
  border-radius: 12px;
  color: var(--c-accent-dark);
  background: var(--c-accent-soft);
}
.orb-panel .mode-badge[data-mode='SCHOLAR'] {
  color: var(--c-accent);
  background: var(--c-accent-soft);
}
.orb-panel .mode-badge[data-mode='STRICT'] {
  color: #92400e;
  background: #fef3c7;
}
@media (prefers-reduced-motion: no-preference) {
  .orb[data-study-motion='SCHOLAR'] svg {
    animation: study-guide 0.55s ease;
  }
  .orb[data-study-motion='GENTLE'] svg {
    animation: study-nod 0.55s ease;
  }
  .orb[data-study-motion='STRICT'] svg {
    animation: study-prompt 0.55s ease;
  }
}
@keyframes study-guide {
  45% {
    transform: translateX(-4px) rotate(-7deg);
  }
}
@keyframes study-nod {
  45% {
    transform: translateY(3px) scaleY(0.95);
  }
}
@keyframes study-prompt {
  35% {
    transform: translateY(-5px);
  }
}
.eyes {
  fill: #6b7280;
  transform-box: fill-box;
  transform-origin: center;
}
.smile {
  stroke: #6b7280;
}
.awake .eyes {
  fill: #69fbff;
  filter: drop-shadow(0 0 3px #00dfff);
}
.awake .smile {
  stroke: #66efff;
}
.blink .eyes {
  animation: orb-blink 0.28s ease;
}
@keyframes orb-blink {
  50% {
    transform: scaleY(0.09);
  }
}
.orb-panel {
  position: fixed;
  z-index: 1000;
  box-sizing: border-box;
  width: min(540px, calc(100vw - 16px));
  height: min(570px, 72dvh);
  display: flex;
  flex-direction: column;
  overflow: auto;
  background: #fff;
  color: #1f2937;
  border: 1px solid #e5e7eb;
  border-radius: 24px;
  box-shadow: 0 16px 64px #223a5a26;
  font-size: 15px;
}
.orb-panel header,
.tools,
.orb-panel button,
.mail,
.bubble a {
  display: flex;
  align-items: center;
}
.orb-panel header {
  gap: 10px;
  padding: 18px 22px;
  border-bottom: 1px solid #f3f4f6;
}
.dot {
  width: 9px;
  height: 9px;
  background: #3abbb7;
  border-radius: 50%;
}
.orb-panel small {
  color: #4b5563;
}
.orb-panel button,
.mail {
  border: 0;
  background: transparent;
  color: inherit;
  cursor: pointer;
  justify-content: center;
  gap: 6px;
}
.orb-panel header button,
.mail {
  margin-left: auto;
}
.orb-panel header button,
.mail,
.send {
  width: 38px;
  height: 38px;
  border-radius: 50%;
}
.orb-log {
  flex: 1 1 auto;
  min-height: 60px;
  overflow: auto;
  padding: 18px 24px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.welcome {
  margin: auto;
  color: #6b7280;
}
.orb-log article {
  display: flex;
  align-items: flex-start;
  flex-direction: column;
  gap: 5px;
  max-width: 83%;
  align-self: flex-start;
}
.orb-log article.mine {
  align-self: flex-end;
  align-items: flex-end;
}
.bubble {
  background: #f9fafb;
  border-radius: 4px 16px 16px;
  padding: 10px 14px;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-width: 100%;
}
.mine .bubble {
  background: var(--c-accent-soft);
  border-radius: 16px 4px 16px 16px;
}
.bubble a {
  gap: 6px;
  overflow-wrap: anywhere;
  color: var(--c-accent);
}
.composer {
  margin: 8px 16px 16px;
  padding: 14px;
  border: 1px solid #e5e7eb;
  border-radius: 20px;
  box-shadow: 0 3px 12px #1e345709;
  flex: none;
}
.composer textarea {
  box-sizing: border-box;
  width: 100%;
  border: 0;
  background: transparent;
  resize: none;
  font: inherit;
  line-height: 1.55;
  outline: 0;
  padding: 3px 4px 10px;
}
.composer:focus-within {
  border-color: var(--c-accent-ring);
}
.tools {
  gap: 8px;
  flex-wrap: wrap;
}
.tools .pill {
  flex-shrink: 0;
}
.tools .pill {
  border: 1px solid var(--c-accent-border-soft);
  color: var(--c-accent-dark);
  background: var(--c-accent-soft);
  border-radius: 24px;
  padding: 7px 12px;
}
.tools .pill[aria-pressed='true'] {
  background: var(--c-accent-border-soft);
}
.mail {
  position: relative;
}
.mail input {
  position: absolute;
  inset: 0;
  opacity: 0;
  width: 100%;
  cursor: pointer;
}
.mail:focus-within {
  outline: 2px solid var(--c-chart);
}
.tools .send {
  background: var(--c-accent);
  color: white;
}
.send:disabled {
  opacity: 0.48;
}
.chips span {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  overflow-wrap: anywhere;
  font-size: 12px;
  padding: 4px;
  background: #f9fafb;
}
.preview video {
  width: 100%;
  max-height: 125px;
  background: #111827;
}
.preview button {
  display: inline-flex;
}
.composer small[role='alert'] {
  display: block;
  color: #b91c1c;
  margin-bottom: 8px;
}
</style>
