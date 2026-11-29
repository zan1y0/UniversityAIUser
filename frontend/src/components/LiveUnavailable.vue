<!-- 文件说明：真实模式中尚未接入能力的说明组件，封装对应区域的展示和交互。 -->
<script setup lang="ts">
defineProps<{ capability: string }>();
</script>
<template>
  <div class="notice" role="status">
    <strong>{{ capability }}待接入</strong>
    <p>当前后端尚未提供这项业务能力。可切换至演示模式体验页面流程；真实模式不会生成示例结果。</p>
  </div>
</template>
