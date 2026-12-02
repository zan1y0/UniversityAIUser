<script setup lang="ts">
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, onMounted, reactive, ref } from 'vue';
import { execute } from '../api/contract';
import { ApiError } from '../api/client';
import { localDate } from '../domain/logic';
import type {
  AvatarAsset,
  Checkin,
  ReminderPreferences,
  StudySupervisionState,
  Supervision,
} from '../api/generated';

const today = localDate();
const state = ref<StudySupervisionState | null>(null);
const checkin = ref<Checkin | null>(null);
const reply = ref('');
const input = ref('');
const busy = ref(false);
const errorText = ref('');
const notice = ref('');

const supervision = ref<Supervision | null>(null);
const supervisionBusy = ref(false);
const supervisionError = ref('');

const reminder = ref<ReminderPreferences | null>(null);
const reminderForm = reactive<{
  enabled: boolean;
  time: string;
  mode: 'scholar' | 'gentle' | 'strict';
}>({ enabled: false, time: '20:00', mode: 'gentle' });
const reminderBusy = ref(false);
const reminderError = ref('');
const reminderNotice = ref('');

const assets = ref<AvatarAsset[]>([]);
const assetError = ref('');

const supervisionMode: Record<string, string> = {
  scholar: '学长式',
  gentle: '温和式',
  strict: '严格式',
};

const modeText: Record<string, string> = {
  GENTLE: '温和陪伴',
  STRICT: '严格督学',
  FOCUS: '专注模式',
};

const doneCount = computed(() => state.value?.tasks.filter((t) => t.started).length ?? 0);
const streak = computed(() => checkin.value?.streakDays ?? 0);

function msg(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback;
}

async function load() {
  busy.value = true;
  errorText.value = '';
  try {
    state.value = await execute('op099', { query: { date: today } });
  } catch (error) {
    errorText.value = msg(error, '督学状态读取失败，请稍后重试');
  } finally {
    busy.value = false;
  }
  await loadSupervision();
}

async function loadSupervision() {
  supervisionBusy.value = true;
  supervisionError.value = '';
  try {
    supervision.value = await execute('op016', { query: { date: today } });
  } catch (error) {
    supervision.value = null;
    supervisionError.value = msg(error, '今日督学摘要读取失败');
  } finally {
    supervisionBusy.value = false;
  }
}

async function loadReminder() {
  try {
    const value = await execute('op017', {});
    reminder.value = value;
    reminderForm.enabled = value.enabled;
    reminderForm.time = value.time;
    reminderForm.mode = value.mode;
  } catch (error) {
    reminderError.value = msg(error, '提醒设置读取失败');
  }
}

async function saveReminder() {
  const current = reminder.value;
  if (!current) {
    reminderError.value = '提醒设置还没读取到，先刷新一次。';
    return;
  }
  if (!/^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(reminderForm.time)) {
    reminderError.value = '提醒时间要用 24 小时制，例如 20:30。';
    return;
  }
  reminderBusy.value = true;
  reminderError.value = '';
  reminderNotice.value = '';
  try {
    const updated = await execute('op018', {
      body: {
        enabled: reminderForm.enabled,
        time: reminderForm.time,
        mode: reminderForm.mode,
        version: current.version,
      },
    });
    reminder.value = updated;
    reminderNotice.value = updated.enabled ? `已开启，每天 ${updated.time} 提醒` : '已关闭督学提醒';
  } catch (error) {
    reminderError.value = msg(error, '提醒设置保存失败');
  } finally {
    reminderBusy.value = false;
  }
}

async function loadAssets() {
  try {
    assets.value = (await execute('op011', {})).items;
  } catch (error) {
    assetError.value = msg(error, '数字人素材读取失败');
  }
}

async function doCheckin() {
  busy.value = true;
  notice.value = '正在打卡…';
  try {
    checkin.value = await execute(
      'op015',
      { body: { localDate: today } },
      { key: crypto.randomUUID() },
    );
    notice.value = `打卡成功，连续 ${checkin.value.streakDays} 天`;
  } catch (error) {
    errorText.value = msg(error, '打卡失败，今天可能已经打过');
    notice.value = '';
  } finally {
    busy.value = false;
  }
}

async function startTask(taskId: string) {
  busy.value = true;
  try {
    await execute('op100', { path: { taskId }, body: { action: 'START' } });
    notice.value = '已开始这项功课';
    await load();
  } catch (error) {
    errorText.value = msg(error, '更新功课状态失败');
  } finally {
    busy.value = false;
  }
}

async function talk() {
  const text = input.value.trim();
  if (!text) return;
  busy.value = true;
  errorText.value = '';
  reply.value = '';
  try {
    const accepted = await execute(
      'op014',
      { body: { text, contextId: crypto.randomUUID() } },
      { key: crypto.randomUUID() },
    );
    let answer = '研小途正在想，稍后可以在消息里看到回复。';
    for (let i = 0; i < 15; i += 1) {
      const job = await execute('op009', { path: { id: accepted.jobId } });
      if (job.status === 'completed') {
        const result = job.result as unknown as { text?: string } | null;
        if (result && typeof result.text === 'string') answer = result.text;
        break;
      }
      if (job.status === 'failed' || job.status === 'cancelled') break;
      await new Promise((resolve) => setTimeout(resolve, 1000));
    }
    reply.value = answer;
    input.value = '';
  } catch (error) {
    errorText.value = msg(error, '研小途暂时没有回应');
  } finally {
    busy.value = false;
  }
}

onMounted(() => {
  void load();
  void loadReminder();
  void loadAssets();
});
</script>

<template>
  <div class="dash-strip">
    <div class="strip-left">
      <span class="strip-dot"></span>陪伴督学<span class="strip-sep">·</span>
      {{ modeText[state?.mode ?? 'GENTLE'] || state?.mode }}<span class="strip-sep">·</span
      >{{ today }}
    </div>
    <div class="strip-right">
      {{ notice || `${doneCount}/${state?.tasks.length ?? 0} 项功课已开始` }}
    </div>
  </div>

  <div class="dash-kpi three">
    <div class="dash-kpi-item">
      <span>陪伴模式</span>
      <b class="dash-kpi-word">{{ modeText[state?.mode ?? 'GENTLE'] || '温和陪伴' }}</b>
      <em>{{ state?.reminders.length ?? 0 }} 条提醒</em>
    </div>
    <div class="dash-kpi-item">
      <span>连续打卡</span>
      <b>{{ streak }}<small>天</small></b>
      <em>{{ checkin ? '今天已打卡' : '今天还没打卡' }}</em>
    </div>
    <div class="dash-kpi-item">
      <span>今日功课</span>
      <b>{{ doneCount }}/{{ state?.tasks.length ?? 0 }}<small>项</small></b>
      <em>{{ state?.timers.length ?? 0 }} 个专注计时</em>
    </div>
  </div>

  <WorkspacePanels
    :tabs="[
      { id: 'main', label: '陪伴与任务' },
      { id: 'secondary', label: '打卡与专注' },
    ]"
    ><template #main
      ><div class="panel-content">
        <section class="card">
          <div class="card-heading">
            <h2>今天的功课</h2>
            <span class="muted small">{{ notice }}</span>
          </div>
          <div v-if="!state?.tasks.length" class="dash-empty">
            <h3>今天还没有安排</h3>
            <p>去学习计划里生成一份，功课会自动同步到这里。</p>
            <RouterLink to="/planning" class="btn secondary">去制定计划</RouterLink>
          </div>
          <div v-else class="dash-list">
            <div v-for="task in state.tasks" :key="task.id" class="dash-row">
              <div class="dash-row-main">
                <div class="dash-row-title">{{ task.title }}</div>
                <div class="dash-row-meta">
                  {{ task.scheduledAt ? task.scheduledAt.slice(11, 16) : '时间待定' }} ·
                  {{ task.started ? '已开始' : '未开始' }}
                </div>
              </div>
              <button
                class="btn secondary dash-row-btn"
                :disabled="busy || task.started"
                @click="startTask(task.id)"
              >
                {{ task.started ? '进行中' : '开始' }}
              </button>
            </div>
          </div>
        </section>
        <section class="card">
          <div class="card-heading">
            <h2>今天的督学摘要</h2>
            <span class="muted small">
              {{ supervisionBusy ? '读取中…' : supervision ? supervision.date : '还没有摘要' }}
            </span>
          </div>
          <p v-if="supervision" class="supervise-msg">{{ supervision.message }}</p>
          <ul v-if="supervision" class="rail-stats supervise-stats">
            <li>
              <span>计划</span><b>{{ supervision.plannedTasks }}</b>
            </li>
            <li>
              <span>已完成</span><b>{{ supervision.completedTasks }}</b>
            </li>
            <li>
              <span>逾期</span><b>{{ supervision.overdueTaskIds.length }}</b>
            </li>
            <li>
              <span>口吻</span><b>{{ supervisionMode[supervision.mode] || supervision.mode }}</b>
            </li>
          </ul>
          <p v-if="supervisionError" class="dash-error">{{ supervisionError }}</p>
          <p v-if="supervision?.overdueTaskIds.length" class="dash-notice">
            有 {{ supervision.overdueTaskIds.length }} 项功课已经逾期，先把它们处理掉。
          </p>
        </section>
        <section class="card">
          <div class="card-heading">
            <h2>和研小途说一句</h2>
            <span class="muted small">{{ busy ? '思考中…' : '说点什么' }}</span>
          </div>
          <label class="field">
            <span>我想说</span>
            <textarea
              v-model="input"
              rows="3"
              placeholder="例如：今天有点累，只能学半小时"
            ></textarea>
          </label>
          <button class="btn" :disabled="busy || !input.trim()" @click="talk">发送</button>
          <p v-if="reply" class="companion-reply">{{ reply }}</p>
          <p v-if="errorText" class="dash-error">{{ errorText }}</p>
        </section>
      </div></template
    ><template #secondary
      ><div class="panel-content panel-grid">
        <section class="card rail-card">
          <div class="card-heading"><h2>今日打卡</h2></div>
          <p class="muted small">
            {{ checkin ? `连续 ${checkin.streakDays} 天，保持住。` : '打卡记录会累计连续天数。' }}
          </p>
          <button class="btn secondary block" :disabled="busy" @click="doCheckin">打卡</button>
        </section>
        <section class="card rail-card">
          <div class="card-heading">
            <h2>督学提醒</h2>
            <span class="muted small">{{
              reminder ? (reminder.enabled ? '已开启' : '已关闭') : '未加载'
            }}</span>
          </div>
          <label class="check-row">
            <input v-model="reminderForm.enabled" type="checkbox" />每天提醒我学习
          </label>
          <label class="field">
            <span>提醒时间</span>
            <input v-model="reminderForm.time" type="time" />
          </label>
          <label class="field">
            <span>提醒口吻</span>
            <select v-model="reminderForm.mode">
              <option value="scholar">学长式</option>
              <option value="gentle">温和式</option>
              <option value="strict">严格式</option>
            </select>
          </label>
          <button
            class="btn secondary block"
            :disabled="reminderBusy || !reminder"
            @click="saveReminder"
          >
            {{ reminderBusy ? '保存中…' : '保存提醒设置' }}
          </button>
          <p v-if="reminderNotice" class="muted small">{{ reminderNotice }}</p>
          <p v-if="reminderError" class="dash-error">{{ reminderError }}</p>
        </section>
        <section class="card rail-card">
          <div class="card-heading"><h2>专注计时</h2></div>
          <p v-if="!state?.timers.length" class="muted small">还没有进行中的计时。</p>
          <ul v-else class="rail-notes">
            <li v-for="timer in state.timers" :key="timer.id">
              <b>{{ timer.focusStart ? timer.focusStart.slice(11, 16) : '—' }} 开始</b>
              <span class="muted">{{ timer.focusEnd ? '已结束' : '计时中' }}</span>
            </li>
          </ul>
          <RouterLink to="/practice" class="btn secondary block">去做一组题</RouterLink>
        </section>
        <section class="card rail-card">
          <div class="card-heading">
            <h2>数字人形象</h2>
            <span class="muted small">{{ assets.length }} 套</span>
          </div>
          <p v-if="!assets.length" class="muted small">
            {{ assetError || '当前账号没有额外可选形象，默认使用研小途。' }}
          </p>
          <div v-else class="asset-list">
            <figure v-for="asset in assets" :key="asset.shapeId" class="asset-item">
              <img :src="asset.previewUrl" :alt="asset.name" />
              <figcaption>
                <b>{{ asset.name }}</b>
                <span
                  >{{ asset.actionCodes.length }} 个动作 · {{ asset.voices.length }} 种音色</span
                >
              </figcaption>
            </figure>
          </div>
        </section>
      </div></template
    ></WorkspacePanels
  >
</template>

<style scoped>
.block {
  width: 100%;
  margin-top: 8px;
}
.dash-error {
  margin: 8px 0 0;
  font-size: 11.5px;
  color: #b91c1c;
}
.companion-reply {
  margin: 10px 0 0;
  padding: 10px 12px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--c-accent-ink);
  background: var(--c-accent-soft);
  border: 1px solid var(--c-accent-border);
  border-radius: 10px;
}
.supervise-msg {
  margin: 8px 0 10px;
  padding: 10px 12px;
  font-size: 12.5px;
  line-height: 1.8;
  color: #374151;
  background: var(--c-surface-soft);
  border: 1px solid var(--c-line-soft);
  border-radius: 10px;
}
.supervise-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.supervise-stats li {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 10px;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
}
.supervise-stats span {
  font-size: 10.5px;
  color: var(--c-muted);
}
.supervise-stats b {
  font-size: 15px;
  color: #111827;
}
.check-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 12px;
  color: #374151;
}
.asset-list {
  display: grid;
  gap: 8px;
}
.asset-item {
  display: flex;
  gap: 10px;
  align-items: center;
  margin: 0;
  padding: 8px;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
}
.asset-item img {
  width: 56px;
  height: 56px;
  object-fit: cover;
  border-radius: 6px;
  background: var(--c-surface-soft);
}
.asset-item figcaption {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.asset-item b {
  font-size: 12px;
  color: #111827;
}
.asset-item span {
  font-size: 10.5px;
  color: var(--c-muted);
}
</style>
