<script setup lang="ts">
import { ref } from 'vue';
import { useRouter } from 'vue-router';
import { teaching } from '../api/teaching';
import { downloadStoredFile } from '../api/download';
import { useTransfersStore } from '../stores/transfers';
import type { TeachingTask, TeachingTaskAttachment } from '../api/generated';
import { useAppStore } from '../stores/app';

const props = defineProps<{
  task: TeachingTask; teacher: boolean; person?: string; className?: string; linked?: boolean;
}>();
const emit = defineEmits<{ updated: [task: TeachingTask] }>();
const app = useAppStore();
const transfers = useTransfersStore();
const router = useRouter();
function openDetail() { if (!props.teacher) void router.push('/teaching/tasks/' + encodeURIComponent(props.task.id)); }
const editing = ref(false);
const busy = ref(false);
const score = ref<number | ''>('');
const feedback = ref('');
const error = ref('');
const has = (permission: string) => app.user?.permissions?.includes(permission) === true;
const formatTime = (value: string) => new Date(value).toLocaleString('zh-CN');
const statuses = { pending: '待完成', completed: '已完成', cancelled: '已取消', submitted: '待批改', graded: '已批改' };

function openEditor() {
  error.value = ''; score.value = ''; feedback.value = '';
  editing.value = true;
}

async function run(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try { await action(); }
  catch (failure) { error.value = failure instanceof Error ? failure.message : '操作未完成，请重试'; }
  finally { busy.value = false; }
}

function saveHomework() {
  return run(async () => {
    const { id, version } = props.task;
    if (typeof score.value !== 'number' || !Number.isInteger(score.value) || score.value < 0 || score.value > 100)
      throw new Error('请输入 0–100 的整数分数');
    emit('updated', await teaching.grade(id, version, score.value, feedback.value.trim()));
    app.notify('成绩已发布');
    editing.value = false;
  });
}

function download() {
  return run(async () => {
    const metadata = props.task.submission?.attachment;
    if (!metadata) return;
    const operation = props.teacher ? 'op113' : 'op112';
    await transfers.download(metadata.fileName, ({ signal, report }) =>
      downloadStoredFile(operation, { path: { id: props.task.id } },
        { name: metadata.fileName, signal, onProgress: report }));
  });
}

function downloadTaskFile(item: TeachingTaskAttachment) {
  return run(async () => {
    await transfers.download(item.fileName, ({ signal, report }) =>
      downloadStoredFile('op907', { path: { id: props.task.id, attachmentId: item.id } },
        { name: item.fileName, signal, onProgress: report }));
  });
}

function transition() {
  return run(async () => {
    const { id, version } = props.task;
    emit('updated', await (props.teacher ? teaching.cancel(id, version) : teaching.complete(id, version)));
  });
}
</script>

<template>
  <article :id="`teaching-task-${task.id}`" class="task-card" :class="{ linked, clickable: !teacher }" :tabindex="!teacher ? 0 : linked ? -1 : undefined" @click="openDetail" @keydown.enter.self.prevent="openDetail">
    <div class="task-heading">
      <h3>{{ teacher ? '完成情况' : task.title }}</h3>
      <span>{{ task.status === 'pending' && task.requiresSubmission ? '待提交' : statuses[task.status] }}</span>
    </div>
    <template v-if="!teacher">
      <p>{{ task.description || '暂无任务说明' }}</p>
      <p class="muted">老师：{{ person || '指导老师' }} · 截止：{{ formatTime(task.deadline) }}</p>
      <p v-if="className" class="muted">班级：{{ className }}</p>
    </template>
    <template v-if="task.assignment">
      <p class="muted">作业内容</p>
      <p class="homework-text">{{ task.assignment }}</p>
    </template>
    <div v-if="task.attachments?.length" class="task-files">
      <button
        v-for="item in task.attachments"
        :key="item.id"
        class="btn"
        type="button"
        :disabled="busy"
        @click.stop="downloadTaskFile(item)"
      >
        下载附件 {{ item.fileName }}
      </button>
    </div>
    <p v-if="task.completedAt && task.status === 'completed'" class="muted">完成于 {{ formatTime(task.completedAt) }}</p>
    <p v-if="task.status === 'pending' && new Date(task.deadline).getTime() < Date.now()" class="inline-error">任务已逾期。</p>
    <template v-if="task.submission">
      <p class="muted">提交于 {{ formatTime(task.submission.submittedAt) }}{{ new Date(task.submission.submittedAt) > new Date(task.deadline) ? ' · 逾期提交' : '' }}</p>
      <details @click.stop v-if="task.submission.content" :open="editing">
        <summary>查看作业内容</summary>
        <p class="homework-text">{{ task.submission.content }}</p>
      </details>
      <button v-if="task.submission.attachment" class="btn" type="button" :disabled="busy" @click.stop="download">
        下载附件 {{ task.submission.attachment.fileName }}
      </button>
      <template v-if="task.submission.score != null">
        <p><strong>成绩 {{ task.submission.score }} / 100</strong></p>
        <p v-if="task.submission.feedback" class="homework-text">评语：{{ task.submission.feedback }}</p>
      </template>
    </template>
    <p v-if="error" class="inline-error" role="alert">{{ error }}</p>
    <form v-if="teacher && editing" @submit.prevent="saveHomework">
      <template v-if="teacher">
        <label>分数（0–100）<input v-model.number="score" type="number" required min="0" max="100" step="1" :disabled="busy" /></label>
        <label>评语<textarea v-model="feedback" maxlength="2000" rows="3" :disabled="busy"></textarea></label>
      </template>
      <div class="task-actions">
        <button class="btn primary" type="submit" :disabled="busy">{{ teacher ? '发布成绩' : '确认提交' }}</button>
        <button class="btn" type="button" :disabled="busy" @click="editing = false">取消</button>
      </div>
    </form>
    <button v-else-if="teacher && task.status === 'pending' && has('teacher:task:cancel')" class="btn" type="button" :disabled="busy" @click="transition">取消任务</button>
    <button v-else-if="teacher && task.status === 'submitted' && has('teacher:task:grade')" class="btn primary" type="button" @click="openEditor">批改作业</button>
    <button v-else-if="!teacher && task.status === 'pending' && task.requiresSubmission && has('student:task:submit')" class="btn primary" type="button" @click.stop="openDetail">提交作业</button>
    <button v-else-if="!teacher && task.status === 'pending' && !task.requiresSubmission && has('student:task:complete')" class="btn primary" type="button" :disabled="busy" @click.stop="openDetail">查看并完成</button>
  </article>
</template>

<style scoped>
.task-card { padding: 16px 0; border-bottom: 1px solid #F9FAFB; overflow-wrap: anywhere; }
.task-card.clickable { cursor: pointer; }
.task-card.clickable:hover { background: #f8f3ef; border-radius: 8px; }
.task-card.linked { border-radius: 8px; box-shadow: 0 0 0 2px var(--c-focus); padding-inline: 12px; }
.task-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.task-heading h3 { margin: 0; }
.task-card label { display: grid; gap: 8px; margin: 14px 0; }
.task-card input, .task-card textarea { width: 100%; padding: 10px 12px; border: 1px solid #dfd4cd; border-radius: 9px; font: inherit; }
.task-card details { margin: 10px 0; }
.task-card summary { cursor: pointer; }
.task-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.task-files { display: flex; flex-wrap: wrap; gap: 8px; margin: 10px 0; }
.homework-text { white-space: pre-wrap; }
</style>
