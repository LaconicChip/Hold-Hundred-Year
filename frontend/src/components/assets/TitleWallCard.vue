<template>
  <section class="card">
    <div class="sec-head">
      <span class="card-title">
        <SvgIcon name="trophy" class="title-ic-sm" />称号徽章
      </span>
      <span v-if="titles.length" class="tag">
        已解锁 {{ titles.filter((t) => t.unlocked).length }} / {{ titles.length }}
      </span>
    </div>
    <div v-if="!titles.length" class="empty">
      <span class="empty-title">暂未获得称号</span>
    </div>
    <div v-else class="title-grid">
      <div v-for="t in titles" :key="t.id" class="title-item" :class="t.unlocked ? 'on' : 'off'">
        <b class="title-name">{{ t.name }}</b>
        <span class="title-desc">{{ t.desc }}</span>
        <span v-if="!t.unlocked" class="title-lock">未解锁</span>
      </div>
    </div>
  </section>
</template>

<script setup>
import SvgIcon from '@/components/SvgIcon.vue'

defineProps({
  titles: { type: Array, default: () => [] }
})
</script>

<style scoped>
.title-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: var(--sp-3);
}
.title-item {
  border: var(--border);
  border-radius: var(--radius-md);
  padding: var(--sp-3) var(--sp-3);
  box-shadow: var(--shadow);
  display: flex;
  flex-direction: column;
  gap: 2px;
  position: relative;
}
.title-item.on { background: var(--yellow); }
.title-item.off { background: var(--tier-retail); opacity: 0.65; }
.title-name { font-family: var(--font-fun); font-size: var(--fs-lg); }
.title-desc { font-size: var(--fs-sm); color: var(--ink-2); }
.title-item.off .title-desc { color: var(--ink-3); }
.title-lock {
  position: absolute;
  top: var(--sp-2);
  right: var(--sp-2);
  font-size: var(--fs-xs);
  font-weight: 700;
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 0 6px;
  color: var(--ink-2);
}
</style>
