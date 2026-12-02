<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import type { KnowledgeNode, Question, Subject } from '../api/generated';
import { apiDiscipline, majorLabel } from '../domain/majors';
import { useAppStore } from '../stores/app';

const app = useAppStore();
const choice = computed(() => app.major);
const programId = computed(() => choice.value?.programId ?? '');
const discipline = computed(() => apiDiscipline(choice.value?.discipline ?? '计算机'));
const year = computed(() => choice.value?.year ?? 2026);

const subjects = ref<Subject[]>([]);
const subjectId = ref('');
const bookEdition = ref('');
const nodes = ref<KnowledgeNode[]>([]);
const questions = ref<Question[]>([]);
const busy = ref(false);
const errorText = ref('');
const notice = ref('');

const activeSubject = computed(() => subjects.value.find((s) => s.id === subjectId.value) ?? null);
const roots = computed(() => nodes.value.filter((n) => n.depth === 0));
const childrenOf = (id: string) => nodes.value.filter((n) => n.parentId === id);

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

function reset() {
  subjects.value = [];
  subjectId.value = '';
  nodes.value = [];
  questions.value = [];
  errorText.value = '';
  notice.value = '';
}

async function loadSubjects() {
  if (!programId.value) return;
  busy.value = true;
  errorText.value = '';
  try {
    const list = await execute('op031', {
      query: {
        discipline: discipline.value,
        programId: programId.value,
        year: Number(year.value),
      },
    });
    subjects.value = list.items;
    const first = list.items[0];
    if (first) {
      subjectId.value = first.id;
      await loadDetail();
    } else {
      nodes.value = [];
      questions.value = [];
    }
  } catch (error) {
    errorText.value = msg(error, '学科配置读取失败，请确认个人主页里选择的院校专业仍然有效');
  } finally {
    busy.value = false;
  }
}

async function loadDetail() {
  if (!subjectId.value) return;
  busy.value = true;
  errorText.value = '';
  try {
    const tree = (await execute('op032', {
      query: {
        subjectId: subjectId.value,
        ...(bookEdition.value.trim() ? { bookEdition: bookEdition.value.trim() } : {}),
      },
    })) as unknown as { nodes: KnowledgeNode[] };
    nodes.value = tree.nodes;
    const page = await execute('op034', {
      query: { subjectId: subjectId.value, page: 1, pageSize: 8 },
    });
    questions.value = page.items;
  } catch (error) {
    errorText.value = msg(error, '知识体系或真题读取失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}

async function explainQuestion(question: Question) {
  busy.value = true;
  errorText.value = '';
  notice.value = '正在生成真题讲解…';
  try {
    const accepted = await execute(
      'op035',
      { body: { questionVersionId: question.versionId, level: 'standard' } },
      { key: crypto.randomUUID() },
    );
    for (let i = 0; i < 20; i += 1) {
      const job = await execute('op009', { path: { id: accepted.jobId } });
      if (job.status === 'completed') {
        notice.value = '讲解已生成，可在消息中心查看完整步骤';
        return;
      }
      if (job.status === 'failed' || job.status === 'cancelled') throw new Error('讲解生成失败');
      await new Promise((resolve) => setTimeout(resolve, 1200));
    }
    notice.value = '讲解仍在生成，稍后重试';
  } catch (error) {
    errorText.value = msg(error, '真题讲解生成失败，请稍后重试');
    notice.value = '';
  } finally {
    busy.value = false;
  }
}

watch(
  [programId, discipline, year],
  () => {
    reset();
    if (programId.value) void loadSubjects();
  },
  { immediate: true },
);
</script>

<template>
  <section class="card scope-bar">
    <span class="scope-mark">{{ (choice?.label ?? '未')[0] }}</span>
    <div class="scope-main">
      <div class="scope-title">我的专业 · {{ choice?.label ?? '还没有选择报考专业' }}</div>
      <p class="muted">
        <template v-if="programId"
          >{{ choice?.schoolName }} · {{ majorLabel(choice?.discipline ?? '计算机') }} ·
          {{ year }} 年 · {{ subjects.length }} 个学科</template
        >
        <template v-else>在个人主页选定院校专业后，这里才会加载对应的知识体系。</template>
      </p>
    </div>
    <RouterLink v-if="!programId" to="/profile" class="btn secondary"
      >去选择专业<AppIcon name="arrow" :size="14"
    /></RouterLink>
  </section>

  <section v-if="!programId" class="card">
    <div class="dash-empty">
      <h3>还没有选定院校专业</h3>
      <p>专业课按「院校专业 + 学科门类 + 年份」发布，先去个人主页选一个专业。</p>
      <RouterLink to="/profile" class="btn">去个人主页选择专业</RouterLink>
    </div>
  </section>

  <template v-else>
    <p v-if="errorText" class="dash-error">{{ errorText }}</p>

    <section v-if="subjects.length > 1" class="card">
      <div class="card-heading">
        <h2>院校专业下的学科</h2>
        <span class="muted small">{{ subjects.length }} 个</span>
      </div>
      <div class="dash-list">
        <button
          v-for="subject in subjects"
          :key="subject.id"
          class="dash-row subject-row"
          :class="{ active: subject.id === subjectId }"
          @click="
            subjectId = subject.id;
            loadDetail();
          "
        >
          <div class="dash-row-main">
            <div class="dash-row-title">{{ subject.name }}</div>
            <div class="dash-row-meta">
              {{ subject.year }} 年 · {{ subject.bookIds.length }} 本参考书
            </div>
          </div>
        </button>
      </div>
    </section>

    <section v-if="nodes.length" class="card">
      <div class="card-heading">
        <h2>知识体系</h2>
        <div class="head-actions">
          <span class="muted small">{{ activeSubject?.name }} · {{ nodes.length }} 个知识点</span>
          <RouterLink to="/profile" class="btn secondary">切换科目</RouterLink>
        </div>
      </div>
      <div class="dash-list">
        <template v-for="node in roots" :key="node.id">
          <div class="dash-row">
            <div class="dash-row-main">
              <div class="dash-row-title">{{ node.name }}</div>
              <div class="dash-row-meta">{{ childrenOf(node.id).length }} 个子知识点</div>
            </div>
          </div>
          <div v-for="child in childrenOf(node.id)" :key="child.id" class="dash-row child-row">
            <div class="dash-row-main">
              <div class="dash-row-title">{{ child.name }}</div>
              <div class="dash-row-meta">第 {{ child.depth }} 层</div>
            </div>
          </div>
        </template>
      </div>
    </section>

    <section v-if="questions.length" class="card">
      <div class="card-heading">
        <h2>历年真题</h2>
        <span class="muted small">{{ notice || `${questions.length} 道` }}</span>
      </div>
      <div class="dash-list">
        <div v-for="question in questions" :key="question.id" class="dash-row">
          <div class="dash-row-main">
            <div class="dash-row-title">{{ question.stem.slice(0, 40) }}</div>
            <div class="dash-row-meta">
              {{ question.kind }} · {{ question.maxScore }} 分 · {{ question.difficulty }}
            </div>
          </div>
          <button
            class="btn secondary dash-row-btn"
            :disabled="busy"
            @click="explainQuestion(question)"
          >
            看讲解
          </button>
        </div>
      </div>
    </section>

    <section v-if="busy && !subjects.length" class="card">
      <div class="dash-empty"><h3>正在加载学科配置…</h3></div>
    </section>

    <section v-else-if="!busy && !subjects.length" class="card">
      <div class="dash-empty">
        <h3>这个专业还没有发布学科配置</h3>
        <p>换一个院校专业，或确认年份是否对得上（学科配置按年份发布）。</p>
        <RouterLink to="/profile" class="btn secondary">换一个专业</RouterLink>
      </div>
    </section>

    <div v-if="subjects.length" class="panel-grid">
      <section class="card">
        <div class="card-heading"><h2>参考书与考点</h2></div>
        <p class="muted small">
          {{ activeSubject ? `共 ${activeSubject.bookIds.length} 本参考书` : '选定学科后显示' }}
        </p>
        <label class="field">
          <span>参考书版本</span>
          <input v-model="bookEdition" placeholder="例如：第 3 版（可选）" />
        </label>
        <button class="btn secondary block" :disabled="!subjectId || busy" @click="loadDetail">
          按版本重载
        </button>
      </section>

      <section class="card">
        <div class="card-heading"><h2>备考提醒</h2></div>
        <ul class="rail-notes">
          <li>专业课以院校指定参考书为准，版本不同章节会有差异。</li>
          <li>真题先做近三年，再往前倒推考点。</li>
          <li>看讲解前先自己写一遍思路，对照更有效。</li>
        </ul>
      </section>
    </div>
  </template>
</template>

<style scoped>
.scope-bar {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}
.scope-mark {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 9px;
  background: var(--c-accent-soft);
  color: var(--c-accent-dark);
  font-size: 13px;
  font-weight: 600;
}
.scope-main {
  flex: 1;
  min-width: 160px;
}
.scope-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--c-text);
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.head-actions :deep(.btn) {
  padding: 6px 11px;
  font-size: 11.5px;
}
.block {
  width: 100%;
  margin-top: 10px;
}
.dash-error {
  margin: 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.subject-row {
  width: 100%;
  text-align: left;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  cursor: pointer;
}
.subject-row.active {
  border-color: var(--c-accent-ring);
  background: var(--c-accent-soft);
}
.child-row {
  margin-left: 16px;
  background: #fbfbfe;
}
</style>