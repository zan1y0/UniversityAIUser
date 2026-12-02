<script setup lang="ts">
import { debounce, useClickGuard } from '../composables/useClickGuard';
import WorkspacePanels from '../components/WorkspacePanels.vue';
import { computed, ref, watch, onBeforeUnmount } from 'vue';
import { schools } from '../data/demo';
import type { School } from '../domain/types';
import { useAppStore } from '../stores/app';
import { useLoad } from '../composables/useLoad';
import { backend } from '../api/backend';
import AsyncState from '../components/AsyncState.vue';
import AppIcon from '../components/AppIcon.vue';
const app = useAppStore();
const { status, error, run } = useLoad();
const view = ref<'list' | 'compare'>('list');
const major = ref('计算机技术');
const score = ref(340);
const region = ref('全部地区');
const difficulty = ref('全部梯度');
const list = ref<School[]>(app.mode === 'demo' ? schools : []);
const selected = ref<string[]>([]);
const filtered = computed(() =>
  list.value.filter(
    (s) =>
      (major.value === '全部专业' || s.major === major.value) &&
      (region.value === '全部地区' || s.region === region.value) &&
      (difficulty.value === '全部梯度' || s.difficulty === difficulty.value),
  ),
);
const comparison = computed(() => list.value.filter((s) => selected.value.includes(s.id)));
const scoreGap = (s: School) => score.value - s.line;
const tiers = [
  { label: '冲刺', cls: 'reach' },
  { label: '稳妥', cls: 'match' },
  { label: '保底', cls: 'safety' },
];
const groups = computed(() =>
  tiers
    .map((tier) => ({
      ...tier,
      items: filtered.value
        .filter((s) => s.difficulty === tier.label)
        .sort((a, b) => b.line - a.line),
    }))
    .filter((group) => group.items.length > 0),
);
function openCompare() {
  if (!comparison.value.length) return;
  view.value = 'compare';
  window.scrollTo({ top: 0 });
}
async function search() {
  if (status.value === 'loading') return;
  if (app.mode === 'live') {
    view.value = 'list';
    list.value = [];
    selected.value = [];
    const result = await run(() => backend.schools(major.value, score.value));
    if (result) list.value = result;
  } else app.notify(`已按专业、地区与梯度筛选 ${filtered.value.length} 所示例院校`);
}
const searchGuard = useClickGuard(search, { cooldown: 500 });
const delayedSearch = debounce(() => {
  void searchGuard.trigger();
}, 400);
watch([major, score, region, difficulty], () => {
  if (app.mode === 'live') delayedSearch();
});
onBeforeUnmount(() => delayedSearch.cancel());
function compare(id: string) {
  if (selected.value.includes(id)) selected.value = selected.value.filter((v) => v !== id);
  else if (selected.value.length < 4) selected.value.push(id);
  else app.notify('最多同时对比 4 所院校');
}
</script>
<template>
  <section v-show="view === 'list'">
    <WorkspacePanels
      :tabs="[
        { id: 'main', label: '院校筛选' },
        { id: 'secondary', label: '院校对比' },
      ]"
      ><template #main
        ><div class="panel-content">
          <form class="card school-filters" @submit.prevent="searchGuard.trigger()">
            <div class="card-heading"><h2>筛选条件</h2></div>
            <div class="dash-toolbar">
              <label class="field"
                >本科 / 目标专业<select v-model="major">
                  <option
                    v-for="m in [
                      '计算机技术',
                      '软件工程',
                      '教育学',
                      '工商管理',
                      '临床医学',
                      '全部专业',
                    ]"
                    :key="m"
                  >
                    {{ m }}
                  </option>
                </select></label
              >
              <label class="field"
                >参考分数<input v-model.number="score" type="number" min="0" max="500" required
              /></label>
              <label class="field"
                >意向地区<select v-model="region">
                  <option
                    v-for="r in ['全部地区', '华东', '华北', '华南', '华中', '西部']"
                    :key="r"
                  >
                    {{ r }}
                  </option>
                </select></label
              >
              <label class="field"
                >目标梯度<select v-model="difficulty">
                  <option v-for="d in ['全部梯度', '冲刺', '稳妥', '保底']" :key="d">
                    {{ d }}
                  </option>
                </select></label
              >
              <button class="btn" :disabled="status === 'loading'">
                <AppIcon name="search" :size="15" />查看推荐
              </button>
            </div>
            <p class="school-note">真实接口当前仅接收专业与分数；地区与梯度在返回结果中筛选。</p>
          </form>

          <AsyncState :status="status" :error="error" @retry="search" />

          <section class="card">
            <div class="card-heading">
              <h2>推荐院校</h2>
              <span class="muted small">{{ filtered.length }} 所 · 按参考线排序展示</span>
            </div>
            <div v-if="!filtered.length && status !== 'loading'" class="dash-empty">
              <span class="dash-empty-icon"><AppIcon name="school" :size="20" /></span>
              <h3>没有匹配的院校</h3>
              <p>试试放宽地区或梯度，或者换一个目标专业。</p>
            </div>
            <div v-else class="dash-list">
              <div v-for="group in groups" :key="group.label" class="school-group">
                <div class="group-head">
                  <span class="tier-dot" :class="group.cls"></span>
                  <b>{{ group.label }}</b>
                  <span class="group-count">{{ group.items.length }} 所</span>
                </div>
                <div v-for="s in group.items" :key="s.id" class="dash-row">
                  <div class="dash-row-main">
                    <div class="dash-row-title">
                      {{ s.name }}
                      <span
                        class="tag"
                        :class="
                          s.difficulty === '冲刺'
                            ? 'orange'
                            : s.difficulty === '保底'
                              ? 'green'
                              : ''
                        "
                        >{{ s.difficulty }}</span
                      >
                    </div>
                    <p class="dash-row-meta">
                      {{ s.region }} · {{ s.major }} · 报录比 {{ s.ratio }} · {{ s.scoreRange }}
                    </p>
                  </div>
                  <div class="dash-row-col">
                    <span>参考线</span>
                    <b>{{ s.line }}</b>
                  </div>
                  <div class="dash-row-col">
                    <span>招生</span>
                    <b>{{ s.enrollment }}</b>
                  </div>
                  <div class="dash-row-col">
                    <span>分数差</span>
                    <b :class="scoreGap(s) >= 0 ? 'ok' : 'warn'"
                      >{{ scoreGap(s) > 0 ? '+' : '' }}{{ scoreGap(s) }}</b
                    >
                  </div>
                  <button
                    class="btn secondary dash-row-btn"
                    :class="{ light: selected.includes(s.id) }"
                    @click="compare(s.id)"
                  >
                    {{ selected.includes(s.id) ? '已加入' : '加入对比' }}
                  </button>
                </div>
              </div>
            </div>
          </section>
        </div></template
      ><template #secondary
        ><div class="panel-content panel-grid">
          <section class="card">
            <div class="card-heading">
              <h2>对比清单</h2>
              <span class="muted small">{{ comparison.length }} / 4</span>
            </div>
            <div v-if="!comparison.length" class="rail-hint">
              还没有加入院校。<br />在左侧列表点「加入对比」，最多 4 所。
            </div>
            <ul v-else class="rail-list">
              <li v-for="s in comparison" :key="s.id">
                <div>
                  <strong>{{ s.name }}</strong>
                  <span>{{ s.line }} 分 · {{ s.enrollment }} 人</span>
                </div>
                <button class="icon-btn" :aria-label="`移除${s.name}`" @click="compare(s.id)">
                  <AppIcon name="close" :size="14" />
                </button>
              </li>
            </ul>
            <button
              class="btn secondary stretch"
              :disabled="!comparison.length"
              @click="openCompare"
            >
              查看对比
            </button>
            <p class="rail-hint">至少选 2 所才能对比，最多 4 所。</p>
          </section>
          <section class="card">
            <div class="card-heading"><h2>择校提醒</h2></div>
            <ul class="rail-notes">
              <li>分数线为公开信息整理，以院校当年公告为准。</li>
              <li>报录比反映竞争强度，不代表个人录取概率。</li>
              <li>冲刺 / 稳妥 / 保底建议各选 1–2 所，形成梯度。</li>
            </ul>
          </section>
        </div></template
      ></WorkspacePanels
    >
  </section>

  <section v-show="view === 'compare'">
    <div class="dash-notice school-cmp-notice">
      <strong>录取概率暂不可计算</strong>
      <p>
        需要同口径的真实招生数据、考生信息与已验证模型。当前不提供虚构的录取百分比。{{
          app.mode === 'demo' ? '以下仅展示示例分数差及风险提示。' : ''
        }}
      </p>
    </div>

    <section class="card">
      <div class="card-heading">
        <h2>
          院校对比
          <span class="muted small">{{ comparison.length }} 所 · 参考分数 {{ score }} 分</span>
        </h2>
        <button class="text-btn" @click="view = 'list'">返回院校列表</button>
      </div>
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>对比项</th>
              <th v-for="s in comparison" :key="s.id">{{ s.name }}</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td>专业</td>
              <td v-for="s in comparison" :key="s.id">{{ s.major }}</td>
            </tr>
            <tr>
              <td>分数线</td>
              <td v-for="s in comparison" :key="s.id">{{ s.line }}</td>
            </tr>
            <tr>
              <td>分数差</td>
              <td v-for="s in comparison" :key="s.id">
                <span :class="scoreGap(s) >= 0 ? 'ok' : 'warn'"
                  >{{ scoreGap(s) > 0 ? '+' : '' }}{{ scoreGap(s) }}</span
                >
              </td>
            </tr>
            <tr>
              <td>招生人数</td>
              <td v-for="s in comparison" :key="s.id">{{ s.enrollment }}</td>
            </tr>
            <tr>
              <td>报录比</td>
              <td v-for="s in comparison" :key="s.id">{{ s.ratio }}</td>
            </tr>
            <tr>
              <td>风险提示</td>
              <td v-for="s in comparison" :key="s.id">{{ s.risk }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </section>
</template>

<style scoped>
.school-filters {
  padding: 16px 18px;
}
.school-note {
  margin: 12px 0 0;
  padding-top: 10px;
  border-top: 1px dashed var(--c-line);
  font-size: 11px;
  color: var(--c-muted-2);
}
.school-group + .school-group {
  margin-top: 2px;
}
.group-head {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 0 -8px;
  padding: 7px 8px;
  border-radius: 6px;
  background: #f7fafc;
  font-size: 11.5px;
  color: var(--c-text);
}
.group-head b {
  font-size: 11.5px;
  font-weight: 600;
}
.group-count {
  margin-left: auto;
  font-size: 11px;
  color: var(--c-muted-2);
}
.tier-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: none;
}
.tier-dot.reach {
  background: #d97706;
}
.tier-dot.match {
  background: var(--c-accent);
}
.tier-dot.safety {
  background: #2f7d5d;
}
.school-cmp-notice {
  margin: 0 0 18px;
}
.table-wrap .ok {
  color: #047857;
  font-weight: 600;
}
.table-wrap .warn {
  color: #b45309;
  font-weight: 600;
}
.table-wrap table {
  table-layout: fixed;
}
.table-wrap th:first-child,
.table-wrap td:first-child {
  width: 112px;
}
</style>
