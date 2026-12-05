<template>
  <div class="ui-skeleton" :class="`ui-skeleton--${variant}`" :style="boxStyle" aria-hidden="true" />
</template>

<script setup>
import { computed } from 'vue'

/**
 * 骨架屏（2026-12-05，spec 附录 A.7）：替代页面上的"加载中…"文字。
 *
 * <p>为什么不用文字：文字加载态会让页面在数据到达时整体跳动一次（布局从一行字变成整块内容），
 * 骨架屏按最终布局占位，内容到位时只是原地填充，视觉上不跳。
 *
 * <p>动效只动 opacity（合成器线程），且整体包在 prefers-reduced-motion 里。
 */
const props = defineProps({
  /** text 单行文字块 / block 矩形块 / circle 圆形 */
  variant: { type: String, default: 'text' },
  /** 宽度（CSS 长度，text 变体默认 100%） */
  width: { type: String, default: '' },
  /** 高度（CSS 长度，text 变体默认 1em） */
  height: { type: String, default: '' }
})

const boxStyle = computed(() => ({
  width: props.width || undefined,
  height: props.height || undefined
}))
</script>

<style scoped>
.ui-skeleton {
  background: var(--paper-deep);
  border-radius: var(--radius-sm);
  animation: uiSkeletonPulse var(--dur-5) var(--ease-in-out) infinite alternate;
}
.ui-skeleton--text {
  display: block;
  width: 100%;
  height: 1em;
}
.ui-skeleton--block {
  display: block;
  width: 100%;
  height: 100%;
}
.ui-skeleton--circle {
  display: inline-block;
  width: 2em;
  height: 2em;
  border-radius: var(--radius-pill);
}
@keyframes uiSkeletonPulse {
  from { opacity: 0.55; }
  to { opacity: 1; }
}
@media (prefers-reduced-motion: reduce) {
  .ui-skeleton { animation: none; opacity: 0.7; }
}
</style>
