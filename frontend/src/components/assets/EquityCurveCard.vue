<template>
  <section class="card">
    <div class="sec-head">
      <span class="card-title">
        <SvgIcon name="chart" class="title-ic-sm" />资产 vs 百年指数
      </span>
      <span class="curve-sub">{{ tradingDays }} 个交易日 · 开局归一为 100</span>
    </div>

    <div v-if="!curveHasData" class="empty curve-empty">
      <img :src="pandaImg" class="empty-art" alt="熊猫吉祥物" />
      <span class="empty-title">完成首个交易日后生成曲线</span>
      <span class="empty-desc">熊猫先替你守着这张空图</span>
    </div>

    <template v-else>
      <div class="curve-kpis">
        <div class="curve-kpi">
          <span class="kpi-lab">你的资产</span>
          <b class="kpi-val" :class="priceCls(summary.netReturnPct)">{{ fmtPct(summary.netReturnPct) }}</b>
          <span class="kpi-sub">末日 {{ fmtMoney(lastNet) }}</span>
        </div>
        <div class="curve-kpi">
          <span class="kpi-lab">百年指数</span>
          <b class="kpi-val" :class="priceCls(summary.indexReturnPct)">{{ fmtPct(summary.indexReturnPct) }}</b>
          <span class="kpi-sub">末日 {{ lastIndex.toFixed(2) }}</span>
        </div>
        <div class="curve-kpi">
          <span class="kpi-lab">相对指数</span>
          <b class="kpi-val" :class="priceCls(summary.excessPct)">{{ fmtPct(summary.excessPct) }}</b>
          <span class="kpi-tag" :class="summary.excessPct >= 0 ? 'win' : 'lose'">
            {{ summary.excessPct >= 0 ? '跑赢' : '跑输' }}
          </span>
        </div>
        <div class="curve-kpi">
          <span class="kpi-lab">最大回撤</span>
          <b class="kpi-val down">{{ summary.maxDrawdownPct.toFixed(2) }}%</b>
          <span class="kpi-sub">{{ summary.beatDays }} 天跑赢</span>
        </div>
      </div>

      <VChart class="curve" :option="curveOption" :autoresize="true" />
      <p class="curve-note">两条线都按开局（第 0 天）归一为 100，比较同样一块钱的走势；实线是你的资产，虚线是百年指数。</p>
    </template>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent, MarkLineComponent } from 'echarts/components'
import VChart from 'vue-echarts'
import SvgIcon from '@/components/SvgIcon.vue'
import pandaImg from '@/assets/img/panda.png'
import { buildCurveOption, buildCurveView } from '@/utils/equityCurve'
import { fmtMoney, fmtPct, priceCls } from '@/utils/format'

const props = defineProps({
  curvePoints: { type: Array, default: () => [] },
  totalDays: { type: Number, default: 72 }
})

use([CanvasRenderer, LineChart, GridComponent, TooltipComponent, LegendComponent, MarkLineComponent])

// 与终局页共用同一份归一化/摘要逻辑：首日 = 100、单轴、同一套超额口径
const view = computed(() => buildCurveView(props.curvePoints, props.totalDays))
const curveHasData = computed(() => view.value.days.length > 0)
const tradingDays = computed(() => view.value.tradingDays)
const lastNet = computed(() => view.value.lastNet)
const lastIndex = computed(() => view.value.lastIndex)
const summary = computed(() => view.value.summary)
const curveOption = computed(() => buildCurveOption(view.value))
</script>

<style scoped>
.curve-sub { font-size: var(--fs-xs); color: var(--ink-3); }
.curve-kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
  margin: var(--sp-3) 0 var(--sp-2);
}
.curve-kpi {
  min-width: 0;
  padding: var(--sp-2) var(--sp-3);
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.curve-kpi + .curve-kpi { border-left: 1px solid var(--line); }
.curve-kpi:first-child { padding-left: 0; }
.kpi-lab { font-size: var(--fs-xs); color: var(--ink-2); }
.kpi-val {
  font-family: var(--font-body);
  font-variant-numeric: tabular-nums;
  font-size: var(--fs-xl);
  line-height: 1.1;
}
.kpi-sub { font-size: var(--fs-xs); color: var(--ink-3); }
.kpi-tag {
  align-self: flex-start;
  font-size: var(--fs-xs);
  font-weight: 700;
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 0 5px;
}
.kpi-tag.win { color: var(--up); border-color: var(--up); }
.kpi-tag.lose { color: var(--down); border-color: var(--down); }
.curve { width: 100%; height: 300px; }
.curve-empty { height: 320px; }
.curve-note { margin-top: var(--sp-1); font-size: var(--fs-xs); color: var(--ink-3); }

@media (max-width: 700px) {
  .curve-kpis { grid-template-columns: 1fr 1fr; }
  .curve-kpi:nth-child(3) { border-left: 0; padding-left: 0; }
  .curve-kpi:nth-child(n + 3) { border-top: 1px solid var(--line); }
  .curve { height: 260px; }
}
</style>
