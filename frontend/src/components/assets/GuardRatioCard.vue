<template>
  <section class="card">
    <div class="sec-head">
      <span class="card-title">
        <SvgIcon name="scale" class="title-ic-sm" />担保比例
      </span>
      <span v-if="hasDebt" class="guard-pct num" :class="guardCls">
        {{ (assets.guardRatio * 100).toFixed(2) }}%
      </span>
    </div>

    <template v-if="hasDebt">
      <div class="ruler">
        <div class="ruler-track">
          <span class="mark mark-red" :style="{ left: pos120 + '%' }">
            <i class="mark-tick"></i><em class="mark-text">120% 强平</em>
          </span>
          <span class="mark mark-orange" :style="{ left: pos140 + '%' }">
            <i class="mark-tick"></i><em class="mark-text">140% 追保</em>
          </span>
          <span class="pointer" :class="guardCls" :style="{ left: posCur + '%' }">
            <i class="pointer-flag">当前</i>
          </span>
        </div>
      </div>
      <div v-if="assets.guardRatio < 1.2" class="guard-warn is-danger">
        <SvgIcon name="alert" class="warn-ic" />担保比例低于 120%，面临强制平仓
      </div>
      <div v-else-if="assets.guardRatio < 1.4" class="guard-warn is-warn">
        <SvgIcon name="alert" class="warn-ic" />担保比例低于 140%，请注意追保风险
      </div>
      <div v-else class="guard-ok muted">
        <SvgIcon name="check" class="warn-ic" />担保比例安全
      </div>
    </template>
    <div v-else class="empty guard-empty">
      <span class="empty-title">当前无融资负债</span>
      <span class="empty-desc">借钱之前，这里一直是空的</span>
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import SvgIcon from '@/components/SvgIcon.vue'

const props = defineProps({
  assets: { type: Object, default: null }
})

const hasDebt = computed(() => props.assets && props.assets.debt > 0 && props.assets.guardRatio !== 0)
const rulerMax = computed(() => (props.assets ? Math.max(props.assets.guardRatio * 100, 160) : 160))
const pos120 = computed(() => (120 / rulerMax.value) * 100)
const pos140 = computed(() => (140 / rulerMax.value) * 100)
const posCur = computed(() =>
  Math.min(((props.assets.guardRatio * 100) / rulerMax.value) * 100, 100)
)
const guardCls = computed(() => {
  if (!props.assets) return 'flat'
  if (props.assets.guardRatio < 1.2) return 'down'
  if (props.assets.guardRatio < 1.4) return 'orange'
  return 'up'
})
</script>

<style scoped>
.guard-pct { font-size: var(--fs-2xl); }
.ruler {
  position: relative;
  padding: var(--sp-6) 0 var(--sp-8);
}
.ruler-track {
  position: relative;
  height: 8px;
  background: var(--paper-deep);
  border: 0;
  border-radius: var(--radius-pill);
}
.mark {
  position: absolute;
  top: -2px;
  transform: translateX(-50%);
  display: flex;
  flex-direction: column;
  align-items: center;
}
.mark-tick { width: 2px; height: 12px; display: block; }
.mark-red .mark-tick { background: var(--up); }
.mark-orange .mark-tick { background: var(--orange); height: 34px; }
.mark-text {
  position: absolute;
  top: 20px;
  font-size: var(--fs-xs);
  font-weight: 700;
  white-space: nowrap;
}
.mark-red .mark-text { top: 20px; color: var(--up); }
.mark-orange .mark-text { top: 38px; color: var(--orange); }
.pointer {
  position: absolute;
  top: -6px;
  transform: translateX(-50%);
  display: flex;
  flex-direction: column;
  align-items: center;
}
.pointer-flag {
  position: absolute;
  top: -24px;
  font-size: var(--fs-xs);
  font-weight: 700;
  font-style: normal;
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  padding: 0 6px;
  white-space: nowrap;
}
.pointer.up .pointer-flag { color: var(--down); }
.pointer.orange .pointer-flag { color: var(--orange); }
.pointer.down .pointer-flag { color: var(--up); }
.guard-warn,
.guard-ok {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: var(--sp-3);
  font-size: var(--fs-base);
  font-weight: 700;
  border: var(--border);
  border-radius: var(--radius-md);
  padding: var(--sp-2) var(--sp-3);
}
.guard-warn.is-danger { background: var(--brand-soft); color: var(--up); }
.guard-warn.is-warn { background: var(--tr-pending-bg); color: var(--tr-pending-fg); }
.guard-ok { background: var(--down-soft); color: var(--down); font-weight: 400; }
.warn-ic { width: 1.1em; height: 1.1em; flex: none; }
.guard-empty { padding: var(--sp-5) var(--sp-4); }
</style>
