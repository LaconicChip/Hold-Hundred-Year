<template>
  <div class="trade-card card">
    <!-- 顶部一行：现价 / 涨跌 / 可用资金（窄屏放得下，不必再翻页找价） -->
    <div class="trade-top">
      <b class="tt-price num" :class="[priceCls(changePct), flashCls]">{{ fmtPrice(price, digits) }}</b>
      <span class="tt-pct num" :class="priceCls(changePct)">{{ fmtPct(changePct) }}</span>
      <span class="tt-cash">可用 <b class="num">{{ fmtMoney(availCash) }}</b></span>
    </div>

    <div class="trade-ticket">
      <!-- 方向 + 价格类型，同一行 -->
      <div class="row-top">
        <div class="side-tabs">
          <button class="side-tab buy" :class="{ on: side === 'buy' }" @click="side = 'buy'">买入</button>
          <button class="side-tab sell" :class="{ on: side === 'sell' }" @click="side = 'sell'">卖出</button>
        </div>
        <div class="mode-tabs">
          <button class="mode-tab" :class="{ on: mode === 'market' }" @click="mode = 'market'">市价</button>
          <button class="mode-tab" :class="{ on: mode === 'limit' }" @click="mode = 'limit'">限价</button>
        </div>
      </div>

      <!-- 委托价：− / 数字 / + 三栏（参考证券软件） -->
      <div v-if="mode === 'limit'" class="field">
        <span class="field-lab">委托价</span>
        <button class="step" @click="stepPrice(-1)">−</button>
        <input v-model.number="limitPrice" class="field-input num" type="number"
               :step="priceStep" :min="0" inputmode="decimal" />
        <button class="step" @click="stepPrice(1)">+</button>
        <span class="field-tip">{{ isOpen ? '涨停' : '预估涨停' }} {{ fmtPrice(effLimitUp, digits) }}</span>
      </div>

      <!-- 数量：− / 数字 / + 三栏 -->
      <div class="field">
        <span class="field-lab">数量</span>
        <button class="step" @click="stepQty(-1)">−</button>
        <input v-model.number="qty" class="field-input num" type="number"
               step="100" min="0" inputmode="numeric" placeholder="股数" />
        <button class="step" @click="stepQty(1)">+</button>
        <span class="field-tip">{{ side === 'buy' ? '可买' : '可卖' }} {{ side === 'buy' ? maxBuy : maxSell }} 股</span>
      </div>

      <!-- 快捷仓位 -->
      <div class="quick-row">
        <button class="quick" @click="setFraction(0.25)">1/4仓</button>
        <button class="quick" @click="setFraction(1/3)">1/3仓</button>
        <button class="quick" @click="setFraction(0.5)">1/2仓</button>
        <button class="quick" @click="setFraction(1)">全仓</button>
      </div>

      <!-- 费用预估压成一行，不占版面 -->
      <div class="fee-line">
        <span>{{ mode === 'limit' ? (side === 'buy' ? '冻结' : '预计') : '合计' }}</span>
        <b class="num">{{ fmtMoney(activeTotal) }}</b>
        <span class="fee-comm">佣金 {{ fmtMoney(activeCommission) }}</span>
      </div>

      <button class="btn trade-btn" :class="side" :disabled="activeDisabled" @click="submit">
        {{ submitLabel }}
      </button>
      <div v-if="activeReason" class="reason">{{ activeReason }}</div>
      <div v-else-if="!isOpen" class="reason">休市 · 限价单为隔夜委托</div>

      <!-- 当前委托默认折叠，点一下才展开 -->
      <div class="orders-mini">
        <button class="orders-toggle" @click="ordersOpen = !ordersOpen">
          当前委托 <b class="num">{{ orders.length }}</b> 笔
          <span class="chev">{{ ordersOpen ? '▲' : '▼' }}</span>
        </button>
        <div v-if="ordersOpen && orders.length" class="order-list">
          <div v-for="o in orders" :key="o.id" class="order-item">
            <div class="order-main">
              <span class="order-side" :class="o.side === 'BUY' ? 'buy' : 'sell'">
                {{ o.side === 'BUY' ? '买' : '卖' }}
              </span>
              <span class="order-name">{{ o.stockName }}</span>
              <span v-if="o.gameDay < marketDay" class="order-overnight">隔夜</span>
            </div>
            <div class="order-sub">
              <span class="num order-price">¥{{ fmtPrice(o.limitPrice, digits) }}</span>
              <span class="num order-fill">{{ o.filledShares }}/{{ o.shares }}</span>
              <button class="order-cancel" :disabled="orderBusy" @click="onCancel(o)">撤</button>
            </div>
          </div>
        </div>
        <div v-else-if="ordersOpen" class="order-none">没有挂单</div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { buy, sell } from '@/api/trade'
import { placeOrder, cancelOrder, fetchOrders } from '@/api/orders'
import SvgIcon from './SvgIcon.vue'
import { priceCls, fmtMoney, fmtPrice, fmtPct, priceDigits } from '@/utils/format'
import { useQuotesStore } from '@/stores/quotes'
import { useMarketStore } from '@/stores/market'

/**
 * 交易面板（2026-12-05 重写）：市价委托与限价挂单合成一张下单台，参照证券交易软件。
 *
 * <p>改前是两板块（买卖委托 + 限价挂单各一块），宽屏下多出来的那块把侧栏撑出大片留白，
 * 而且两块的「买入/卖出」要各切一次。现在一个方向 tab + 一个价格类型 tab 就够了。
 *
 * <p>限价委托可隔夜：挂单连同冻结一起过夜，列表里隔夜的单子带「隔夜」角标。
 */
const props = defineProps({
  stockId: { type: Number, required: true },
  price: { type: Number, default: 0 },
  changePct: { type: Number, default: 0 },
  isOpen: { type: Boolean, default: false },
  balance: { type: Number, default: 0 },
  holdingShares: { type: Number, default: 0 },
  holdingCost: { type: Number, default: 0 },
  holdingValue: { type: Number, default: 0 },
  limitUp: { type: Number, default: 0 },
  limitDown: { type: Number, default: 0 },
  // 隔夜委托用的预测明日涨跌停（今收 × ±幅度）：收盘后挂单时今日的板已经失效
  nextLimitUp: { type: Number, default: 0 },
  nextLimitDown: { type: Number, default: 0 }
})

const emit = defineEmits(['traded'])
const quotes = useQuotesStore()
const market = useMarketStore()
const digits = computed(() => priceDigits(quotes.defOf(props.stockId)))

const side = ref('buy')
const mode = ref('market')
const qty = ref(0)
const limitPrice = ref(0)
const loading = ref(false)
const orderBusy = ref(false)
const orders = ref([])
const ordersOpen = ref(false)

// 可用资金要扣掉挂单冻结的那部分——挂单冻结的钱不能再用于下单
const availCash = computed(() => {
  const frozen = orders.value
    .filter((o) => o.side === 'BUY')
    .reduce((sum, o) => sum + o.limitPrice * (o.shares - o.filledShares), 0)
  return Math.max(0, props.balance - frozen)
})
const marketDay = computed(() => market.currentDay || 0)

// 现价跳动闪烁
const flashCls = ref('')
const prevPrice = ref(props.price)
watch(
  () => props.price,
  (val) => {
    if (val > prevPrice.value) flashCls.value = 'flash-up'
    else if (val < prevPrice.value) flashCls.value = 'flash-down'
    prevPrice.value = val
    setTimeout(() => {
      flashCls.value = ''
    }, 650)
  }
)

// 切到限价时若还没填价，默认给现价（省一次输入）
watch(mode, (m) => {
  if (m === 'limit' && !(limitPrice.value > 0) && props.price > 0) {
    limitPrice.value = +props.price.toFixed(digits.value)
  }
})

// 生效涨跌停：盘中用今日的板；收盘后挂的是隔夜委托，今日的板到明天就失效了，
// 必须换成「今收 × ±幅度」的预测明日涨跌停——否则玩家按今天的涨停价填单会被后端拒。
const effLimitUp = computed(() => (props.isOpen ? props.limitUp : (props.nextLimitUp || props.limitUp)))
const effLimitDown = computed(() => (props.isOpen ? props.limitDown : (props.nextLimitDown || props.limitDown)))

// 计价基准：市价用现价，限价用委托价
const basePrice = computed(() =>
  mode.value === 'limit' ? Number(limitPrice.value) || 0 : Number(props.price) || 0
)

function commissionOf(amount) {
  return Math.max(amount * 0.0003, 5)
}
const activeAmount = computed(() => +(qty.value * basePrice.value).toFixed(2))
const activeCommission = computed(() => +commissionOf(activeAmount.value).toFixed(2))
const activeTax = computed(() => +(activeAmount.value * 0.001).toFixed(2))
const activeTotal = computed(() =>
  side.value === 'buy'
    ? +(activeAmount.value + activeCommission.value).toFixed(2)
    : +(activeAmount.value - activeCommission.value - activeTax.value).toFixed(2)
)

const maxBuy = computed(() => {
  const p = basePrice.value
  if (!(p > 0) || !(availCash.value > 0)) return 0
  return Math.floor(availCash.value / p / 100) * 100
})
const maxSell = computed(() => Math.floor(props.holdingShares / 100) * 100)

function setQty(v) {
  qty.value = Math.max(0, v)
}
function setFraction(f) {
  const max = side.value === 'buy' ? maxBuy.value : maxSell.value
  setQty(Math.floor(max * f / 100) * 100)
}
/** 价格 ±：按最小变动价位走（ETF 3 位小数，股票 2 位） */
function stepPrice(dir) {
  const v = Number(limitPrice.value) || 0
  limitPrice.value = +(Math.max(0, v + dir * priceStep.value)).toFixed(digits.value)
}
/** 数量 ±：整手递增 */
function stepQty(dir) {
  setQty((Number(qty.value) || 0) + dir * 100)
}
const priceStep = computed(() => (digits.value === 3 ? 0.001 : 0.01))

const validQty = computed(() => qty.value > 0 && qty.value % 100 === 0)
// 休市时市价委托没有撮合对手方，只有开盘才能成交；限价委托则是隔夜委托（留到次日）。
const closedReason = computed(() => {
  if (props.isOpen) return ''
  return mode.value === 'limit' ? '' : '休市中，市价委托要开盘才能成交'
})

// 禁用原因（按优先级逐条）
const activeReason = computed(() => {
  if (closedReason.value) return closedReason.value
  if (mode.value === 'limit') {
    if (!(limitPrice.value > 0)) return '先填委托价'
    if (effLimitUp.value > 0 && limitPrice.value > effLimitUp.value + 1e-9) {
      return props.isOpen ? '委托价高于今日涨停价' : '委托价高于预测明日涨停价'
    }
    if (effLimitDown.value > 0 && limitPrice.value < effLimitDown.value - 1e-9) {
      return props.isOpen ? '委托价低于今日跌停价' : '委托价低于预测明日跌停价'
    }
  } else if (side.value === 'buy' && props.limitUp > 0 && props.price >= props.limitUp - 1e-9) {
    return '涨停封死，买单排不上'
  } else if (side.value === 'sell' && props.limitDown > 0 && props.price <= props.limitDown + 1e-9) {
    return '跌停封死，卖不出去'
  }
  if (!validQty.value) return '委托数量须为 100 的整数倍'
  if (side.value === 'buy' && activeTotal.value > availCash.value + 1e-9) return '可用资金不足'
  if (side.value === 'sell' && qty.value > props.holdingShares) return '可卖股数不足'
  return ''
})
const activeDisabled = computed(() => !!activeReason.value || loading.value)
const submitLabel = computed(() => {
  const verb = side.value === 'buy' ? '买入' : '卖出'
  if (mode.value === 'market') return `市价${verb}`
  // 休市时挂的是隔夜委托，按钮上要说清楚
  return props.isOpen ? `挂${verb}单` : `隔夜挂${verb}单`
})

async function submit() {
  if (activeDisabled.value) return
  if (!validQty.value) {
    ElMessage.warning('委托数量须为 100 的整数倍')
    return
  }
  loading.value = true
  try {
    if (mode.value === 'market') {
      const api = side.value === 'buy' ? buy : sell
      const dto = await api(props.stockId, qty.value)
      const p = dto.price != null ? dto.price : props.price
      ElMessage.success(
        `成交 ${qty.value} 股 ｜ 成交价 ${fmtMoney(p)} ｜ 金额 ${fmtMoney(dto.amount)} ｜ 佣金 ${fmtMoney(dto.commission)}`
      )
    } else {
      const dto = await placeOrder(props.stockId, side.value === 'buy' ? 'BUY' : 'SELL',
        limitPrice.value, qty.value)
      ElMessage.success(`已挂单：${dto.stockName} ${dto.side === 'BUY' ? '买' : '卖'} ${dto.shares} 股 @ ¥${dto.limitPrice}`)
      await loadOrders()
    }
    qty.value = 0
    emit('traded')
  } catch (err) {
    ElMessage.error({ message: err && err.message ? err.message : '委托失败', grouping: true })
  } finally {
    loading.value = false
  }
}

async function onCancel(order) {
  if (orderBusy.value) return
  orderBusy.value = true
  try {
    await cancelOrder(order.id)
    ElMessage.success('已撤单，冻结已退回')
    await loadOrders()
    emit('traded')
  } catch (err) {
    ElMessage.error({ message: err && err.message ? err.message : '撤单失败', grouping: true })
    await loadOrders()
  } finally {
    orderBusy.value = false
  }
}

async function loadOrders() {
  try {
    orders.value = await fetchOrders()
  } catch {
    orders.value = []
  }
}

// 挂单成交只走消息推送、面板本身收不到事件，所以开盘期间定时拉一次
let orderTimer = null
onMounted(() => {
  loadOrders()
  orderTimer = setInterval(() => {
    if (props.isOpen) loadOrders()
  }, 5000)
})
onUnmounted(() => {
  if (orderTimer) clearInterval(orderTimer)
})
</script>

<style scoped>
.trade-card { padding: var(--sp-3) var(--sp-4); }
.trade-top { display: flex; align-items: baseline; gap: var(--sp-2); margin-bottom: var(--sp-2); }
.tt-price { font-size: var(--fs-xl); }
.tt-pct { font-size: var(--fs-sm); font-weight: 700; }
.tt-cash { margin-left: auto; font-size: var(--fs-xs); color: var(--ink-2); }
.trade-banner {
  background: var(--yellow-soft);
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 3px var(--sp-2);
  font-size: var(--fs-xs);
  font-weight: 700;
  text-align: center;
  margin-bottom: var(--sp-2);
}
.trade-ticket { display: flex; flex-direction: column; gap: var(--sp-2); }
.row-top { display: flex; align-items: center; gap: var(--sp-2); }
.side-tabs {
  flex: 1;
  display: grid;
  grid-template-columns: 1fr 1fr;
  border: var(--border);
  border-radius: var(--radius-pill);
  overflow: hidden;
  background: var(--card);
}
.side-tab {
  border: 0;
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-body);
  font-size: var(--fs-base);
  font-weight: 800;
  padding: 6px 0;
  cursor: pointer;
}
.side-tab + .side-tab { border-left: var(--border); }
.side-tab.buy.on { background: var(--up); color: var(--on-brand); }
.side-tab.sell.on { background: var(--down); color: var(--on-brand); }
.mode-tabs { display: flex; gap: 2px; }
.mode-tab {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 4px 8px;
  font-size: var(--fs-xs);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.mode-tab.on { background: var(--ink); color: var(--paper); border-color: var(--ink); }

/* 一行：标签 + − + 输入 + + + 右侧提示 */
.field {
  display: grid;
  grid-template-columns: 42px 32px 1fr 32px;
  align-items: center;
  gap: 4px;
}
.field-lab { font-size: var(--fs-sm); color: var(--ink-2); }
.step {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink);
  border-radius: var(--radius-sm);
  font-size: var(--fs-lg);
  font-weight: 700;
  line-height: 1;
  padding: 5px 0;
  cursor: pointer;
  font-family: var(--font-body);
}
.field-input {
  width: 100%;
  min-width: 0;
  text-align: center;
  font-family: var(--font-num);
  font-size: var(--fs-lg);
  font-weight: 700;
  color: var(--ink);
  background: var(--card);
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 5px 2px;
  -moz-appearance: textfield;
}
.field-input::-webkit-inner-spin-button,
.field-input::-webkit-outer-spin-button { -webkit-appearance: none; margin: 0; }
.field-tip {
  grid-column: 2 / -1;
  text-align: right;
  font-size: var(--fs-xs);
  color: var(--ink-2);
}
.quick-row { display: grid; grid-template-columns: repeat(4, 1fr); gap: 4px; }
.quick {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 4px 0;
  font-size: var(--fs-xs);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.fee-line {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--ink-2);
}
.fee-line b { font-size: var(--fs-base); color: var(--ink); }
.fee-comm { margin-left: auto; }
.trade-btn {
  width: 100%;
  justify-content: center;
  color: var(--on-brand);
  font-size: var(--fs-lg);
  padding: 10px 18px;
}
.trade-btn.buy { background: var(--up); }
.trade-btn.sell { background: var(--down); }
.trade-btn:disabled { color: var(--ink); }
.reason { color: var(--orange); font-size: var(--fs-xs); font-weight: 700; text-align: center; }

/* 当前委托折叠 */
.orders-mini { border-top: 1px dashed var(--dash); padding-top: 4px; }
.orders-toggle {
  width: 100%;
  border: 0;
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-body);
  font-size: var(--fs-xs);
  font-weight: 700;
  text-align: left;
  cursor: pointer;
  padding: 2px 0;
}
.chev { float: right; }
.order-list { margin-top: 2px; }
.order-none { font-size: var(--fs-xs); color: var(--ink-2); padding: 2px 0; }
.order-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--sp-2);
  padding: 4px 0;
  border-bottom: 1px solid var(--line);
  font-size: var(--fs-xs);
}
.order-item:last-child { border-bottom: 0; }
.order-main, .order-sub { display: inline-flex; align-items: center; gap: 6px; min-width: 0; }
.order-side {
  font-weight: 800;
  padding: 0 4px;
  border-radius: var(--radius-sm);
  color: var(--on-brand);
}
.order-side.buy { background: var(--up); }
.order-side.sell { background: var(--down); }
.order-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.order-overnight { border: var(--border-thin); border-radius: var(--radius-sm); padding: 0 3px; }
.order-price { font-weight: 700; }
.order-fill { color: var(--ink-2); }
.order-cancel {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 1px 7px;
  font-size: var(--fs-xs);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.order-cancel:disabled { opacity: 0.5; cursor: not-allowed; }

.flash-up { animation: flashUp 0.6s ease-out; }
.flash-down { animation: flashDown 0.6s ease-out; }
@keyframes flashUp { 0% { background: var(--up-flash); } 100% { background: var(--card); } }
@keyframes flashDown { 0% { background: var(--down-flash); } 100% { background: var(--card); } }
@media (prefers-reduced-motion: reduce) {
  .flash-up, .flash-down { animation: none; }
}
</style>
