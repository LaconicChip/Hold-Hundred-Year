<template>
  <div class="ui-card" :class="[`ui-card--${tone}`, { 'ui-card--flat': flat }]">
    <header v-if="$slots.head || title" class="ui-card__head">
      <slot name="head">
        <span class="ui-card__title">
          <SvgIcon v-if="icon" :name="icon" class="ui-card__icon" />{{ title }}
        </span>
      </slot>
    </header>
    <div class="ui-card__body">
      <slot />
    </div>
    <footer v-if="$slots.foot" class="ui-card__foot">
      <slot name="foot" />
    </footer>
  </div>
</template>

<script setup>
import SvgIcon from '@/components/SvgIcon.vue'

/**
 * 卡片（2026-12-05，spec 附录 A.7 组件收敛）：吃掉现存的 6 种卡片类。
 *
 * <p><b>两种面</b>：默认面（--card 抬起来一层 + 1px 线）给内容区；
 * flat 面（--paper-deep 下沉一层、无描边）给"纸上的表格/工具条"这类不该浮起来的东西。
 * 墨描边 + 硬阴影只留给真正浮起来的东西（弹窗/浮层/头条/主按钮），卡片不配。
 */
defineProps({
  title: { type: String, default: '' },
  icon: { type: String, default: '' },
  /** paper 默认抬一层 / sunken 下沉一层 */
  tone: { type: String, default: 'paper' },
  /** 去掉描边（用于表格容器这类不该有框的东西） */
  flat: { type: Boolean, default: false }
})
</script>

<style scoped>
.ui-card {
  border-radius: var(--radius);
  border: var(--border-thin);
  background: var(--card);
  overflow: hidden;
}
.ui-card--sunken {
  background: var(--paper-deep);
}
.ui-card--flat {
  border: 0;
}
.ui-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: var(--sp-3) var(--sp-4);
  border-bottom: var(--border-thin);
}
.ui-card__title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-base);
  font-weight: 800;
}
.ui-card__icon {
  width: 1em;
  height: 1em;
  color: var(--brand);
}
.ui-card__body {
  padding: var(--sp-4);
}
.ui-card__foot {
  padding: var(--sp-3) var(--sp-4);
  border-top: var(--border-thin);
  color: var(--ink-2);
  font-size: var(--fs-sm);
}
</style>
