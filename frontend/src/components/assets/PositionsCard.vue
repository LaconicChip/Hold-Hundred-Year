<template>
  <section class="card">
    <div class="sec-head">
      <span class="card-title">
        <SvgIcon name="candle" class="title-ic-sm" />我的持仓
      </span>
      <span v-if="positions.length" class="tag">{{ positions.length }} 只</span>
    </div>
    <div v-if="!positions.length" class="empty pos-empty">
      <img :src="bullImg" class="empty-art" alt="牛小牛吉祥物" />
      <span class="empty-title">空仓中，牛小牛在吃草</span>
      <span class="empty-desc">去大盘挑一只，下个买单</span>
    </div>
    <div v-else class="scroll-x">
      <table class="tbl zebra pos-table">
        <thead>
          <tr>
            <th>名称 / 板块</th>
            <th>股数</th>
            <th>成本</th>
            <th>现价</th>
            <th>市值</th>
            <th>浮盈浮亏</th>
            <th>盈亏率</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="p in positions" :key="p.stockId">
            <td class="pos-name">
              <b>{{ p.name }}</b>
              <StickerTag type="plain" :text="p.sector" />
            </td>
            <td class="num">{{ p.shares }}</td>
            <td class="num">{{ fmtPrice(p.costPrice, digitsOf(p.stockId)) }}</td>
            <td class="num" :class="priceCls(p.current - p.costPrice)">{{ fmtPrice(p.current, digitsOf(p.stockId)) }}</td>
            <td class="num">{{ p.marketValue.toFixed(2) }}</td>
            <td class="num" :class="priceCls(p.profit)">{{ fmtMoney(p.profit) }}</td>
            <td class="num" :class="priceCls(p.profit)">{{ fmtPct(p.profitPct) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<script setup>
import SvgIcon from '@/components/SvgIcon.vue'
import StickerTag from '@/components/StickerTag.vue'
import bullImg from '@/assets/img/bull.png'
import { fmtMoney, fmtPct, fmtPrice, priceCls, priceDigits } from '@/utils/format'
import { useQuotesStore } from '@/stores/quotes'

defineProps({
  positions: { type: Array, default: () => [] }
})

const quotes = useQuotesStore()
const digitsOf = (stockId) => priceDigits(quotes.defOf(stockId))
</script>

<style scoped>
.pos-name b { font-weight: 700; }
.pos-empty { padding: var(--sp-6) var(--sp-4); }
</style>
