<template>
  <div class="trade-card card">
    <div class="trade-head">
      <span class="trade-title">
        <SvgIcon name="banknote" class="trade-ic" />交易
      </span>
      <dl class="trade-kv">
        <dt>现价</dt>
        <dd class="num" :class="[priceCls(changePct), flashCls]">{{ fmtPrice(price, digits) }}</dd>
        <dt>可用资金</dt>
        <dd class="num">{{ fmtMoney(availCash) }}</dd>
        <dt>可卖股数</dt>
        <dd class="num">{{ holdingShares }}</dd>
      </dl>
    </div>

    <!-- 休市横幅：市价要开盘才能成交，限价委托则作为隔夜委托留到次日 -->
    <div v-if="!isOpen" class="trade-banner">
      <SvgIcon name="alert" class="banner-ic" />休市中 · 限价委托将作为隔夜委托留到次日
    </div>

    <div class="trade-ticket">
      <!-- 方向 -->
      <div class="side-tabs">
        <button class="side-tab buy" :class="{ on: side === 'buy' }" @click="side = 'buy'">
          <SvgIcon name="plus" class="col-ic" />买入
        </button>
        <button class="side-tab sell" :class="{ on: side === 'sell' }" @click="side = 'sell'">
          <SvgIcon name="minus" class="col-ic" />卖出
        </button>
      </div>

      <!-- 价格类型：市价即刻成交 / 限价排队（隔夜有效） -->
      <div class="mode-tabs">
        <button class="mode-tab" :class="{ on: mode === 'market' }" @click="mode = 'market'">市价</button>
        <button class="mode-tab" :class="{ on: mode === 'limit' }" @click="mode = 'limit'">限价</button>
        <span class="mode-hint">{{ mode === 'market' ? '按现价立刻成交' : (isOpen ? '触价才成交 · 收盘自动作废' : '隔夜委托 · 按明日涨跌停校验') }}</span>
      </div>

      <!-- 限价输入 -->
      <div v-if="mode === 'limit'" class="field">
        <label class="field-lab">委托价</label>
        <el-input-number
          v-model="limitPrice"
          :min="0"
          :step="digits === 3 ? 0.001 : 0.01"
          :precision="digits"
          :controls="false"
          size="large"
          class="field-input"
          placeholder="限价"
        />
        <span class="field-tip">
          <button class="tip-btn" :disabled="!effLimitUp" @click="limitPrice = effLimitUp">
            {{ isOpen ? '涨停' : '明日涨停' }}
          </button>
          <button class="tip-btn" @click="limitPrice = price">{{ isOpen ? '现价' : '今收' }}</button>
          <button class="tip-btn" :disabled="!effLimitDown" @click="limitPrice = effLimitDown">
            {{ isOpen ? '跌停' : '明日跌停' }}
          </button>
        </span>
      </div>

      <!-- 数量 -->
      <div class="field">
        <label class="field-lab">数量</label>
        <el-input-number
          v-model="qty"
          :min="0"
          :step="100"
          :controls="false"
          size="large"
          class="field-input"
          placeholder="股数"
        />
        <span class="field-tip num">{{ side === 'buy' ? '可买 ' + maxBuy : '可卖 ' + maxSell }}</span>
      </div>

      <div class="quick-row">
        <button class="quick" @click="setQty(100)">1手</button>
        <button class="quick" @click="setQty(500)">5手</button>
        <button class="quick" @click="setHalf">半仓</button>
        <button class="quick" @click="setAll">全仓</button>
      </div>

      <!-- 费用预估：限价按委托价算，市价按现价算 -->
      <dl class="kv fee">
        <dt>{{ mode === 'limit' ? '委托金额' : '预估金额' }}</dt>
        <dd>{{ fmtMoney(activeAmount) }}</dd>
        <dt>预估佣金</dt>
        <dd>{{ fmtMoney(activeCommission) }}</dd>
        <template v-if="side === 'sell'">
          <dt>预估印花税</dt>
          <dd>{{ fmtMoney(activeTax) }}</dd>
          <dt class="fee-total">预计到账</dt>
          <dd class="fee-total down">{{ fmtMoney(activeTotal) }}</dd>
        </template>
        <template v-else>
          <dt class="fee-total">{{ mode === 'limit' ? '冻结资金' : '合计支出' }}</dt>
          <dd class="fee-total up">{{ fmtMoney(activeTotal) }}</dd>
        </template>
      </dl>

      <button class="btn trade-btn" :class="side" :disabled="activeDisabled" @click="submit">
        {{ submitLabel }}
      </button>
      <div v-if="activeReason" class="reason">{{ activeReason }}</div>
    </div>

    <!-- 当前委托：全部挂单（含隔夜），可撤单 -->
    <div class="order-list">
      <div class="order-list-head">
        <span>当前委托</span>
        <span v-if="orders.length" class="num">{{ orders.length }} 笔</span>
      </div>
      <div v-if="!orders.length" class="order-none">没有挂单——盘中挂的收盘自动作废，收盘后挂的是隔夜委托</div>
      <div v-for="o in orders" :key="o.id" class="order-item">
        <div class="order-main">
          <span class="order-side" :class="o.side === 'BUY' ? 'buy' : 'sell'">
            {{ o.side === 'BUY' ? '买' : '卖' }}
          </span>
          <span class="order-name">{{ o.stockName }}</span>
          <span v-if="o.gameDay < marketDay" class="order-overnight" title="隔夜挂单">隔夜</span>
        </div>
        <div class="order-sub">
          <span class="num order-price">¥{{ fmtPrice(o.limitPrice, digits) }}</span>
          <span class="num order-fill">{{ o.filledShares }}/{{ o.shares }}</span>
          <button class="order-cancel" :disabled="orderBusy" @click="onCancel(o)">撤</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { ElInputNumber } from 'element-plus/es/components/input-number/index.mjs'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import 'element-plus/es/components/input-number/style/css'
import { buy, sell } from '@/api/trade'
import { placeOrder, cancelOrder, fetchOrders } from '@/api/orders'
import SvgIcon from './SvgIcon.vue'
import { priceCls, fmtMoney, fmtPrice, priceDigits } from '@/utils/format'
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
  qty.value = v
}
function setAll() {
  setQty(side.value === 'buy' ? maxBuy.value : maxSell.value)
}
function setHalf() {
  setQty(Math.floor((side.value === 'buy' ? maxBuy.value : maxSell.value) / 2 / 100) * 100)
}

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
.trade-card { padding: var(--sp-4); }
.trade-head {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}
.trade-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-family: var(--font-body);
  font-size: var(--fs-lg);
  font-weight: 800;
}
.trade-ic { width: 1em; height: 1em; color: var(--brand); }
.trade-kv {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 2px var(--sp-3);
  font-size: var(--fs-sm);
}
.trade-kv dt { color: var(--ink-2); }
.trade-kv dd { margin: 0; text-align: right; font-weight: 700; }

.trade-banner {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  background: var(--yellow-soft);
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 6px var(--sp-3);
  font-weight: 700;
  font-size: var(--fs-base);
  margin-bottom: var(--sp-3);
}
.banner-ic { width: 1.1em; height: 1.1em; color: var(--orange); }

.trade-ticket {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.side-tabs {
  display: grid;
  grid-template-columns: 1fr 1fr;
  border: var(--border);
  border-radius: var(--radius-pill);
  overflow: hidden;
  background: var(--card);
}
.side-tab {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-body);
  font-size: var(--fs-md);
  font-weight: 800;
  padding: 8px 0;
  cursor: pointer;
  transition: opacity var(--dur-1) var(--ease-out);
}
.side-tab + .side-tab { border-left: var(--border); }
.side-tab.buy.on { background: var(--up); color: var(--on-brand); }
.side-tab.sell.on { background: var(--down); color: var(--on-brand); }
.col-ic { width: 0.9em; height: 0.9em; }

/* 价格类型 */
.mode-tabs {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.mode-tab {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 4px 12px;
  font-size: var(--fs-sm);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
  transition: opacity var(--dur-1) var(--ease-out);
}
.mode-tab.on {
  background: var(--ink);
  color: var(--paper);
  border-color: var(--ink);
}
.mode-hint {
  margin-left: auto;
  font-size: var(--fs-xs);
  color: var(--ink-2);
}

/* 字段行：标签 + 输入 + 提示，同一套栅格 */
.field {
  display: grid;
  grid-template-columns: 52px 1fr;
  align-items: center;
  gap: 4px var(--sp-2);
}
.field-lab {
  font-size: var(--fs-sm);
  color: var(--ink-2);
}
.field-input { width: 100%; }
.field-tip {
  grid-column: 2;
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-xs);
  color: var(--ink-2);
}
.tip-btn {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 1px 8px;
  font-size: var(--fs-xs);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.tip-btn:hover:not(:disabled) { background: var(--hover); color: var(--ink); }
.tip-btn:disabled { opacity: 0.4; cursor: not-allowed; }

.quick-row { display: flex; gap: 6px; }
.quick {
  flex: 1;
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 4px 0;
  font-size: var(--fs-sm);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
  transition: opacity var(--dur-1) var(--ease-out);
}
.quick:hover { background: var(--hover); color: var(--ink); }

.fee {
  border-top: 1px dashed var(--dash);
  padding-top: var(--sp-2);
  font-size: var(--fs-sm);
}
.fee .fee-total {
  border-top: 1px dashed var(--dash);
  padding-top: var(--sp-1);
  margin-top: var(--sp-1);
  color: var(--ink);
}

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

.reason {
  color: var(--orange);
  font-size: var(--fs-xs);
  font-weight: 700;
  text-align: center;
}

/* ---------- 当前委托 ---------- */
.order-list {
  margin-top: var(--sp-3);
  padding-top: var(--sp-3);
  border-top: 1px dashed var(--dash);
}
.order-list-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  font-size: var(--fs-sm);
  font-weight: 800;
  margin-bottom: 4px;
}
.order-none {
  font-size: var(--fs-xs);
  color: var(--ink-2);
  padding: var(--sp-2) 0;
}
.order-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--sp-2);
  padding: 5px 0;
  border-bottom: 1px solid var(--line);
  font-size: var(--fs-sm);
}
.order-item:last-child { border-bottom: 0; }
.order-main,
.order-sub {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.order-side {
  font-weight: 800;
  font-size: var(--fs-xs);
  padding: 0 5px;
  border-radius: var(--radius-sm);
  color: var(--on-brand);
}
.order-side.buy { background: var(--up); }
.order-side.sell { background: var(--down); }
.order-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.order-overnight {
  font-size: var(--fs-xs);
  color: var(--ink-2);
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 0 4px;
}
.order-price { font-weight: 700; }
.order-fill { color: var(--ink-2); font-size: var(--fs-xs); }
.order-cancel {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 2px 8px;
  font-size: var(--fs-xs);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.order-cancel:hover:not(:disabled) { background: var(--hover); color: var(--ink); }
.order-cancel:disabled { opacity: 0.5; cursor: not-allowed; }

.flash-up { animation: flashUp 0.6s ease-out; }
.flash-down { animation: flashDown 0.6s ease-out; }
@keyframes flashUp {
  0% { background: var(--up-flash); }
  100% { background: var(--card); }
}
@keyframes flashDown {
  0% { background: var(--down-flash); }
  100% { background: var(--card); }
}
@media (prefers-reduced-motion: reduce) {
  .flash-up,
  .flash-down { animation: none; }
  .side-tab,
  .mode-tab,
  .quick { transition: none; }
}

@media (max-width: 760px) {
  .trade-head { gap: var(--sp-1); }
  .trade-kv { font-size: var(--fs-xs); }
  .trade-btn { font-size: var(--fs-md); }
  .mode-hint { display: none; }
}
</style>
