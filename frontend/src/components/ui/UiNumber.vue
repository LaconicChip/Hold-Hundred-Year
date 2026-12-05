<template>
  <span class="ui-number num" :class="{ 'ui-number--rolling': rolling }">{{ display }}</span>
</template>

<script setup>
import { computed, ref, watch, onUnmounted } from 'vue'
import { fmtMoney } from '@/utils/format'

/**
 * 数字滚动（2026-12-05，spec 附录 A.7）：只给净资产 / 指数 / 现价 / 总盈亏用。
 *
 * <p>为什么只给这四个数：数字滚动的价值在于"让玩家看见钱在动"，满屏都滚就成噪音了——
 * 成交明细、持仓股数、费率这些读一次就够的数不该动。
 *
 * <p>实现上只改文本内容（不动 transform/opacity 之外的东西），600ms 内按 ease-out 插值，
 * 每帧一个 requestAnimationFrame；prefers-reduced-motion 下直接落终值不滚。
 * 值变化小于 0.01 时不触发滚动（避免抖动）。
 */
const props = defineProps({
  /** 目标数值 */
  value: { type: [Number, String], default: 0 },
  /** 小数位 */
  digits: { type: Number, default: 2 },
  /** 是否加千分位与 ¥ */
  money: { type: Boolean, default: false },
  /** 前缀（money=false 时用，例如指数的 "+"） */
  prefix: { type: String, default: '' },
  /** 后缀（百分号等） */
  suffix: { type: String, default: '' }
})

const shown = ref(Number(props.value) || 0)
const rolling = ref(false)
let raf = null

const display = computed(() => {
  const n = Number.isFinite(shown.value) ? shown.value : 0
  const body = props.money ? fmtMoney(n) : n.toFixed(props.digits)
  return `${props.prefix}${body}${props.suffix}`
})

const prefersReduced = () =>
  typeof window !== 'undefined'
  && window.matchMedia
  && window.matchMedia('(prefers-reduced-motion: reduce)').matches

function rollTo(target) {
  if (raf) cancelAnimationFrame(raf)
  if (prefersReduced() || Math.abs(target - shown.value) < 0.01) {
    shown.value = target
    rolling.value = false
    return
  }
  const from = shown.value
  const started = performance.now()
  const duration = 600
  rolling.value = true
  const step = (now) => {
    const t = Math.min(1, (now - started) / duration)
    // ease-out：1 - (1-t)^3，快起慢停、无回弹
    const eased = 1 - Math.pow(1 - t, 3)
    shown.value = from + (target - from) * eased
    if (t < 1) {
      raf = requestAnimationFrame(step)
    } else {
      shown.value = target
      rolling.value = false
      raf = null
    }
  }
  raf = requestAnimationFrame(step)
}

watch(() => Number(props.value) || 0, rollTo)

onUnmounted(() => {
  if (raf) cancelAnimationFrame(raf)
})
</script>

<style scoped>
.ui-number {
  font-variant-numeric: tabular-nums;
}
</style>
