<template>
  <div class="page">
    <AssetSummary :assets="assets" :total-profit="totalProfit" :tier="market.tier" />
    <GuardRatioCard :assets="assets" />
    <LeverageCard :assets="assets" @changed="onLeverageChanged" />
    <PositionsCard :positions="positions" />
    <FlowCard :trades="trades" :loan-records="loanRecords" :ipo-records="ipoRecords" />
    <EquityCurveCard :curve-points="curvePoints" :total-days="market.totalDays" />
    <TitleWallCard :titles="titles" />
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useMarketStore } from '@/stores/market'
import { useUserStore } from '@/stores/user'
import { fetchAssets, fetchPositions, fetchTrades, fetchLoanRecords, fetchIpoRecords, fetchTitles } from '@/api/me'
import { fetchEquityCurve } from '@/api/market'
import AssetSummary from '@/components/assets/AssetSummary.vue'
import GuardRatioCard from '@/components/assets/GuardRatioCard.vue'
import LeverageCard from '@/components/assets/LeverageCard.vue'
import PositionsCard from '@/components/assets/PositionsCard.vue'
import FlowCard from '@/components/assets/FlowCard.vue'
import EquityCurveCard from '@/components/assets/EquityCurveCard.vue'
import TitleWallCard from '@/components/assets/TitleWallCard.vue'

const market = useMarketStore()
const user = useUserStore()

// 初始资金常量（与后端约定 100000 起始）
const INIT_CAPITAL = 100000

const assets = ref(null)
const positions = ref([])
const trades = ref([])
const loanRecords = ref([])
const ipoRecords = ref([])
const titles = ref([])
const curvePoints = ref([])

const totalProfit = computed(() => (assets.value ? assets.value.netAsset - INIT_CAPITAL : 0))

async function loadLoanRecords() {
  const lr = await fetchLoanRecords().catch(() => ({ records: [] }))
  loanRecords.value = lr.records || []
}

async function loadAll() {
  const a = await fetchAssets().catch(() => null)
  assets.value = a
  if (a) await user.fetchAssets().catch(() => {})
  const pos = await fetchPositions().catch(() => [])
  positions.value = Array.isArray(pos) ? pos : pos.records || []
  const tr = await fetchTrades().catch(() => ({ records: [] }))
  trades.value = tr.records || []
  await loadLoanRecords()
  ipoRecords.value = (await fetchIpoRecords().catch(() => ({ records: [] }))).records || []
  titles.value = await fetchTitles().catch(() => [])
  try {
    const c = await fetchEquityCurve()
    curvePoints.value = c && c.points ? c.points : []
  } catch {
    curvePoints.value = []
  }
}

async function onLeverageChanged() {
  const a = await fetchAssets().catch(() => null)
  if (a) assets.value = a
  await user.fetchAssets().catch(() => {})
  await loadLoanRecords()
}

onMounted(loadAll)
</script>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
}
</style>
