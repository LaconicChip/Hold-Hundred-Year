<template>
  <div class="ui-empty">
    <SvgIcon v-if="icon" :name="icon" class="ui-empty__icon" />
    <p class="ui-empty__text">{{ text }}</p>
    <p v-if="hint" class="ui-empty__hint">{{ hint }}</p>
    <slot />
  </div>
</template>

<script setup>
import SvgIcon from '@/components/SvgIcon.vue'

/**
 * 空态（2026-12-05，spec 附录 A.7 组件收敛）：全站空态只用这一种版式。
 *
 * <p>收敛前各页各写各的（有的居中、有的左对齐、有的只有一行字、有的带图标），
 * 玩家换页面就像换了个产品。
 */
defineProps({
  text: { type: String, required: true },
  hint: { type: String, default: '' },
  icon: { type: String, default: 'info' }
})
</script>

<style scoped>
.ui-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--sp-2);
  padding: var(--sp-6) var(--sp-4);
  text-align: center;
  color: var(--ink-2);
}
.ui-empty__icon {
  width: 1.6em;
  height: 1.6em;
  color: var(--ink-3);
}
.ui-empty__text {
  margin: 0;
  font-size: var(--fs-base);
  font-weight: 700;
  color: var(--ink);
}
.ui-empty__hint {
  margin: 0;
  font-size: var(--fs-sm);
}
</style>
