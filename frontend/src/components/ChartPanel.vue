<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { init, use, type EChartsType, type EChartsCoreOption } from 'echarts/core';
import { LineChart, RadarChart, BarChart } from 'echarts/charts';
import {
  GridComponent,
  TooltipComponent,
  RadarComponent,
  LegendComponent,
} from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';
use([
  LineChart,
  RadarChart,
  BarChart,
  GridComponent,
  TooltipComponent,
  RadarComponent,
  LegendComponent,
  CanvasRenderer,
]);
const props = defineProps<{ option: EChartsCoreOption; summary: string; chartHeight?: string }>();
// 排行榜类图表条数多，需要比默认 210px 更高的容器；不传则沿用 .chart 的默认高度。
const style = computed(() => (props.chartHeight ? { height: props.chartHeight } : undefined));
const el = ref<HTMLDivElement>();
let chart: EChartsType | undefined;
let observer: ResizeObserver | undefined;
const reduceMotion =
  typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
onMounted(() => {
  if (el.value) {
    chart = init(el.value);
    // 首次渲染允许播放入场动画；系统开启“减少动态效果”时直接关闭。
    chart.setOption({ ...props.option, animation: !reduceMotion });
    observer = new ResizeObserver(() => chart?.resize());
    observer.observe(el.value);
  }
});
watch(
  () => props.option,
  (value) => {
    if (!chart) return;
    // 刷新或切换时间范围时只做无动画的合并更新，避免每次数据变化都重播整图入场动画。
    chart.setOption({ ...value, animation: false }, true);
  },
  { deep: true },
);
onBeforeUnmount(() => {
  observer?.disconnect();
  chart?.dispose();
});
</script>
<template>
  <div ref="el" class="chart" :style="style" role="img" :aria-label="summary"></div>
  <p class="chart-summary">{{ summary }}</p>
</template>
