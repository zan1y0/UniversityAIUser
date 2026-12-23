<script setup lang="ts">
import { ref } from 'vue';
import { teaching } from '../api/teaching';
import { uploadBatch } from '../api/batch';
import { useTransfersStore } from '../stores/transfers';
import type {
  TeachingBatchInput,
  TeachingClass,
  TeachingPublishClassTarget,
  TeacherStudent,
} from '../api/generated';
import TeachingRecipients from './TeachingRecipients.vue';

const props = defineProps<{ classes: TeachingClass[]; students: TeacherStudent[] }>();
const emit = defineEmits<{ published: [count: number] }>();
const recipients = defineModel<TeachingPublishClassTarget[]>('recipients', { required: true });
const transfers = useTransfersStore();

const title = ref('');
const description = ref('');
const assignment = ref('');
const files = ref<File[]>([]);
const deadline = ref('');
const requiresSubmission = ref(true);
const picked = ref<string[]>([]);
const busy = ref(false);
const error = ref('');

const maxAttachments = 3;
const maxAttachmentBytes = 300 * 1024 * 1024;

function toggle(id: string, checked: boolean) {
  picked.value = checked ? [...picked.value, id] : picked.value.filter((value) => value !== id);
}

function addFiles(event: Event) {
  error.value = '';
  const input = event.target as HTMLInputElement;
  const incoming = Array.from(input.files ?? []);
  input.value = '';
  const kept = [...files.value];
  for (const item of incoming) {
    if (kept.length >= maxAttachments) {
      error.value = `最多上传 ${maxAttachments} 个附件`;
      break;
    }
    if (!item.size) {
      error.value = `附件 ${item.name} 是空文件`;
      continue;
    }
    if (item.size > maxAttachmentBytes) {
      error.value = `附件 ${item.name} 超过 300 MiB`;
      continue;
    }
    if (kept.some((value) => value.name === item.name && value.size === item.size)) continue;
    kept.push(item);
  }
  files.value = kept;
}

function removeFile(index: number) {
  files.value = files.value.filter((_, position) => position !== index);
}

async function publish() {
  error.value = '';
  const name = title.value.trim();
  if (!name) {
    error.value = '请填写任务标题';
    return;
  }
  const date = new Date(deadline.value);
  if (!deadline.value || !Number.isFinite(date.getTime())) {
    error.value = '请选择截止时间';
    return;
  }
  if (date.getTime() <= Date.now()) {
    error.value = '截止时间必须晚于当前时间';
    return;
  }
  if (!recipients.value.length && !picked.value.length) {
    error.value = '请至少选择一个班级或学生';
    return;
  }
  const body: TeachingBatchInput = {
    title: name,
    description: description.value.trim(),
    deadline: date.toISOString(),
    ...(assignment.value.trim() ? { assignment: assignment.value.trim() } : {}),
    ...(recipients.value.length ? { classes: recipients.value } : {}),
    ...(picked.value.length ? { studentIds: picked.value } : {}),
    ...(requiresSubmission.value ? { requiresSubmission: true } : {}),
  };
  busy.value = true;
  try {
    if (files.value.length) {
      // 附件先走批量上传（并发 3，带进度、可续传），发布请求里只带 fileId 引用。
      const picked = [...files.value];
      const uploaded = await transfers.upload(`上传 ${picked.length} 个附件`, ({ signal, report }) =>
        uploadBatch(picked, { purpose: 'attachment', signal, onProgress: report }),
      );
      const failed = uploaded.find((item) => item.error);
      if (failed) throw new Error(`附件 ${failed.file.name} 上传失败，请重试`);
      body.attachments = uploaded.map((item) => ({
        fileName: item.file.name,
        contentType: item.file.type || 'application/octet-stream',
        fileId: item.ref!.id,
      }));
    }
    const result = await teaching.publish(body);
    title.value = '';
    description.value = '';
    assignment.value = '';
    files.value = [];
    deadline.value = '';
    requiresSubmission.value = true;
    picked.value = [];
    recipients.value = [];
    emit('published', result.assignedCount);
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '发布失败，请重试';
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <form class="task-composer" @submit.prevent="publish">
    <div class="composer-row">
      <label class="dl-field">
        <span>任务标题</span>
        <input v-model="title" class="dl-input" maxlength="100" required :disabled="busy" />
      </label>
      <label class="dl-field">
        <span>截止时间</span>
        <input
          v-model="deadline"
          class="dl-input"
          type="datetime-local"
          required
          :disabled="busy"
        />
      </label>
    </div>
    <label class="dl-field">
      <span>任务说明</span>
      <textarea
        v-model="description"
        class="dl-input"
        rows="3"
        maxlength="2000"
        placeholder="完成范围、提交要求"
        :disabled="busy"
      ></textarea>
    </label>
    <label class="dl-field">
      <span>作业内容（可选）</span>
      <textarea
        v-model="assignment"
        class="dl-input"
        rows="4"
        maxlength="5000"
        placeholder="本次作业的题目、要求或步骤，学生可在任务里直接看到"
        :disabled="busy"
      ></textarea>
    </label>
    <div class="dl-field">
      <span>作业附件（可选，最多 3 个，每个不超过 300 MiB，超过 8 MiB 自动分片）</span>
      <input
        class="dl-input composer-file"
        type="file"
        multiple
        :disabled="busy"
        @change="addFiles"
      />
      <ul v-if="files.length" class="attach-list">
        <li v-for="(item, index) in files" :key="`${item.name}-${index}`">
          <span>{{ item.name }}<small> · {{ Math.max(1, Math.ceil(item.size / 1024)) }} KB</small></span>
          <button class="btn" type="button" :disabled="busy" @click="removeFile(index)">移除</button>
        </li>
      </ul>
    </div>

    <TeachingRecipients
      v-if="props.classes.length"
      v-model="recipients"
      :classes="props.classes"
      :disabled="busy"
    />
    <p v-else class="muted small">
      还没有班级，可先到「班级与学生」创建班级后按班发布；也可以直接在下面选择学生。
    </p>

    <details class="student-picker">
      <summary>
        选择个别学生<span v-if="picked.length">（已选 {{ picked.length }} 位）</span>
      </summary>
      <p v-if="!props.students.length" class="muted small">暂无指导学生。</p>
      <div v-else class="student-list">
        <label v-for="student in props.students" :key="student.id" class="student-option">
          <input
            type="checkbox"
            :checked="picked.includes(student.id)"
            :disabled="busy"
            @change="toggle(student.id, ($event.target as HTMLInputElement).checked)"
          />
          <span
            >{{ student.displayName }}<small>{{ student.loginName }}</small></span
          >
        </label>
      </div>
      <p class="muted small">
        已选班级里的学生会自动去重，不需要重复勾选；班级内只发给部分学生时，在班级一侧点「选择学生」。
      </p>
    </details>

    <label class="check-row">
      <input v-model="requiresSubmission" type="checkbox" :disabled="busy" />
      要求提交作业并评分
    </label>
    <p class="muted small">勾选后学生可在线作答、上传文件或照片；取消勾选后学生只需标记完成。</p>
    <p v-if="error" class="dl-error" role="alert">{{ error }}</p>
    <button class="btn" type="submit" :disabled="busy">
      {{ busy ? '正在发布…' : '发布任务' }}
    </button>
  </form>
</template>

<style scoped>
.task-composer {
  display: grid;
  gap: 14px;
}
.composer-row {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(0, 1fr);
  gap: 14px;
}
.student-picker {
  padding: 12px;
  border: 1px solid #dfd4cd;
  border-radius: 9px;
}
.student-picker summary {
  cursor: pointer;
  font-size: 14px;
}
.student-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 18px;
  max-height: 220px;
  margin: 10px 0;
  overflow: auto;
}
.student-option {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
}
.student-option small {
  margin-left: 6px;
  color: #718392;
}
.check-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
}
.composer-file {
  color: transparent;
}
.composer-file::file-selector-button {
  color: #1f1d19;
}
.attach-list {
  display: grid;
  gap: 6px;
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}
.attach-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 13px;
}
.attach-list small {
  color: #718392;
}
@media (max-width: 720px) {
  .composer-row {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
