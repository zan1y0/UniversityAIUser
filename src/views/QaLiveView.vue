<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { ref } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { useJobTask } from '../composables/useJobTask';
import type { Conversation, QaMessage } from '../api/generated';

const subjectId = ref('');
const conversation = ref<Conversation | null>(null);
const messages = ref<QaMessage[]>([]);
const text = ref('');
const busy = ref(false);
const errorText = ref('');
const notice = ref('');

const fileInput = ref<HTMLInputElement | null>(null);
const previewUrl = ref('');
const uploadError = ref('');
const uploadBusy = ref(false);
const uploadedId = ref('');
const deleting = ref(false);
const pendingId = ref('');
const pendingVersion = ref(1);
const cancelling = ref(false);
let stopped = false;
const {
  errorText: recognizeError,
  notice: recognizeNotice,
  result: recognition,
  run: runRecognition,
  clear: clearRecognition,
} = useJobTask('recognition');

const statusText: Record<string, string> = {
  queued: '排队中',
  running: '生成中',
  completed: '已完成',
  failed: '失败',
  failed_retryable: '可重试',
  cancelled: '已取消',
};

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

async function pickImage(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  uploadError.value = '';
  if (!subjectId.value.trim()) {
    uploadError.value = '先填上面的学科 ID，再传图片。';
    return;
  }
  if (!file.type.startsWith('image/')) {
    uploadError.value = '只能传图片（jpg / png / webp）。';
    return;
  }
  uploadBusy.value = true;
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value);
  previewUrl.value = URL.createObjectURL(file);
  try {
    const form = new FormData();
    form.append('file', file);
    form.append('purpose', 'qaImage');
    const uploaded = (await execute('op006', { body: form }, { key: crypto.randomUUID() })) as {
      id: string;
    };
    uploadedId.value = uploaded.id;
    await runRecognition(
      'op038',
      { body: { fileId: uploaded.id, subjectId: subjectId.value.trim() } },
      {
        doing: '正在识别题目…',
        done: '识别完成，核对文字后再提问',
        fallback: '识别失败，换一张清晰一点的图试试',
      },
    );
  } catch (error) {
    uploadError.value = msg(error, '图片上传失败，请稍后重试');
  } finally {
    uploadBusy.value = false;
  }
}

function useRecognized() {
  if (!recognition.value) return;
  text.value = recognition.value.text;
  clearRecognition();
}

async function removeUpload() {
  if (!uploadedId.value) return;
  deleting.value = true;
  uploadError.value = '';
  try {
    await execute('op008', { path: { id: uploadedId.value } });
    uploadedId.value = '';
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value);
    previewUrl.value = '';
    clearRecognition();
  } catch (error) {
    uploadError.value = msg(error, '删除失败：识别结果正在引用这张图片，先清空识别结果再删');
  } finally {
    deleting.value = false;
  }
}

async function cancelGeneration() {
  if (!pendingId.value) return;
  cancelling.value = true;
  stopped = true;
  try {
    await execute('op042', {
      path: { id: pendingId.value },
      body: { version: pendingVersion.value },
    });
    notice.value = '已取消本次生成';
    pendingId.value = '';
    await loadMessages();
  } catch (error) {
    errorText.value = msg(error, '取消失败：回答可能已经生成完成');
  } finally {
    cancelling.value = false;
  }
}

async function loadMessages() {
  if (!conversation.value) return;
  const page = await execute('op040', {
    path: { id: conversation.value.id },
    query: { page: 1, pageSize: 50 },
  });
  messages.value = page.items;
}

async function send() {
  const question = text.value.trim();
  if (!question) return;
  if (!subjectId.value.trim()) {
    errorText.value = '请先填写学科 ID（来自练习或课程页的学科 UUID）';
    return;
  }
  busy.value = true;
  errorText.value = '';
  notice.value = '正在提交问题…';
  try {
    if (!conversation.value) {
      conversation.value = await execute(
        'op037',
        { body: { subjectId: subjectId.value.trim() } },
        { key: crypto.randomUUID() },
      );
    }
    const accepted = await execute(
      'op039',
      {
        path: { id: conversation.value.id },
        body: {
          subjectId: subjectId.value.trim(),
          text: question,
          requestId: crypto.randomUUID(),
          contextVersion: conversation.value.contextVersion,
        },
      },
      { key: crypto.randomUUID() },
    );
    notice.value = 'AI 正在整理思路…';
    text.value = '';
    stopped = false;
    pendingId.value = accepted.messageId;
    for (let i = 0; i < 20; i += 1) {
      const result = await execute('op041', { path: { id: accepted.messageId } });
      const message =
        (result as unknown as { message?: QaMessage }).message ?? (result as unknown as QaMessage);
      pendingVersion.value = message.version;
      if (message.status === 'completed') {
        notice.value = '';
        pendingId.value = '';
        await loadMessages();
        return;
      }
      if (message.status === 'cancelled') {
        notice.value = '已取消本次生成';
        pendingId.value = '';
        await loadMessages();
        return;
      }
      if (stopped) return;
      if (message.status === 'failed') throw new Error('答疑生成失败');
      await new Promise((resolve) => setTimeout(resolve, 1200));
    }
    notice.value = '回答仍在生成，稍后刷新';
    await loadMessages();
  } catch (error) {
    errorText.value = msg(error, '答疑失败，请稍后重试');
    notice.value = '';
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="dash-strip">
    <div class="strip-left">
      <span class="strip-dot"></span>AI 答疑<span class="strip-sep">·</span>引导式讲解
      <span class="strip-sep">·</span>{{ conversation ? '会话已建立' : '新会话' }}
    </div>
    <div class="strip-right">{{ notice || `${messages.length} 条消息` }}</div>
  </div>

  <div class="dash-kpi three">
    <div class="dash-kpi-item">
      <span>会话状态</span>
      <b class="dash-kpi-word">{{ conversation ? '进行中' : '未开始' }}</b>
      <em>{{
        conversation ? `上下文版本 v${conversation.contextVersion}` : '提第一个问题即创建'
      }}</em>
    </div>
    <div class="dash-kpi-item">
      <span>消息数</span>
      <b>{{ messages.length }}<small>条</small></b>
      <em>含提问与回答</em>
    </div>
    <div class="dash-kpi-item">
      <span>回答方式</span>
      <b class="dash-kpi-word">先思路后答案</b>
      <em>可连续追问</em>
    </div>
  </div>

  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '提问与解答' },
      { id: 'secondary', label: '解题建议' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>拍照识题</h2>
            <span class="muted small">{{ recognizeNotice }}</span>
          </div>
          <div class="dash-toolbar">
            <input
              ref="fileInput"
              type="file"
              accept="image/jpeg,image/png,image/webp"
              class="file-input"
              @change="pickImage"
            />
            <button class="btn secondary" :disabled="uploadBusy" @click="fileInput?.click()">
              {{ uploadBusy ? '识别中…' : '选一张题目照片' }}
            </button>
            <button
              v-if="uploadedId"
              class="btn secondary"
              :disabled="deleting"
              @click="removeUpload"
            >
              {{ deleting ? '删除中…' : '删除这张图' }}
            </button>
            <span class="muted small">图片只用于识别题干，确认文字后才会进入答疑。</span>
          </div>
          <p v-if="uploadError" class="dash-error">{{ uploadError }}</p>
          <p v-if="recognizeError" class="dash-error">{{ recognizeError }}</p>
          <div v-if="recognition" class="recognized">
            <img
              v-if="previewUrl"
              :src="previewUrl"
              alt="待识别的题目图片"
              class="recognized-img"
            />
            <textarea v-model="recognition.text" rows="4" class="recognized-text"></textarea>
            <p class="muted small">
              识别置信度 {{ Math.round(recognition.confidence * 100) }}%，有错字直接在这里改。
            </p>
            <button class="btn secondary" @click="useRecognized">确认，带入下面提问</button>
          </div>
        </section>
        <section class="card">
          <div class="card-heading">
            <h2>把问题说清楚</h2>
            <span class="muted small">{{ notice }}</span>
          </div>
          <label class="field">
            <span>学科 ID</span>
            <input v-model="subjectId" placeholder="学科 UUID（来自练习/课程页）" />
          </label>
          <label class="field">
            <span>题目或疑问</span>
            <textarea
              v-model="text"
              rows="4"
              placeholder="例如：求极限时什么时候可以用等价无穷小替换？"
            ></textarea>
          </label>
          <button class="btn" :disabled="busy || !text.trim()" @click="send">
            {{ busy ? '生成中…' : '提交问题' }}
          </button>
          <button
            v-if="pendingId"
            class="btn secondary"
            :disabled="cancelling"
            @click="cancelGeneration"
          >
            {{ cancelling ? '取消中…' : '取消生成' }}
          </button>
          <p v-if="errorText" class="dash-error">{{ errorText }}</p>
        </section>
        <section class="card">
          <div class="card-heading">
            <h2>对话记录</h2>
            <span class="muted small">{{ messages.length }} 条</span>
          </div>
          <div v-if="!messages.length" class="dash-empty">
            <h3>还没有对话</h3>
            <p>提交第一个问题后，这里会按时间列出提问与回答。</p>
          </div>
          <div v-else class="qa-thread">
            <div v-for="m in messages" :key="m.id" class="qa-msg" :class="m.role">
              <div class="qa-role">
                {{ m.role === 'user' ? '我' : '研途 AI' }}
                <span class="tag">{{ statusText[m.status] || m.status }}</span>
              </div>
              <p class="qa-text">{{ m.inputText }}</p>
            </div>
          </div>
        </section>
      </div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card rail-card">
          <div class="card-heading"><h2>从思路到理解</h2></div>
          <ol class="rail-steps">
            <li><b>先判断题型</b><span>题目在考哪个知识点。</span></li>
            <li><b>再给思路</b><span>先提示方法，不直接给答案。</span></li>
            <li><b>最后对照</b><span>自己写一遍再看完整解析。</span></li>
          </ol>
          <p class="muted small">同一个会话里可以连续追问，上下文会跟着累积。</p>
        </section>
        <section class="card rail-card">
          <div class="card-heading"><h2>下一步</h2></div>
          <RouterLink to="/practice" class="btn secondary block">去做同类题</RouterLink>
          <RouterLink to="/professional-courses" class="btn secondary block"
            >回专业课看考点</RouterLink
          >
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>

<style scoped>
.block {
  width: 100%;
  margin: 8px 0 0;
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.qa-thread {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 420px;
  overflow: auto;
}
.qa-msg {
  padding: 10px 12px;
  font-size: 12px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fff;
}
.qa-msg.assistant {
  background: #f8fafc;
}
.qa-role {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
  font-size: 11px;
  font-weight: 600;
  color: var(--c-accent);
}
.qa-text {
  margin: 0;
  line-height: 1.6;
  color: #374151;
  white-space: pre-wrap;
}
.file-input {
  display: none;
}
.recognized {
  margin-top: 10px;
  padding: 10px;
  background: var(--c-surface-soft);
  border: 1px solid var(--c-line-soft);
  border-radius: 10px;
}
.recognized-img {
  width: 100%;
  max-height: 200px;
  margin-bottom: 8px;
  object-fit: contain;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
}
.recognized-text {
  width: 100%;
  padding: 8px 10px;
  font-family: inherit;
  font-size: 12.5px;
  line-height: 1.7;
  color: #1f2937;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  resize: vertical;
}
</style>
