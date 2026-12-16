<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { globalSearchApi, type BizType, type ResourceDetail } from '../api/global-search';
import { searchReturnPath, searchResultRoute } from '../domain/search-routes';
import { ApiError } from '../api/client';
import { readTargetProgram } from '../domain/target-program';
import { useAppStore } from '../stores/app';

const route = useRoute();
const app = useAppStore();
const type = computed(() => route.meta.bizType as BizType);
const labels: Record<BizType, string> = {
  QUESTION: '题目详情',
  COURSE: '课程详情',
  ARTICLE: '文章详情',
  SCHOOL: '学校详情',
  MAJOR: '专业详情',
};
const modulePaths: Record<BizType, string> = {
  QUESTION: '/practice',
  COURSE: route.params.source === 'subjects' ? '/professional-courses' : '/public-courses',
  ARTICLE: '/news',
  SCHOOL: '/schools',
  MAJOR: '/schools',
};
const detail = ref<ResourceDetail | null>(null),
  busy = ref(true),
  error = ref('');
const data = computed(() => detail.value?.data ?? {});
const selectionError = ref('');
const targetProgram = computed(() => {
  if (type.value !== 'MAJOR') return null;
  const program = readTargetProgram(data.value);
  return program?.id === detail.value?.bizId ? program : null;
});
const isCurrentTarget = computed(
  () => !!targetProgram.value && app.major?.programId === targetProgram.value.id,
);
const back = computed(() => searchReturnPath(route.query.returnTo));
const moduleTarget = computed(() =>
  type.value === 'QUESTION'
    ? { path: '/practice', query: { questionId: String(route.params.id) } }
    : type.value === 'COURSE'
      ? route.params.source === 'subjects'
        ? '/professional-courses'
        : '/public-courses'
      : modulePaths[type.value],
);
const title = computed(
  () =>
    field('title') || field('name') || field('programName') || field('stem') || labels[type.value],
);
let controller = new AbortController();
function field(key: string): string {
  const value = data.value[key];
  return value === null || value === undefined
    ? ''
    : typeof value === 'string' || typeof value === 'number'
      ? String(value)
      : '';
}
function rows(key: string): Record<string, unknown>[] {
  const value = data.value[key];
  return Array.isArray(value)
    ? value.filter(
        (item): item is Record<string, unknown> => typeof item === 'object' && item !== null,
      )
    : [];
}
async function load() {
  controller.abort();
  const request = new AbortController();
  controller = request;
  busy.value = true;
  error.value = '';
  detail.value = null;
  selectionError.value = '';
  try {
    detail.value = await globalSearchApi.detail(
      type.value,
      String(route.params.id),
      String(route.params.source ?? ''),
      String(route.params.schoolId ?? ''),
      request.signal,
    );
  } catch (failure) {
    if (!request.signal.aborted)
      error.value = failure instanceof ApiError ? failure.message : '详情加载失败，请稍后重试';
  } finally {
    if (!request.signal.aborted) busy.value = false;
  }
}
async function selectTarget() {
  const program = targetProgram.value;
  if (!program || app.targetSaving || isCurrentTarget.value) return;
  selectionError.value = '';
  try {
    await app.selectTargetProgram(program);
    app.notify(`已将「${program.schoolName} · ${program.programName}」设为目标报考专业`);
  } catch (error) {
    if (targetProgram.value?.id === program.id)
      selectionError.value = error instanceof Error ? error.message : '保存失败，请重试';
  }
}
watch(
  () => [route.meta.bizType, route.params.id, route.params.schoolId, route.params.source],
  load,
  { immediate: true },
);
onBeforeUnmount(() => controller.abort());
</script>

<template>
  <section class="resource-detail-page">
    <div class="resource-navigation">
      <RouterLink :to="back">← 返回搜索结果</RouterLink
      ><RouterLink :to="moduleTarget">进入业务模块</RouterLink>
    </div>
    <article class="card resource-card" :aria-busy="busy">
      <p class="resource-kind">{{ labels[type] }}</p>
      <p v-if="busy" role="status">正在从业务数据库读取详情…</p>
      <div v-else-if="error" role="alert">
        <h1>无法读取这条资料</h1>
        <p>{{ error }}</p>
        <button class="btn secondary" @click="load">重试</button>
      </div>
      <template v-else-if="detail">
        <h1>{{ title }}</h1>
        <template v-if="type === 'QUESTION'">
          <p class="resource-body">{{ field('stem') }}</p>
          <ol class="question-options">
            <li v-for="option in rows('options')" :key="String(option.id)">
              {{ option.id }}. {{ option.text }}
            </li>
          </ol>
          <p class="muted">
            题型：{{ field('kind') }} · 难度：{{ field('difficulty') || '未标注' }}
          </p>
          <RouterLink class="resource-action" :to="moduleTarget">进入刷题模块作答</RouterLink>
        </template>
        <template v-else-if="type === 'COURSE'">
          <p v-if="field('description') || field('content')" class="resource-body">
            {{ field('description') || field('content') }}
          </p>
          <p v-if="field('year')" class="muted">资料年份：{{ field('year') }}</p>
          <h2 v-if="rows('nodes').length">课程知识体系</h2>
          <ul class="course-nodes">
            <li v-for="(node, index) in rows('nodes')" :key="String(node.id ?? index)">
              {{ node.name }}
            </li>
          </ul>
          <p v-if="!rows('nodes').length" class="muted">
            课程配置来自当前课程库，进入业务模块继续学习。
          </p>
        </template>
        <template v-else-if="type === 'ARTICLE'"
          ><p class="muted">{{ field('publishedAt') }}</p>
          <div class="resource-body">{{ field('content') }}</div></template
        >
        <template v-else-if="type === 'SCHOOL'">
          <p class="muted">以下为当前院校库已收录的专业快照，以院校当年官方公告为准。</p>
          <ul class="school-programs">
            <li v-for="program in rows('programs')" :key="String(program.id)">
              <RouterLink
                :to="
                  searchResultRoute(
                    {
                      bizType: 'MAJOR',
                      bizId: String(program.id),
                      parentId: detail.bizId,
                      sourceTable: 'programs',
                    },
                    back,
                  )
                "
                >{{ program.programName || program.major }}
                <span class="muted">{{ program.year }} 年</span></RouterLink
              >
            </li>
          </ul>
          <RouterLink class="resource-action" to="/schools"
            >进入院校模块查看完整目录与推荐</RouterLink
          >
        </template>
        <template v-else-if="type === 'MAJOR'">
          <RouterLink
            v-if="detail.parentId"
            :to="{
              name: 'school-detail',
              params: { id: detail.parentId },
              query: { returnTo: back },
            }"
            >{{ field('schoolName') }} →</RouterLink
          >
          <div v-if="targetProgram" class="target-program-actions">
            <button
              class="btn"
              :disabled="app.targetSaving || isCurrentTarget"
              @click="selectTarget"
            >
              {{
                app.targetSaving
                  ? '正在保存…'
                  : isCurrentTarget
                    ? '已设为目标报考专业'
                    : '设为目标报考专业'
              }}
            </button>
            <RouterLink v-if="isCurrentTarget" to="/profile">查看个人主页 →</RouterLink>
            <RouterLink v-if="isCurrentTarget" to="/professional-courses"
              >查看专业课知识体系 →</RouterLink
            >
          </div>
          <p v-if="isCurrentTarget" class="muted" role="status">
            已保存到账号，个人主页和专业课将使用这个院校专业。
          </p>
          <p v-if="selectionError" class="target-program-error" role="alert">
            {{ selectionError }}
          </p>
          <dl class="major-facts">
            <div
              v-for="entry in [
                ['major', '专业'],
                ['majorCode', '专业代码'],
                ['department', '学院'],
                ['directions', '研究方向'],
                ['region', '地区'],
                ['year', '年份'],
                ['scoreLine', '参考分数线'],
                ['enrollment', '招生人数'],
              ]"
              :key="entry[0]"
            >
              <dt>{{ entry[1] }}</dt>
              <dd>{{ field(entry[0]!) || '暂无收录' }}</dd>
            </div>
          </dl>
        </template>
        <div v-if="rows('sources').length" class="resource-sources">
          <h2>资料来源</h2>
          <p v-for="(source, index) in rows('sources')" :key="index">
            {{ source.title }} <span class="muted">{{ source.publisher }}</span>
          </p>
        </div>
      </template>
    </article>
  </section>
</template>

<style scoped>
.resource-detail-page {
  display: grid;
  gap: 20px;
  max-width: 1000px;
  margin: 0 auto;
  width: 100%;
}
.resource-navigation {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 12px;
  padding-top: 20px;
  font-size: 13px;
}
.resource-navigation a,
.resource-card a {
  color: #956446;
}
.resource-card {
  padding: clamp(20px, 4vw, 40px);
}
.resource-kind {
  color: #a17960;
  font-size: 12px;
}
.resource-card h1 {
  font-size: clamp(22px, 3vw, 30px);
  line-height: 1.6;
  margin: 12px 0 24px;
  overflow-wrap: anywhere;
}
.resource-card h2 {
  font-size: 17px;
  margin-top: 28px;
}
.resource-body {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 2;
  margin: 24px 0;
}
.question-options,
.course-nodes,
.school-programs {
  padding-left: 20px;
  line-height: 2.2;
}
.school-programs a {
  text-decoration: none;
}
.school-programs a:hover {
  text-decoration: underline;
}
.major-facts {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px;
  margin-top: 28px;
}
.major-facts dt {
  color: #9b8876;
  font-size: 12px;
}
.major-facts dd {
  margin: 8px 0 0;
  overflow-wrap: anywhere;
}
.resource-sources {
  margin-top: 32px;
  padding-top: 12px;
  border-top: 1px solid #eee5dc;
  font-size: 13px;
}
.resource-action {
  display: inline-block;
  margin-top: 20px;
}
.target-program-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  margin-top: 24px;
}
.target-program-error {
  color: #b91c1c;
}
@media (max-width: 600px) {
  .major-facts {
    grid-template-columns: 1fr;
  }
}
</style>
