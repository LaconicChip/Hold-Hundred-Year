<template>
  <section class="card">
    <div class="sec-head">
      <span class="card-title">
        <SvgIcon name="note" class="title-ic-sm" />资金流水
      </span>
      <div class="seg">
        <button :class="{ on: tab === 'trade' }" @click="tab = 'trade'">交易流水</button>
        <button :class="{ on: tab === 'loan' }" @click="tab = 'loan'">融资流水</button>
        <button :class="{ on: tab === 'ipo' }" @click="tab = 'ipo'">打新记录</button>
      </div>
    </div>

    <template v-if="tab === 'trade'">
      <div v-if="!trades.length" class="empty flow-empty">
        <span class="empty-title">暂无交易流水</span>
        <span class="empty-desc">第一笔成交之后，这里会有记录</span>
      </div>
      <div v-else class="scroll-x">
        <table class="tbl zebra flow-table">
          <thead>
            <tr>
              <th>时间</th><th>名称</th><th>方向</th><th>股数</th>
              <th>价格</th><th>金额</th><th>佣金</th><th>印花税</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="t in trades" :key="t.id">
              <td class="num dim">{{ t.time }}</td>
              <td>{{ t.name }}</td>
              <td>
                <span class="tag" :class="t.side === 'buy' ? 'side-buy' : 'side-sell'">
                  {{ t.side === 'buy' ? '买入' : '卖出' }}
                </span>
              </td>
              <td class="num">{{ t.shares }}</td>
              <td class="num">{{ fmtPrice(t.price, digitsOf(t.stockId)) }}</td>
              <td class="num">{{ t.amount.toFixed(2) }}</td>
              <td class="num">{{ t.commission.toFixed(2) }}</td>
              <td class="num">{{ t.tax.toFixed(2) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>

    <template v-else-if="tab === 'loan'">
      <div v-if="!loanRecords.length" class="empty flow-empty">
        <span class="empty-title">暂无融资流水</span>
        <span class="empty-desc">借过一笔钱，这里就会开始记账</span>
      </div>
      <div v-else class="scroll-x">
        <table class="tbl zebra flow-table">
          <thead>
            <tr>
              <th>时间</th><th>类型</th><th>金额</th>
              <th>操作后负债</th><th>交易日</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in loanRecords" :key="r.id">
              <td class="num dim">{{ r.time }}</td>
              <td>
                <span class="tag" :class="loanCls(r.loanType)">{{ loanLabel(r.loanType) }}</span>
              </td>
              <td class="num">{{ fmtMoney(r.amount) }}</td>
              <td class="num">{{ fmtMoney(r.debtAfter) }}</td>
              <td class="num dim">第 {{ r.gameDay }} 天</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>

    <template v-else>
      <div v-if="!ipoRecords.length" class="empty flow-empty">
        <span class="empty-title">暂无打新记录</span>
        <span class="empty-desc">申购日开盘弹窗里顶格申购后，这里跟踪中签与上市</span>
      </div>
      <div v-else class="scroll-x">
        <table class="tbl zebra flow-table">
          <thead>
            <tr>
              <th>时间</th><th>新股</th><th>发行价</th>
              <th>状态</th><th>盈利</th><th>交易日</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in ipoRecords" :key="r.id">
              <td class="num dim">{{ r.time }}</td>
              <td>{{ r.ipoName }}</td>
              <td class="num">{{ r.issuePrice.toFixed(2) }}</td>
              <td>
                <span class="tag" :class="ipoCls(r.status)">{{ ipoLabel(r.status) }}</span>
              </td>
              <td class="num" :class="priceCls(r.profit)">{{ settledProfitText(r) }}</td>
              <td class="num dim">第 {{ r.gameDay }} 天</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<script setup>
import { ref } from 'vue'
import SvgIcon from '@/components/SvgIcon.vue'
import { useQuotesStore } from '@/stores/quotes'
import { fmtMoney, fmtPrice, priceCls, priceDigits } from '@/utils/format'

defineProps({
  trades: { type: Array, default: () => [] },
  loanRecords: { type: Array, default: () => [] },
  ipoRecords: { type: Array, default: () => [] }
})

const tab = ref('trade')
const quotes = useQuotesStore()
const digitsOf = (stockId) => priceDigits(quotes.defOf(stockId))

const LOAN_LABEL = {
  BORROW: '借款',
  REPAY: '还款',
  INTEREST: '结息',
  LIQUIDATE: '强平还款',
  SHARK_BORROW: '借高利贷',
  SHARK_REPAY: '还高利贷',
  SHARK_INTEREST: '高利贷利息',
  SHARK_LIQUIDATE: '高利贷清仓'
}
const LOAN_CLS = {
  BORROW: 'loan-borrow',
  REPAY: 'loan-repay',
  INTEREST: 'loan-interest',
  LIQUIDATE: 'loan-liquidate',
  SHARK_BORROW: 'loan-shark',
  SHARK_REPAY: 'loan-shark',
  SHARK_INTEREST: 'loan-shark',
  SHARK_LIQUIDATE: 'loan-shark'
}
const IPO_LABEL = {
  SUBSCRIBED: '已申购',
  PAID: '已中签',
  LOST: '未中签',
  ABANDONED: '放弃缴款',
  SETTLED: '已结算'
}
const IPO_CLS = {
  SUBSCRIBED: 'ipo-sub',
  PAID: 'ipo-paid',
  LOST: 'ipo-flat',
  ABANDONED: 'ipo-flat',
  SETTLED: 'ipo-settled'
}

function loanLabel(t) {
  return LOAN_LABEL[t] || t
}
function loanCls(t) {
  return LOAN_CLS[t] || 'tag-flat'
}
function ipoLabel(s) {
  return IPO_LABEL[s] || s
}
function ipoCls(s) {
  return IPO_CLS[s] || 'tag-flat'
}
function settledProfitText(r) {
  return r.status === 'SETTLED' ? fmtMoney(r.profit) : '--'
}
</script>

<style scoped>
.flow-table { font-size: var(--fs-sm); }
.flow-table .dim { color: var(--ink-3); }
.flow-empty { padding: var(--sp-6) var(--sp-4); }
.side-buy { color: var(--up); border-color: var(--up); }
.side-sell { color: var(--down); border-color: var(--down); }
.loan-borrow { color: var(--orange); border-color: var(--orange); }
.loan-repay { color: var(--blue); border-color: var(--blue); }
.loan-interest { color: var(--ink-2); border-color: var(--dash); }
.loan-liquidate { color: var(--seal); border-color: var(--seal); }
.loan-shark { color: var(--seal); border-color: var(--seal); }
.ipo-sub { color: var(--blue); border-color: var(--blue); }
.ipo-paid { color: var(--up); border-color: var(--up); }
.ipo-flat { color: var(--ink-3); border-color: var(--ink-3); }
.ipo-settled { color: var(--ink-2); border-color: var(--dash); }
.tag-flat { color: var(--ink-2); border-color: var(--dash); }
</style>
