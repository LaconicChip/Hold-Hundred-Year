<template>
  <header class="page-head">
    <div>
      <h1 class="page-title">
        <SvgIcon name="wallet" class="title-ic" />资产总览
      </h1>
      <p class="page-desc">本金 100,000.00 · 融资融券与强平都在这儿看</p>
    </div>
    <TierBadge :tier="tier || 'RETAIL'" vertical />
  </header>

  <section class="card">
    <div class="asset-strip divided">
      <div class="stat">
        <span class="lab">现金</span>
        <span class="val">{{ assets ? fmtMoney(assets.cash) : '--' }}</span>
      </div>
      <div class="stat">
        <span class="lab">持仓市值</span>
        <span class="val">{{ assets ? fmtMoney(assets.marketValue) : '--' }}</span>
      </div>
      <div class="stat">
        <span class="lab">负债</span>
        <span class="val">{{ assets ? fmtMoney(assets.debt) : '--' }}</span>
      </div>
      <div class="stat stat-total">
        <span class="lab">净资产</span>
        <span class="val">{{ assets ? fmtMoney(assets.netAsset) : '--' }}</span>
        <span v-if="assets" class="sub-val" :class="priceCls(totalProfit)">
          总盈亏 {{ fmtMoney(totalProfit) }}
        </span>
      </div>
    </div>
  </section>
</template>

<script setup>
import SvgIcon from '@/components/SvgIcon.vue'
import TierBadge from '@/components/TierBadge.vue'
import { fmtMoney, priceCls } from '@/utils/format'

defineProps({
  assets: { type: Object, default: null },
  totalProfit: { type: Number, default: 0 },
  tier: { type: String, default: '' }
})
</script>

<style scoped>
.title-ic { width: 0.85em; height: 0.85em; color: var(--brand); }
.asset-strip { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.asset-strip .stat {
  align-items: flex-start;
  padding: 0 var(--sp-3);
  border-top: 0;
  border-right: 0;
  border-bottom: 0;
  border-left: 1px solid var(--line);
  border-radius: 0;
  background: transparent;
}
.asset-strip > .stat:first-child { border-left: 0; padding-left: 0; }
.asset-strip > .stat:last-child { padding-right: 0; }
.asset-strip .stat-total { background: transparent; }

@media (max-width: 700px) {
  .asset-strip {
    grid-template-columns: 1fr 1fr;
    row-gap: var(--sp-3);
  }
  .asset-strip > .stat:nth-child(2n + 1) {
    border-left: 0;
    padding-left: 0;
  }
}
</style>
