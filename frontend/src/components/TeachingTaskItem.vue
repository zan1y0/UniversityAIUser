<script setup lang="ts">
import { computed, ref } from 'vue';
import { teaching } from '../api/teaching';
import { downloadStoredFile } from '../api/download';
import { useTransfersStore } from '../stores/transfers';
import type { TeachingTask } from '../api/generated';

const props = defineProps<{ task: TeachingTask; studentName?: string; className?: string }>();
const emit = defineEmits<{ updated: [task: TeachingTask] }>();

const transfers = useTransfersStore();
const editing = ref(false);
const score = ref<number | ''>('');
const feedback = ref('');
const busy = ref(false);
const error = ref('');

const statusText: Record<string, string> = {
  pending: '待完成',
  submitted: '待批改',
  graded: '已批改',
  completed: '已完成',
  cancelled: '已取消',
};
const status = computed(() => {
  if (props.task.status === 'pending' && props.task.requiresSubmission) return '待提交';
  return statusText[props.task.status] || props.task.status;
});
const overdue = computed(
  () => props.task.status === 'pending' && new Date(props.task.deadline).getTime() < Date.now(),
);
const lateSubmission = computed(() => {
  const submittedAt = props.task.submission?.submittedAt;
  return Boolean(submittedAt) && new Date(submittedAt!) > new Date(props.task.deadline);
});

function formatTime(value: string) {
  return new Date(value).toLocaleString('zh-CN');
}

function openGrade() {
  error.value = '';
  score.value = props.task.submission?.score ?? '';
  feedback.value = props.task.submission?.feedback ?? '';
  editing.value = true;
}

async function run(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    await action();
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '操作未完成，请重试';
  } finally {
    busy.value = false;
  }
}

function saveGrade() {
  return run(async () => {
    if (
      typeof score.value !== 'number' ||
      !Number.isInteger(score.value) ||
      score.value < 0 ||
      score.value > 100
    ) {
      throw new Error('请输入 0–100 的整数分数');
    }
    emit(
      'updated',
      await teaching.grade(props.task.id, props.task.version, score.value, feedback.value.trim()),
    );
    editing.value = false;
  });
}

function cancelTask() {
  if (!window.confirm(`取消任务「${props.task.title}」？学生将收到取消通知。`)) return;
  return run(async () => {
    emit('updated', await teaching.cancel(props.task.id, props.task.version));
  });
}

function download() {
  return run(async () => {
    const metadata = props.task.submission?.attachment;
    if (!metadata) return;
    await transfers.download(metadata.fileName, ({ signal, report }) =>
      downloadStoredFile('op113', { path: { id: props.task.id } },
        { name: metadata.fileName, signal, onProgress: report }));
  });
}
</script>

<template>
  <article :id="`teaching-task-${task.id}`" class="task-item" :class="{ highlight: overdue }">
    <header class="task-head">
      <div class="task-who">
        <b>{{ studentName || '指导学生' }}</b>
        <span v-if="className" class="tag">{{ className }}</span>
      </div>
      <span class="status" :class="task.status">{{ status }}</span>
    </header>
    <p class="task-meta">
      截止 {{ formatTime(task.deadline) }}
      <template v-if="task.submission"
        >· 提交于 {{ formatTime(task.submission.submittedAt) }}</template
      >
      <template v-if="lateSubmission"> · 逾期提交</template>
    </p>
    <p v-if="overdue" class="overdue">已过截止时间，学生仍未提交。</p>

    <details v-if="task.submission?.content" class="homework" :open="editing">
      <summary>查看作业内容</summary>
      <p class="homework-text">{{ task.submission.content }}</p>
    </details>
    <button
      v-if="task.submission?.attachment"
      class="btn secondary"
      type="button"
      :disabled="busy"
      @click="download"
    >
      下载附件 {{ task.submission.attachment.fileName }}
    </button>

    <p v-if="task.submission?.score != null" class="score-line">
      成绩 <strong>{{ task.submission.score }}</strong> / 100
      <span v-if="task.submission.gradedAt" class="muted small">
        · 批改于 {{ formatTime(task.submission.gradedAt) }}
      </span>
    </p>
    <p v-if="task.submission?.feedback" class="homework-text">
      评语：{{ task.submission.feedback }}
    </p>

    <form v-if="editing" class="grade-form" @submit.prevent="saveGrade">
      <label class="dl-field">
        <span>分数（0–100）</span>
        <input
          v-model.number="score"
          class="dl-input"
          type="number"
          required
          min="0"
          max="100"
          step="1"
          :disabled="busy"
        />
      </label>
      <label class="dl-field">
        <span>评语</span>
        <textarea
          v-model="feedback"
          class="dl-input"
          rows="3"
          maxlength="2000"
          :disabled="busy"
        ></textarea>
      </label>
      <div class="task-actions">
        <button class="btn" type="submit" :disabled="busy">
          {{ busy ? '正在提交…' : '发布成绩' }}
        </button>
        <button class="btn secondary" type="button" :disabled="busy" @click="editing = false">
          取消
        </button>
      </div>
    </form>
    <div v-else class="task-actions">
      <button v-if="task.status === 'submitted'" class="btn" type="button" @click="openGrade">
        批改作业
      </button>
      <button
        v-if="task.status === 'pending'"
        class="btn secondary"
        type="button"
        :disabled="busy"
        @click="cancelTask"
      >
        取消任务
      </button>
    </div>
    <p v-if="error" class="dl-error" role="alert">{{ error }}</p>
  </article>
</template>

<style scoped>
.task-item {
  display: grid;
  gap: 8px;
  padding: 14px 16px;
  border: 1px solid #f2ece9;
  border-radius: 12px;
  background: #fff;
}
.task-item.highlight {
  border-color: #f4d9b8;
  background: #fffdf8;
}
.task-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.task-who {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: 14px;
}
.task-meta {
  margin: 0;
  font-size: 13px;
  color: #718392;
}
.status {
  flex: none;
  padding: 2px 8px;
  border-radius: 8px;
  background: #f6f5f4;
  color: #647787;
  font-size: 12px;
}
.status.submitted {
  background: #fff4e5;
  color: #b45309;
}
.status.graded,
.status.completed {
  background: #f1efed;
  color: #48702b;
}
.status.cancelled {
  background: #f3f4f6;
  color: #aea89d;
}
.overdue {
  margin: 0;
  font-size: 13px;
  color: #b45309;
}
.score-line {
  margin: 0;
  font-size: 14px;
}
.homework summary {
  cursor: pointer;
  font-size: 14px;
}
.homework-text {
  margin: 8px 0 0;
  white-space: pre-wrap;
  font-size: 14px;
  color: #49453f;
}
.task-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.task-actions .btn {
  font-size: 13px;
}
.grade-form {
  display: grid;
  gap: 10px;
}
</style>
