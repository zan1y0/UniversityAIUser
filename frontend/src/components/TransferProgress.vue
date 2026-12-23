<!-- 文件说明：文件传输进度浮层。上传/下载进行中时固定在左下角，可单独取消，失败项保留原因直到手动关闭。 -->
<script setup lang="ts">
import { useTransfersStore, type TransferItem } from '../stores/transfers';

const transfers = useTransfersStore();

function percent(item: TransferItem) {
  if (item.total > 0) return Math.round(item.ratio * 100);
  return item.status === 'done' ? 100 : 0;
}
function size(bytes: number) {
  if (!bytes) return '0 B';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
  return `${(bytes / 1024 / 1024 / 1024).toFixed(2)} GB`;
}
function label(item: TransferItem) {
  if (item.status === 'done') return '已完成';
  if (item.status === 'paused') return '已暂停';
  if (item.status === 'cancelled') return '已取消';
  if (item.status === 'failed') return '失败';
  return item.kind === 'upload' ? '上传中' : '下载中';
}
</script>

<template>
  <aside
    v-if="transfers.visible || transfers.finished.length"
    class="transfer-dock"
    aria-live="polite"
  >
    <div class="transfer-dock__head">
      <strong>文件传输</strong>
      <button type="button" class="transfer-dock__action" @click="transfers.clearFinished()">
        清除已结束
      </button>
    </div>
    <ul class="transfer-dock__list">
      <li
        v-for="item in transfers.items"
        :key="item.id"
        class="transfer-row"
        :class="`is-${item.status}`"
      >
        <div class="transfer-row__top">
          <span class="transfer-row__kind">{{ item.kind === 'upload' ? '上传' : '下载' }}</span>
          <span class="transfer-row__name" :title="item.title">{{ item.title }}</span>
          <button
            v-if="item.status === 'running'"
            type="button"
            class="transfer-row__action"
            @click="transfers.pause(item.id)"
          >
            暂停
          </button>
          <button
            v-if="item.status === 'paused'"
            type="button"
            class="transfer-row__action"
            @click="transfers.resume(item.id)"
          >
            继续
          </button>
          <button
            v-if="item.status === 'running' || item.status === 'paused'"
            type="button"
            class="transfer-row__action"
            @click="transfers.cancel(item.id)"
          >
            取消
          </button>
          <button
            v-else-if="item.status === 'failed'"
            type="button"
            class="transfer-row__action"
            @click="transfers.dismiss(item.id)"
          >
            关闭
          </button>
          <span v-else class="transfer-row__state">{{ label(item) }}</span>
        </div>
        <div
          class="transfer-row__bar"
          :class="{ 'is-indeterminate': item.status === 'running' && item.total <= 0 }"
          role="progressbar"
          :aria-valuenow="percent(item)"
          aria-valuemin="0"
          aria-valuemax="100"
          :aria-label="`${label(item)} ${item.title}`"
        >
          <i :style="{ width: percent(item) + '%' }" />
        </div>
        <div class="transfer-row__meta">
          <span>{{
            item.status === 'running' && item.total <= 0 ? '进行中' : percent(item) + '%'
          }}</span>
          <span
            >{{ size(item.loaded) }} / {{ item.total > 0 ? size(item.total) : '大小未知' }}</span
          >
        </div>
        <p v-if="item.status === 'failed'" class="transfer-row__error">{{ item.message }}</p>
      </li>
    </ul>
  </aside>
</template>

<style scoped>
.transfer-dock {
  position: fixed;
  left: 16px;
  bottom: 16px;
  z-index: 1200;
  box-sizing: border-box;
  width: min(320px, calc(100vw - 32px));
  max-height: min(46dvh, 420px);
  padding: 12px 14px;
  overflow: auto;
  border: 1px solid var(--c-line);
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 12px 32px rgb(31 29 25 / 12%);
}
.transfer-dock__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
  font-size: 13px;
  color: var(--c-text);
}
.transfer-dock__action,
.transfer-row__action {
  padding: 2px 8px;
  border: 1px solid var(--c-line);
  border-radius: 8px;
  background: var(--c-surface-soft);
  color: var(--c-text-2);
  font-size: 12px;
  cursor: pointer;
}
.transfer-dock__action:hover,
.transfer-row__action:hover {
  border-color: var(--c-accent-ring);
  color: var(--c-accent-text-strong);
}
.transfer-dock__list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.transfer-row__top {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
}
.transfer-row__kind {
  flex: none;
  padding: 1px 6px;
  border-radius: 6px;
  background: var(--c-accent-soft);
  color: var(--c-accent-text-strong);
}
.transfer-row__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  color: var(--c-text);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.transfer-row__state {
  flex: none;
  color: var(--c-muted);
  font-size: 12px;
}
.transfer-row__bar {
  position: relative;
  height: 6px;
  margin: 6px 0 4px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--c-line-soft);
}
.transfer-row__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--c-accent);
  transition: width 0.2s ease;
}
.transfer-row__bar.is-indeterminate i {
  width: 36% !important;
  animation: transfer-slide 1.2s ease-in-out infinite;
}
.transfer-row__meta {
  display: flex;
  justify-content: space-between;
  color: var(--c-muted);
  font-size: 11px;
}
.transfer-row__error {
  margin: 4px 0 0;
  color: #b4441f;
  font-size: 11px;
  line-height: 1.5;
}
.transfer-row.is-failed .transfer-row__bar i {
  background: #b4441f;
}
.transfer-row.is-done .transfer-row__bar i {
  background: #3f8f5f;
}
.transfer-row.is-paused .transfer-row__bar i {
  background: #c08b5c;
}
@keyframes transfer-slide {
  from {
    transform: translateX(-100%);
  }
  to {
    transform: translateX(280%);
  }
}
</style>
