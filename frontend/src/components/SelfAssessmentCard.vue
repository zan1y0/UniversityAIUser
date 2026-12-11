<script setup lang="ts">
import { computed, ref } from 'vue';

/**
 * 主观题自评面板：学生对照参考答案自己判正误并填分。
 * 只负责收集输入，提交与落库由父组件调用对应接口完成。
 */
const props = defineProps<{ maxScore: number; busy?: boolean }>();
const emit = defineEmits<{ submit: [value: { correct: boolean; score: number }] }>();

const verdict = ref<boolean | null>(null);
const scoreText = ref('');
const warning = ref('');

const limit = computed(() => (Number.isFinite(props.maxScore) ? props.maxScore : 0));

/** 校验得分在 0 到满分之间且为数字，返回 null 表示输入不合法。 */
const parsedScore = computed<number | null>(() => {
  const text = scoreText.value.trim();
  if (!text) return null;
  if (!/^\d+(\.\d+)?$/.test(text)) return null;
  const value = Number(text);
  if (!Number.isFinite(value) || value < 0 || value > limit.value) return null;
  return value;
});

function submit() {
  warning.value = '';
  if (verdict.value === null) {
    warning.value = '请先判断这道题你答对了没有';
    return;
  }
  if (parsedScore.value === null) {
    warning.value = `请填写 0 到 ${limit.value} 之间的得分`;
    return;
  }
  if (verdict.value && parsedScore.value <= 0) {
    warning.value = '判为正确时得分要大于 0，否则请选「我答错了」';
    return;
  }
  emit('submit', { correct: verdict.value, score: parsedScore.value });
}
</script>

<template>
  <div class="self-assess">
    <b>请对照参考答案自评</b>
    <p class="muted small">
      系统不再用模型估分，由你自己判断对错并给分；跳过自评本题不计分，也不会进错题本。
    </p>
    <div class="self-verdict">
      <button
        type="button"
        class="btn secondary small"
        :class="{ on: verdict === true }"
        @click="verdict = true"
      >
        我答对了
      </button>
      <button
        type="button"
        class="btn secondary small"
        :class="{ on: verdict === false }"
        @click="verdict = false"
      >
        我答错了
      </button>
    </div>
    <label class="field">
      <span>自评得分（0 - {{ limit }}）</span>
      <input
        v-model="scoreText"
        class="q-input"
        type="text"
        inputmode="decimal"
        :placeholder="`0 - ${limit}`"
      />
    </label>
    <p v-if="warning" class="dash-error">{{ warning }}</p>
    <div class="question-actions">
      <button type="button" class="btn" :disabled="busy" @click="submit">
        {{ busy ? '提交中…' : '提交自评' }}
      </button>
      <span class="muted small">不提交直接下一题＝跳过，本题不计分</span>
    </div>
  </div>
</template>

<style scoped>
.self-assess {
  display: grid;
  gap: 10px;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--border);
}
.self-verdict {
  display: flex;
  gap: 10px;
}
.self-verdict .on {
  border-color: var(--c-accent);
  color: var(--c-accent);
}
</style>
