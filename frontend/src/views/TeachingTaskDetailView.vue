<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { onBeforeRouteLeave, useRoute } from 'vue-router';
import { teaching } from '../api/teaching';
import { uploadFile } from '../api/upload';
import { downloadStoredFile } from '../api/download';
import { downloadResumable } from '../api/resumable';
import { ApiError } from '../api/errors';
import { useAppStore } from '../stores/app';
import { useTransfersStore } from '../stores/transfers';
import type { TeachingTask } from '../api/generated';

const route = useRoute();
const app = useAppStore();
const transfers = useTransfersStore();
const id = String(route.params.id);
const draftKey = `teaching-answer:${app.user?.id}:${id}`;
const task = ref<TeachingTask>();
const teacher = ref('');
const classroom = ref('');
const loading = ref(true);
const loadError = ref('');
const error = ref('');
const answer = ref('');
const selected = ref<File>();
const storedId = ref('');
const busy = ref(false);
const progress = ref(0);
const preview = ref('');
const localImage = ref('');
const now = ref(Date.now());
const timer = window.setInterval(() => (now.value = Date.now()), 1000);
const has = (permission: string) => app.user?.permissions?.includes(permission) === true;
const canSubmit = computed(
  () =>
    task.value?.status === 'pending' && task.value.requiresSubmission && has('student:task:submit'),
);
const canComplete = computed(
  () =>
    task.value?.status === 'pending' &&
    !task.value.requiresSubmission &&
    has('student:task:complete'),
);
const statuses = {
  pending: '待完成',
  submitted: '等待老师批改',
  graded: '已批改',
  completed: '已完成',
  cancelled: '已取消',
};
const overdue = computed(() => !!task.value && new Date(task.value.deadline).getTime() < now.value);
const remaining = computed(() => {
  if (!task.value) return '';
  const minutes = Math.max(
    0,
    Math.ceil((new Date(task.value.deadline).getTime() - now.value) / 60000),
  );
  return `${Math.floor(minutes / 1440)}天 ${Math.floor((minutes % 1440) / 60)}小时 ${minutes % 60}分钟`;
});
const formatTime = (value: string) => new Date(value).toLocaleString('zh-CN');
const formatSize = (size: number) =>
  size >= 1048576 ? `${(size / 1048576).toFixed(2)} MiB` : `${(size / 1024).toFixed(1)} KiB`;
const imageTypes: Record<string, string> = {
  png: 'image/png',
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  gif: 'image/gif',
  webp: 'image/webp',
  bmp: 'image/bmp',
  avif: 'image/avif',
};
const imageType = (name: string) => imageTypes[name.split('.').pop()?.toLowerCase() || ''];
const imageFile = (name: string) => Boolean(imageType(name));
const message = (failure: unknown) =>
  failure instanceof Error ? failure.message : '操作失败，请重试';
const attachmentOperation = (attachmentId?: string) => (attachmentId ? 'op907' : 'op112');
const attachmentInput = (attachmentId?: string) => ({
  path: { id, ...(attachmentId ? { attachmentId } : {}) },
});

async function load() {
  loading.value = true;
  loadError.value = '';
  try {
    task.value = await teaching.studentTask(id);
    const [teachers, classes] = await Promise.allSettled([
      teaching.teachers(),
      teaching.studentClasses(),
    ]);
    if (teachers.status === 'fulfilled')
      teacher.value =
        teachers.value.items.find((item) => item.id === task.value?.teacherId)?.displayName || '';
    if (classes.status === 'fulfilled')
      classroom.value =
        classes.value.items.find((item) => item.id === task.value?.classId)?.name || '';
    if (canSubmit.value) {
      try {
        answer.value = localStorage.getItem(draftKey) || '';
      } catch {
        /* 浏览器存储不可用 */
      }
    }
  } catch (failure) {
    loadError.value =
      failure instanceof ApiError && failure.status === 404
        ? '任务不存在或无权访问'
        : failure instanceof ApiError && failure.status === 403
          ? '无访问权限'
          : message(failure);
  } finally {
    loading.value = false;
  }
}
watch(answer, (value) => {
  if (!canSubmit.value) return;
  try {
    localStorage.setItem(draftKey, value);
  } catch {
    /* 浏览器存储不可用 */
  }
});
function clearFile() {
  if (localImage.value) URL.revokeObjectURL(localImage.value);
  localImage.value = '';
  selected.value = undefined;
  storedId.value = '';
  progress.value = 0;
}
function choose(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  error.value = '';
  if (!file.size || file.size > 300 * 1024 * 1024) {
    error.value = '附件不能为空且不能超过 300 MiB';
    return;
  }
  clearFile();
  selected.value = file;
  if (imageFile(file.name)) localImage.value = URL.createObjectURL(file);
}
function closePreview() {
  if (preview.value && preview.value !== localImage.value) URL.revokeObjectURL(preview.value);
  preview.value = '';
}
async function download(name: string, attachmentId?: string) {
  try {
    await transfers.download(name, ({ signal, report }) =>
      downloadStoredFile(attachmentOperation(attachmentId), attachmentInput(attachmentId), {
        name,
        signal,
        onProgress: report,
      }),
    );
  } catch (failure) {
    error.value = message(failure);
  }
}
async function previewFile(name: string, attachmentId?: string) {
  error.value = '';
  try {
    const result = await transfers.download(name, ({ signal, report }) =>
      downloadResumable(attachmentOperation(attachmentId), attachmentInput(attachmentId), {
        signal,
        onProgress: report,
        fallbackName: name,
      }),
    );
    if (result.blob) {
      closePreview();
      preview.value = URL.createObjectURL(new Blob([result.blob], { type: imageType(name) }));
    }
  } catch (failure) {
    error.value = message(failure);
  }
}
async function submit() {
  if (!canSubmit.value || !task.value || busy.value) return;
  if (!answer.value.trim() && !selected.value) {
    error.value = '请输入答案或选择附件';
    return;
  }
  if (
    !window.confirm(overdue.value ? '任务已逾期，确认补交作业？' : '确认提交作业？提交后无法修改。')
  )
    return;
  busy.value = true;
  error.value = '';
  try {
    if (selected.value && !storedId.value) {
      const file = selected.value;
      const stored = await transfers.upload(file.name, ({ signal, report }) =>
        uploadFile(file, {
          purpose: 'attachment',
          signal,
          onProgress: (value) => {
            report(value);
            progress.value = value.ratio;
          },
        }),
      );
      storedId.value = stored.id;
    }
    const { id, version } = task.value;
    task.value = storedId.value
      ? await teaching.submitAttachment(id, version, answer.value.trim(), {
          fileId: storedId.value,
        })
      : await teaching.submit(id, version, answer.value.trim());
    try {
      localStorage.removeItem(draftKey);
    } catch {
      /* 浏览器存储不可用 */
    }
    closePreview();
    clearFile();
    answer.value = '';
    app.notify('作业已提交');
  } catch (failure) {
    error.value = message(failure);
  } finally {
    busy.value = false;
  }
}
async function complete() {
  if (!canComplete.value || !task.value || busy.value || !window.confirm('确认标记任务为已完成？'))
    return;
  busy.value = true;
  error.value = '';
  try {
    task.value = await teaching.complete(id, task.value.version);
    app.notify('任务已完成');
  } catch (failure) {
    error.value = message(failure);
  } finally {
    busy.value = false;
  }
}
onBeforeRouteLeave(() => !busy.value);
onMounted(load);
onUnmounted(() => {
  window.clearInterval(timer);
  closePreview();
  clearFile();
});
</script>

<template>
  <main class="task-detail">
    <RouterLink class="btn" to="/teaching">← 返回任务列表</RouterLink>
    <section v-if="loading" class="detail-panel" aria-live="polite">正在加载任务…</section>
    <section v-else-if="loadError" class="detail-panel" role="alert">
      <h2>{{ loadError }}</h2>
      <button class="btn" @click="load">重新加载</button>
    </section>
    <template v-else-if="task">
      <section class="detail-panel">
        <div class="heading">
          <h1>{{ task.title }}</h1>
          <span class="status">{{
            task.status === 'pending' && task.requiresSubmission ? '待提交' : statuses[task.status]
          }}</span>
        </div>
        <dl class="metadata">
          <div>
            <dt>发布老师</dt>
            <dd>{{ teacher || '指导老师' }}</dd>
          </div>
          <div>
            <dt>所属班级</dt>
            <dd>{{ classroom || (task.classId ? '班级任务' : '个人任务') }}</dd>
          </div>
          <div>
            <dt>发布时间</dt>
            <dd>{{ formatTime(task.createdAt) }}</dd>
          </div>
          <div>
            <dt>截止时间</dt>
            <dd>{{ formatTime(task.deadline) }}</dd>
          </div>
        </dl>
        <p v-if="task.status === 'pending'" :class="overdue ? 'inline-error' : 'muted'">
          {{ overdue ? '任务已逾期，仍可补交或完成。' : '剩余 ' + remaining }}
        </p>
        <p v-if="task.status === 'pending' && !task.requiresSubmission" class="muted">
          老师将本任务设置为无需提交作业，完成后点击下方「标记完成」即可。
        </p>
        <h3>任务说明</h3>
        <p class="preserve">{{ task.description || '暂无任务说明' }}</p>
        <template v-if="task.assignment"
          ><h3>作业内容</h3>
          <p class="preserve">{{ task.assignment }}</p></template
        >
        <template v-if="task.attachments?.length">
          <h3>老师上传的附件</h3>
          <div v-for="item in task.attachments" :key="item.id" class="attachment">
            <span>{{ item.fileName }} · {{ formatSize(item.sizeBytes) }}</span>
            <button
              v-if="imageFile(item.fileName)"
              class="btn"
              @click="previewFile(item.fileName, item.id)"
            >
              预览
            </button>
            <button class="btn" @click="download(item.fileName, item.id)">下载</button>
          </div>
        </template>
      </section>
      <section v-if="canSubmit || task.submission" class="detail-panel">
        <h2>我的作答</h2>
        <template v-if="canSubmit">
          <label for="answer">文字回答</label>
          <textarea
            id="answer"
            v-model="answer"
            maxlength="5000"
            rows="10"
            :disabled="busy"
            placeholder="请输入作业答案…"
          ></textarea>
          <p class="muted count">{{ answer.length }} / 5000</p>
          <h3>作业附件</h3>
          <p class="muted">支持单个文件或图片，最大 300 MiB，超过 8 MiB 自动分片。</p>
          <div class="actions">
            <label class="btn file-picker"
              >{{ selected ? '替换文件 / 相册' : '选择文件 / 相册'
              }}<input type="file" :disabled="busy" @change="choose"
            /></label>
            <label class="btn file-picker"
              >拍照<input
                type="file"
                accept="image/*"
                capture="environment"
                :disabled="busy"
                @change="choose"
            /></label>
          </div>
          <div v-if="selected" class="attachment">
            <button
              v-if="localImage"
              class="thumbnail"
              type="button"
              aria-label="放大预览所选图片"
              @click="preview = localImage"
            >
              <img :src="localImage" alt="所选图片预览" />
            </button>
            <span>{{ selected.name }} · {{ formatSize(selected.size) }}</span>
            <progress v-if="busy || progress" :value="progress" max="1" />
            <span v-if="busy || progress">{{ Math.round(progress * 100) }}%</span>
            <button class="btn" :disabled="busy" @click="clearFile">移除</button>
          </div>
        </template>
        <template v-else-if="task.submission">
          <p class="muted">
            提交于 {{ formatTime(task.submission.submittedAt) }}
            {{
              new Date(task.submission.submittedAt) > new Date(task.deadline) ? ' · 逾期提交' : ''
            }}
          </p>
          <p class="preserve">{{ task.submission.content || '仅提交附件' }}</p>
          <div v-if="task.submission.attachment" class="attachment">
            <span
              >{{ task.submission.attachment.fileName }} ·
              {{ formatSize(task.submission.attachment.sizeBytes) }}</span
            >
            <button
              v-if="imageFile(task.submission.attachment.fileName)"
              class="btn"
              @click="previewFile(task.submission.attachment.fileName)"
            >
              预览
            </button>
            <button class="btn" @click="download(task.submission.attachment.fileName)">下载</button>
          </div>
          <p v-if="task.status === 'submitted'">等待老师批改。</p>
          <template v-if="task.status === 'graded'">
            <h3>成绩 {{ task.submission.score }} / 100</h3>
            <p class="preserve">教师评语：{{ task.submission.feedback || '暂无评语' }}</p>
          </template>
        </template>
      </section>
      <section
        v-if="task.status === 'completed' || task.status === 'cancelled'"
        class="detail-panel"
      >
        <p>
          {{ task.status === 'completed' ? '任务已完成' : '任务已取消'
          }}<template v-if="task.completedAt"> · {{ formatTime(task.completedAt) }}</template>
        </p>
      </section>
      <p v-if="error" class="inline-error" role="alert">{{ error }}</p>
      <div class="actions footer-actions">
        <RouterLink class="btn" to="/teaching">返回任务列表</RouterLink>
        <button v-if="canSubmit" class="btn primary" :disabled="busy" @click="submit">
          {{ busy ? '正在提交…' : error && selected ? '重试提交作业' : '提交作业' }}
        </button>
        <button v-else-if="canComplete" class="btn primary" :disabled="busy" @click="complete">
          {{ busy ? '处理中…' : '标记完成' }}
        </button>
      </div>
    </template>
    <div
      v-if="preview"
      class="preview-overlay"
      role="dialog"
      aria-modal="true"
      aria-label="图片预览"
      @click.self="closePreview"
      @keydown.esc="closePreview"
    >
      <button class="btn" @click="closePreview">关闭预览</button
      ><img :src="preview" alt="附件图片" />
    </div>
  </main>
</template>

<style scoped>
.task-detail {
  display: grid;
  gap: 20px;
  max-width: 1050px;
  margin: 0 auto;
}
.task-detail > .btn {
  justify-self: start;
  width: fit-content;
}
.detail-panel {
  background: #fdfbf8;
  border: 1px solid #e9e0d7;
  border-radius: 20px;
  padding: 26px;
  box-shadow: 0 10px 25px #6a49300b;
  overflow-wrap: anywhere;
}
.heading,
.actions,
.attachment {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.heading {
  justify-content: space-between;
}
.heading h1,
h2 {
  margin: 0 0 14px;
}
.status {
  background: #f2e9e0;
  color: #914e33;
  border-radius: 20px;
  padding: 6px 14px;
}
.metadata {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.metadata dt {
  color: #78716c;
  font-size: 13px;
}
.metadata dd {
  margin: 4px 0;
}
.preserve {
  white-space: pre-wrap;
  line-height: 1.7;
}
textarea {
  display: block;
  width: 100%;
  resize: vertical;
  min-height: 220px;
  padding: 14px;
  font: inherit;
  border: 1px solid #dfd4cd;
  border-radius: 12px;
  background: white;
  margin-top: 10px;
}
.count {
  text-align: right;
}
.file-picker {
  cursor: pointer;
  position: relative;
  overflow: hidden;
}
.file-picker input {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
  width: 100%;
}
.attachment {
  margin-top: 12px;
  padding: 12px;
  border: 1px solid #e9e0d7;
  border-radius: 12px;
}
.attachment span:first-of-type {
  flex: 1;
  min-width: 120px;
}
.thumbnail {
  border: 0;
  background: transparent;
  cursor: zoom-in;
}
.thumbnail img {
  width: 76px;
  height: 76px;
  object-fit: cover;
  border-radius: 9px;
}
.footer-actions {
  justify-content: flex-end;
}
.preview-overlay {
  position: fixed;
  inset: 0;
  z-index: 1000;
  background: #000b;
  display: grid;
  place-content: center;
  gap: 12px;
  padding: 16px;
}
.preview-overlay img {
  max-height: 80vh;
  max-width: 90vw;
  object-fit: contain;
}
@media (max-width: 600px) {
  .detail-panel {
    padding: 16px;
  }
  .metadata {
    grid-template-columns: 1fr;
  }
  .footer-actions {
    justify-content: stretch;
  }
  .footer-actions > * {
    flex: 1;
  }
}
</style>
