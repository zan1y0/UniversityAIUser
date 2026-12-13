<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import WorkspacePanels from '../components/WorkspacePanels.vue';
import TeachingComposer from '../components/TeachingComposer.vue';
import TeachingTaskItem from '../components/TeachingTaskItem.vue';
import TeachingTaskCard from '../components/TeachingTaskCard.vue';
import MasteryPanel from '../components/MasteryPanel.vue';
import { teaching } from '../api/teaching';
import { studentSubLabel } from '../domain/student-label';
import { analytics } from '../api/analytics';
import { useAppStore } from '../stores/app';
import type {
  MasteryEstimate,
  TeacherStudent,
  TeacherStudentSummary,
  TeachingClass,
  TeachingPublishClassTarget,
  TeachingTask,
  TeachingTeacher,
} from '../api/generated';

const app = useAppStore();
const route = useRoute();

const isTeacher = computed(() => app.user?.activeRole === 'TEACHER');
const has = (permission: string) => app.user?.permissions?.includes(permission) === true;

const tab = ref('');
const loading = ref(true);
const busy = ref(false);
const error = ref('');

const classes = ref<TeachingClass[]>([]);
const students = ref<TeacherStudent[]>([]);
const teachers = ref<TeachingTeacher[]>([]);
const tasks = ref<TeachingTask[]>([]);
const recipients = ref<TeachingPublishClassTarget[]>([]);

const filter = ref<'all' | 'open' | 'review' | 'closed'>('all');
const classFilter = ref('');

const selectedStudent = ref('');
const summary = ref<TeacherStudentSummary | null>(null);
const summaryLoading = ref(false);
const summaryError = ref('');

// 学生模型掌握度：与学生端同一接口，教师携带 studentId 由后端校验指导关系后代查。
const masteryItems = ref<MasteryEstimate[] | null>(null);
const masteryLoading = ref(false);
const masteryError = ref('');
const masteryVersion = ref('');
let mathSubjectId = '';

const rosters = ref<Record<string, TeacherStudent[]>>({});
const rosterLoading = ref('');

const newClassName = ref('');
const newClassCode = ref('');
const creating = ref(false);
const classError = ref('');
const joinCode = ref('');
const joining = ref(false);
const joinError = ref('');

const tabs = computed(() =>
  isTeacher.value
    ? [
        { id: 'publish', label: '发布任务' },
        { id: 'tasks', label: '任务与批改' },
        { id: 'people', label: '班级与学生' },
      ]
    : [
        { id: 'tasks', label: '我的任务' },
        { id: 'people', label: '老师与班级' },
      ],
);

const studentNames = computed(
  () => new Map(students.value.map((student) => [student.id, student.displayName])),
);
const classNames = computed(() => new Map(classes.value.map((item) => [item.id, item.name])));
const reviewCount = computed(
  () => tasks.value.filter((task) => task.status === 'submitted').length,
);
const openCount = computed(() => tasks.value.filter((task) => task.status === 'pending').length);
const gradedCount = computed(() => tasks.value.filter((task) => task.status === 'graded').length);
const connectedTeachers = computed(
  () => teachers.value.filter((teacher) => teacher.connected).length,
);

const classScoped = computed(() =>
  classFilter.value
    ? tasks.value.filter((task) => task.classId === classFilter.value)
    : tasks.value,
);
const teacherFilters = computed<{ id: 'all' | 'open' | 'review' | 'closed'; label: string }[]>(
  () => {
    const scoped = classScoped.value;
    const open = scoped.filter(
      (task) => task.status === 'pending' || task.status === 'submitted',
    ).length;
    const review = scoped.filter((task) => task.status === 'submitted').length;
    const closed = scoped.filter((task) =>
      ['completed', 'graded', 'cancelled'].includes(task.status),
    ).length;
    return [
      { id: 'all', label: `全部 ${scoped.length}` },
      { id: 'open', label: `进行中 ${open}` },
      { id: 'review', label: `待批改 ${review}` },
      { id: 'closed', label: `已结束 ${closed}` },
    ];
  },
);
const studentFilters: { id: 'all' | 'open' | 'review' | 'closed'; label: string }[] = [
  { id: 'all', label: '全部' },
  { id: 'open', label: '待完成' },
  { id: 'closed', label: '已结束' },
];

const filteredTasks = computed(() =>
  tasks.value.filter((task) => {
    if (classFilter.value && task.classId !== classFilter.value) return false;
    if (filter.value === 'all') return true;
    if (filter.value === 'review') return task.status === 'submitted';
    if (filter.value === 'open') return task.status === 'pending' || task.status === 'submitted';
    return ['completed', 'graded', 'cancelled'].includes(task.status);
  }),
);

const groups = computed(() => {
  const map = new Map<
    string,
    {
      id: string;
      title: string;
      description: string;
      deadline: string;
      createdAt: string;
      requiresSubmission: boolean;
      items: TeachingTask[];
    }
  >();
  for (const task of filteredTasks.value) {
    const key = task.publicationId ?? task.id;
    const group = map.get(key) ?? {
      id: key,
      title: task.title,
      description: task.description,
      deadline: task.deadline,
      createdAt: task.createdAt,
      requiresSubmission: task.requiresSubmission === true,
      items: [],
    };
    group.items.push(task);
    map.set(key, group);
  }
  return [...map.values()].sort(
    (left, right) => new Date(right.createdAt).getTime() - new Date(left.createdAt).getTime(),
  );
});

const submittedOfGroup = (items: TeachingTask[]) =>
  items.filter((task) => task.status === 'submitted' || task.status === 'graded').length;

const linkedTask = computed(() => (typeof route.query.task === 'string' ? route.query.task : ''));

function formatTime(value: string) {
  return new Date(value).toLocaleString('zh-CN');
}

async function load() {
  loading.value = true;
  error.value = '';
  try {
    if (isTeacher.value) {
      const [taskList, studentList, classList] = await Promise.all([
        has('teacher:task:read')
          ? teaching.teacherTasks()
          : Promise.resolve({ items: [] as TeachingTask[] }),
        has('teacher:student:list')
          ? teaching.students()
          : Promise.resolve({ items: [] as TeacherStudent[] }),
        has('teacher:class:manage')
          ? teaching.teacherClasses()
          : Promise.resolve({ items: [] as TeachingClass[] }),
      ]);
      tasks.value = taskList.items;
      students.value = studentList.items;
      classes.value = classList.items;
    } else {
      const [taskList, teacherList, classList] = await Promise.all([
        has('student:task:read')
          ? teaching.studentTasks()
          : Promise.resolve({ items: [] as TeachingTask[] }),
        has('student:teacher:manage')
          ? teaching.teachers()
          : Promise.resolve({ items: [] as TeachingTeacher[] }),
        has('student:class:manage')
          ? teaching.studentClasses()
          : Promise.resolve({ items: [] as TeachingClass[] }),
      ]);
      tasks.value = taskList.items;
      teachers.value = teacherList.items;
      classes.value = classList.items;
    }
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '教学数据读取失败，请稍后重试';
  } finally {
    loading.value = false;
  }
}

async function run(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    await action();
    await load();
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '操作未完成，请重试';
  } finally {
    busy.value = false;
  }
}

function updateTask(updated: TeachingTask) {
  tasks.value = tasks.value.map((task) => (task.id === updated.id ? updated : task));
}

function onPublished(count: number) {
  app.notify(`已发布 ${count} 份任务`);
  tab.value = 'tasks';
  filter.value = 'open';
  void load();
}

function publishToClass(classroom: TeachingClass) {
  recipients.value = [{ classId: classroom.id }];
  tab.value = 'publish';
}

async function showSummary(student: TeacherStudent) {
  if (selectedStudent.value === student.id) {
    selectedStudent.value = '';
    summary.value = null;
    masteryItems.value = null;
    masteryVersion.value = '';
    return;
  }
  selectedStudent.value = student.id;
  summary.value = null;
  summaryError.value = '';
  masteryItems.value = null;
  masteryError.value = '';
  masteryVersion.value = '';
  summaryLoading.value = true;
  masteryLoading.value = true;
  await Promise.all([loadSummary(student.id), loadMastery(student.id)]);
}

/** 读取学习统计摘要；与学生端的统计窗口保持一致（近七天）。 */
async function loadSummary(studentId: string): Promise<void> {
  summaryLoading.value = true;
  summaryError.value = '';
  try {
    summary.value = await teaching.summary(studentId);
  } catch (failure) {
    summaryError.value = failure instanceof Error ? failure.message : '学习概况读取失败';
  } finally {
    summaryLoading.value = false;
  }
}

/** 读取该学生的知识点掌握度；保留来源、样本数与融合权重，老师能看出这是模型结果还是规则降级。 */
async function loadMastery(studentId: string): Promise<void> {
  if (!studentId) return;
  masteryLoading.value = true;
  masteryError.value = '';
  try {
    if (!mathSubjectId) mathSubjectId = await analytics.mathSubjectId(new Date().getFullYear() + 1);
    const data = await analytics.mastery(mathSubjectId, studentId);
    masteryItems.value = data.items;
    masteryVersion.value = data.algorithmVersion || '';
  } catch (failure) {
    masteryItems.value = null;
    masteryError.value = failure instanceof Error ? failure.message : '掌握度读取失败';
  } finally {
    masteryLoading.value = false;
  }
}

async function toggleRoster(id: string) {
  if (rosters.value[id]) {
    const next = { ...rosters.value };
    delete next[id];
    rosters.value = next;
    return;
  }
  rosterLoading.value = id;
  try {
    rosters.value = { ...rosters.value, [id]: (await teaching.roster(id)).items };
  } catch (failure) {
    app.notify(failure instanceof Error ? failure.message : '花名册加载失败');
  } finally {
    rosterLoading.value = '';
  }
}

async function createClass() {
  classError.value = '';
  const name = newClassName.value.trim();
  const code = newClassCode.value.trim().toUpperCase();
  if (!name) {
    classError.value = '请填写班级名称';
    return;
  }
  if (!/^[A-Za-z0-9]{6,16}$/.test(code)) {
    classError.value = '班级编号需为 6–16 位字母或数字';
    return;
  }
  creating.value = true;
  try {
    await teaching.createClass(name, code);
    newClassName.value = '';
    newClassCode.value = '';
    app.notify('班级已创建，把编号发给学生即可加入');
    await load();
  } catch (failure) {
    classError.value = failure instanceof Error ? failure.message : '创建班级失败';
  } finally {
    creating.value = false;
  }
}

async function joinClass() {
  joinError.value = '';
  const code = joinCode.value.trim();
  if (!code) {
    joinError.value = '请输入班级编号';
    return;
  }
  joining.value = true;
  try {
    await teaching.joinClass(code.toUpperCase());
    joinCode.value = '';
    app.notify('已加入班级');
    await load();
  } catch (failure) {
    joinError.value = failure instanceof Error ? failure.message : '加入班级失败，请确认编号';
  } finally {
    joining.value = false;
  }
}

function leaveClass(classroom: TeachingClass) {
  if (!window.confirm(`退出「${classroom.name}」后，该班任务和成绩将从列表隐藏。确定退出？`))
    return;
  void run(async () => {
    await teaching.leaveClass(classroom.id);
    app.notify('已退出班级');
  });
}

function toggleTeacher(teacher: TeachingTeacher) {
  void run(async () => {
    if (teacher.connected) {
      await teaching.disconnect(teacher.id);
      app.notify('已撤销指导授权');
    } else {
      await teaching.connect(teacher.id);
      app.notify('已授权指导');
    }
  });
}

async function locateLinkedTask() {
  if (!linkedTask.value) return;
  tab.value = 'tasks';
  filter.value = 'all';
  classFilter.value = '';
  await nextTick();
  document.getElementById(`teaching-task-${linkedTask.value}`)?.scrollIntoView({ block: 'center' });
}

onMounted(async () => {
  tab.value = isTeacher.value ? 'publish' : 'tasks';
  await load();
  await locateLinkedTask();
});
</script>

<template>
  <div class="dash-kpi">
    <template v-if="isTeacher">
      <div class="dash-kpi-item">
        <p>班级</p>
        <b>{{ classes.length }}<small>个</small></b>
        <span>编号发给学生即可加入</span>
      </div>
      <div class="dash-kpi-item">
        <p>指导学生</p>
        <b>{{ students.length }}<small>位</small></b>
        <span>来自指导授权与班级成员</span>
      </div>
      <div class="dash-kpi-item">
        <p>待批改</p>
        <b>{{ reviewCount }}<small>份</small></b>
        <span>{{ reviewCount ? '在「任务与批改」里处理' : '暂无待批改作业' }}</span>
      </div>
      <div class="dash-kpi-item">
        <p>任务总数</p>
        <b>{{ tasks.length }}<small>份</small></b>
        <span>按发布批次汇总</span>
      </div>
    </template>
    <template v-else>
      <div class="dash-kpi-item">
        <p>指导老师</p>
        <b>{{ connectedTeachers }}<small>位</small></b>
        <span>授权后可查看学习概况</span>
      </div>
      <div class="dash-kpi-item">
        <p>班级</p>
        <b>{{ classes.length }}<small>个</small></b>
        <span>输入老师给的编号加入</span>
      </div>
      <div class="dash-kpi-item">
        <p>待完成</p>
        <b>{{ openCount }}<small>个</small></b>
        <span>含待提交作业</span>
      </div>
      <div class="dash-kpi-item">
        <p>已批改</p>
        <b>{{ gradedCount }}<small>个</small></b>
        <span>成绩与评语在任务里</span>
      </div>
    </template>
  </div>

  <p v-if="error" class="notice" role="alert">
    {{ error }}
    <button class="text-btn small" type="button" @click="load">重新加载</button>
  </p>

  <WorkspacePanels v-model="tab" :tabs="tabs" :label="isTeacher ? '教学工作台' : '学习支持'">
    <template #publish>
      <div class="panel-content panel-grid">
        <section class="card">
          <div class="card-heading">
            <h2>布置教学任务</h2>
            <span class="muted small">可一次发给多个班级</span>
          </div>
          <TeachingComposer
            v-model:recipients="recipients"
            :classes="classes"
            :students="students"
            @published="onPublished"
          />
        </section>
        <section class="card rail-card">
          <div class="card-heading"><h2>发布说明</h2></div>
          <p class="muted small">
            勾选整个班级即按当前成员发放；只想发给部分学生时，展开班级点「选择学生」。
          </p>
          <p class="muted small">
            同一次发布的任务共用标题与截止时间，学生在「我的任务」里提交后进入待批改。
          </p>
          <p class="muted small">
            勾选「要求提交作业并评分」后，学生需提交文本或附件，你才能给分。
          </p>
          <p v-if="!classes.length" class="muted small">
            还没有班级：先到「班级与学生」创建班级，再回到这里按班发布。
          </p>
        </section>
      </div>
    </template>

    <template #tasks>
      <div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>{{ isTeacher ? '任务与批改' : '老师布置的任务' }}</h2>
            <button class="text-btn small" type="button" :disabled="loading" @click="load">
              刷新
            </button>
          </div>
          <div class="filters">
            <template v-if="isTeacher">
              <button
                v-for="option in teacherFilters"
                :key="option.id"
                class="chip"
                :class="{ active: filter === option.id }"
                type="button"
                @click="filter = option.id"
              >
                {{ option.label }}
              </button>
              <select v-if="classes.length" v-model="classFilter" class="dl-input filter-select">
                <option value="">全部班级</option>
                <option v-for="classroom in classes" :key="classroom.id" :value="classroom.id">
                  {{ classroom.name }}
                </option>
              </select>
            </template>
            <template v-else>
              <button
                v-for="option in studentFilters"
                :key="option.id"
                class="chip"
                :class="{ active: filter === option.id }"
                type="button"
                @click="filter = option.id"
              >
                {{ option.label }}
              </button>
            </template>
          </div>

          <div v-if="loading" class="dash-empty-compact">正在读取教学任务…</div>

          <template v-else-if="isTeacher">
            <div v-if="!groups.length" class="dash-empty">
              <b>还没有任务</b>
              <p>先到「发布任务」给学生或班级布置一份任务。</p>
              <button
                class="btn secondary dash-empty-cta-sm"
                type="button"
                @click="tab = 'publish'"
              >
                去发布任务
              </button>
            </div>
            <details v-for="group in groups" :key="group.id" class="group" open>
              <summary>
                <strong>{{ group.title }}</strong>
                <span class="muted small">
                  截止 {{ formatTime(group.deadline) }} · 已提交
                  {{ submittedOfGroup(group.items) }}/{{ group.items.length }}
                  <template v-if="group.requiresSubmission"> · 需评分</template>
                </span>
              </summary>
              <p v-if="group.description" class="group-desc">{{ group.description }}</p>
              <div class="task-list">
                <TeachingTaskItem
                  v-for="task in group.items"
                  :key="task.id"
                  :task="task"
                  :student-name="studentNames.get(task.studentId)"
                  :class-name="task.classId ? classNames.get(task.classId) : undefined"
                  @updated="updateTask"
                />
              </div>
            </details>
          </template>

          <template v-else>
            <div v-if="!filteredTasks.length" class="dash-empty">
              <b>{{ filter === 'closed' ? '还没有已结束的任务' : '暂无教学任务' }}</b>
              <p>老师布置后会出现在这里；加入班级后可收到班级任务。</p>
            </div>
            <div v-else class="task-list">
              <TeachingTaskCard
                v-for="task in filteredTasks"
                :key="task.id"
                :task="task"
                :teacher="false"
                :person="teachers.find((teacher) => teacher.id === task.teacherId)?.displayName"
                :class-name="task.classId ? classNames.get(task.classId) : undefined"
                :linked="task.id === linkedTask"
                @updated="updateTask"
              />
            </div>
          </template>
        </section>
      </div>
    </template>

    <template #people>
      <div v-if="isTeacher" class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>班级管理</h2>
            <span class="muted small">共 {{ classes.length }} 个班级</span>
          </div>
          <form class="class-form" @submit.prevent="createClass">
            <label class="dl-field">
              <span>班级名称</span>
              <input v-model="newClassName" class="dl-input" maxlength="80" :disabled="creating" />
            </label>
            <label class="dl-field">
              <span>班级编号</span>
              <input
                v-model.trim="newClassCode"
                class="dl-input"
                maxlength="16"
                placeholder="6–16 位字母或数字"
                :disabled="creating"
              />
            </label>
            <button class="btn" type="submit" :disabled="creating">
              {{ creating ? '正在创建…' : '创建班级' }}
            </button>
          </form>
          <p v-if="classError" class="dl-error" role="alert">{{ classError }}</p>

          <div v-if="!classes.length" class="dash-empty-compact">
            还没有班级。创建班级后把编号发给学生，学生登录后在「老师与班级」输入即可加入。
          </div>
          <div v-else class="class-grid">
            <article v-for="classroom in classes" :key="classroom.id" class="class-card">
              <header>
                <b>{{ classroom.name }}</b>
                <span class="tag">编号 {{ classroom.code }}</span>
              </header>
              <p class="muted small">{{ classroom.memberCount }} 名学生</p>
              <div class="task-actions">
                <button class="btn secondary" type="button" @click="toggleRoster(classroom.id)">
                  {{ rosters[classroom.id] ? '收起花名册' : '查看花名册' }}
                </button>
                <button class="btn" type="button" @click="publishToClass(classroom)">
                  按此班发布
                </button>
              </div>
              <p v-if="rosterLoading === classroom.id" class="muted small" role="status">
                正在加载花名册…
              </p>
              <ul v-else-if="rosters[classroom.id]" class="roster">
                <li v-for="student in rosters[classroom.id]" :key="student.id">
                  {{ student.displayName }}<span v-if="studentSubLabel(student.loginName)" class="muted small">{{ studentSubLabel(student.loginName) }}</span>
                </li>
              </ul>
            </article>
          </div>
        </section>

        <section class="card">
          <div class="card-heading">
            <h2>我的指导学生</h2>
            <span class="muted small">共 {{ students.length }} 位</span>
          </div>
          <p v-if="!students.length" class="dash-empty-compact">
            暂无学生。学生加入你的班级或授权指导后会出现在这里。
          </p>
          <div v-else class="student-rows">
            <div v-for="student in students" :key="student.id" class="student-row">
              <div class="student-main">
                <b>{{ student.displayName }}</b>
                <span v-if="studentSubLabel(student.loginName)" class="muted small">{{ studentSubLabel(student.loginName) }}</span>
              </div>
              <button class="btn secondary" type="button" @click="showSummary(student)">
                {{ selectedStudent === student.id ? '收起概况' : '学习概况' }}
              </button>
              <div v-if="selectedStudent === student.id" class="summary-box">
                <p v-if="summaryLoading" class="muted small" role="status">正在读取学习概况…</p>
                <p v-else-if="summaryError" class="dl-error">{{ summaryError }}</p>
                <div v-else-if="summary" class="summary-grid">
                  <p>
                    近七天学习时长
                    <strong>{{ Math.round(summary.statistics.studyMinutes) }} 分钟</strong>
                  </p>
                  <p>
                    近七天练习次数<strong>{{ summary.statistics.attemptCount }}</strong>
                  </p>
                  <p>
                    近七天正确率
                    <strong>
                      {{
                        summary.statistics.correctRate === null
                          ? '暂无数据'
                          : (summary.statistics.correctRate * 100).toFixed(1) + '%'
                      }}
                    </strong>
                  </p>
                  <p>
                    个人计划完成
                    <strong
                      >{{ summary.completedPlanTaskCount }} / {{ summary.planTaskCount }}</strong
                    >
                  </p>
                  <p>
                    已完成模考成绩
                    <strong>
                      {{
                        summary.examScores
                          .map((score) => score.totalScore ?? '未评分')
                          .join('、') || '暂无成绩'
                      }}
                    </strong>
                  </p>
                </div>
                <MasteryPanel
                  class="summary-mastery"
                  :items="masteryItems"
                  :loading="masteryLoading"
                  :error="masteryError"
                  :algorithm-version="masteryVersion"
                  @retry="loadMastery(selectedStudent)"
                />
                <p class="muted small">
                  仅展示学习统计与模型掌握度摘要，不包含私人对话与附件。
                </p>
              </div>
            </div>
          </div>
        </section>
      </div>

      <div v-else class="panel-content panel-grid">
        <section class="card">
          <div class="card-heading">
            <h2>我的指导老师</h2>
            <span class="muted small">已授权 {{ connectedTeachers }} 位</span>
          </div>
          <p class="muted small">
            授权后老师可查看你的学习时长、练习正确率、计划完成情况和模考成绩摘要，并为你布置任务；私人对话和附件不会共享。
          </p>
          <p v-if="!teachers.length" class="dash-empty-compact">暂无可选择的老师。</p>
          <div v-else class="student-rows">
            <div v-for="teacher in teachers" :key="teacher.id" class="student-row">
              <div class="student-main">
                <b>{{ teacher.displayName }}</b>
                <span class="muted small">{{ teacher.connected ? '已授权指导' : '未授权' }}</span>
              </div>
              <button class="btn" type="button" :disabled="busy" @click="toggleTeacher(teacher)">
                {{ teacher.connected ? '撤销授权' : '授权指导' }}
              </button>
            </div>
          </div>
        </section>

        <section class="card">
          <div class="card-heading">
            <h2>我的班级</h2>
            <span class="muted small">共 {{ classes.length }} 个</span>
          </div>
          <form class="join-form" @submit.prevent="joinClass">
            <label class="dl-field">
              <span>班级编号</span>
              <input
                v-model.trim="joinCode"
                class="dl-input"
                maxlength="16"
                placeholder="向老师获取班级编号"
                :disabled="joining"
              />
            </label>
            <button class="btn" type="submit" :disabled="joining || !joinCode.trim()">
              {{ joining ? '正在加入…' : '加入班级' }}
            </button>
          </form>
          <p v-if="joinError" class="dl-error" role="alert">{{ joinError }}</p>
          <p v-if="!classes.length" class="dash-empty-compact">还没有加入班级。</p>
          <div v-else class="student-rows">
            <div v-for="classroom in classes" :key="classroom.id" class="student-row">
              <div class="student-main">
                <b>{{ classroom.name }}</b>
                <span class="muted small">
                  {{ classroom.teacherName }} · 编号 {{ classroom.code }} ·
                  {{ classroom.memberCount }} 人
                </span>
              </div>
              <button
                class="btn secondary"
                type="button"
                :disabled="busy"
                @click="leaveClass(classroom)"
              >
                退出班级
              </button>
            </div>
          </div>
        </section>
      </div>
    </template>
  </WorkspacePanels>
</template>

<style scoped>
.notice .text-btn {
  margin-left: 8px;
}
.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}
.filter-select {
  width: auto;
  min-width: 150px;
}
.group {
  padding: 10px 0;
  border-top: 1px solid #f1f2f4;
}
.group:first-of-type {
  border-top: 0;
}
.group > summary {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 10px;
  padding: 6px 0;
  cursor: pointer;
}
.group-desc {
  margin: 0 0 10px;
  font-size: 14px;
  color: #5b5853;
}
.task-list {
  display: grid;
  gap: 10px;
  margin-top: 8px;
}
.class-form {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr) auto;
  align-items: end;
  gap: 12px;
  margin-bottom: 8px;
}
.class-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: 12px;
  margin-top: 12px;
}
.class-card {
  display: grid;
  gap: 8px;
  padding: 14px;
  border: 1px solid #f2ece9;
  border-radius: 12px;
  background: #fcfcfc;
}
.class-card header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.class-card p {
  margin: 0;
}
.task-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.task-actions .btn {
  font-size: 13px;
}
.roster {
  margin: 4px 0 0;
  padding-left: 18px;
  display: grid;
  gap: 4px;
}
.roster li {
  font-size: 14px;
}
.roster .muted {
  margin-left: 8px;
}
.student-rows {
  display: grid;
  gap: 2px;
  margin-top: 8px;
}
.student-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 0;
  border-bottom: 1px solid #f1f2f4;
}
.student-main {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
}
.summary-box {
  flex-basis: 100%;
}
/* 掌握度面板嵌在概况里：去掉外层卡片阴影与内边距，避免出现卡片套卡片。 */
.summary-mastery {
  margin-top: 10px;
  padding: 0;
  border: 0;
  box-shadow: none;
  background: transparent;
}
.summary-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: 10px;
  margin: 6px 0;
}
.summary-grid p {
  margin: 0;
  padding: 12px;
  border-radius: 10px;
  background: #faf9f8;
  font-size: 13px;
  color: #647787;
}
.summary-grid strong {
  display: block;
  margin-top: 6px;
  font-size: 15px;
  color: #2f2c27;
}
.join-form {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 12px;
  margin-bottom: 8px;
}
.join-form .dl-field {
  flex: 1 1 200px;
}
@media (max-width: 900px) {
  .class-form {
    grid-template-columns: minmax(0, 1fr);
  }
  .class-form .btn {
    justify-self: start;
  }
}
</style>
