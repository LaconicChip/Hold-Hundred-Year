<template>
  <div class="trade-card card">
    <div class="trade-head">
      <span class="trade-title">
        <SvgIcon name="banknote" class="trade-ic" />买卖委托
      </span>
      <dl class="trade-kv">
        <dt>现价</dt>
        <dd class="num" :class="[priceCls(changePct), flashCls]">{{ fmtPrice(price, digits) }}</dd>
        <dt>可用资金</dt>
        <dd class="num">{{ fmtMoney(balance) }}</dd>
        <dt>持仓成本</dt>
        <dd class="num">{{ holdingCost > 0 ? fmtMoney(holdingCost) : '—' }}</dd>
        <dt>持仓市值</dt>
        <dd class="num">{{ holdingValue > 0 ? fmtMoney(holdingValue) : '—' }}</dd>
      </dl>
    </div>

    <!-- 休市横幅（优先级最高，覆盖买入/卖出） -->
    <div v-if="closedReason" class="trade-banner">
      <SvgIcon name="alert" class="banner-ic" />{{ closedReason }}
    </div>

    <!-- 单张下单台：买/卖切换，数量、费用与主按钮只出现一份 -->
    <div class="trade-ticket">
      <div class="side-tabs">
        <button
          class="side-tab buy"
          :class="{ on: side === 'buy' }"
          @click="side = 'buy'"
        >
          <SvgIcon name="plus" class="col-ic" />买入
        </button>
        <button
          class="side-tab sell"
          :class="{ on: side === 'sell' }"
          @click="side = 'sell'"
        >
          <SvgIcon name="minus" class="col-ic" />卖出
        </button>
      </div>

      <el-input-number
        v-model="qty"
        :min="0"
        :step="100"
        :controls="true"
        size="large"
        class="qty-input"
        placeholder="输入股数"
      />

      <div class="quick-row">
        <button class="quick" @click="setQty(100)">1手</button>
        <button class="quick" @click="setQty(500)">5手</button>
        <button v-if="side === 'buy'" class="quick" @click="setBuyHalf">半仓</button>
        <button v-if="side === 'buy'" class="quick" @click="setBuyAll">全仓</button>
        <button v-if="side === 'sell'" class="quick" @click="setSellHalf">半仓</button>
        <button v-if="side === 'sell'" class="quick" @click="setSellAll">全仓</button>
      </div>

      <!-- 费用预估（前端本地估算，与后端一致口径） -->
      <dl class="kv fee">
        <dt>预估金额</dt>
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
          <dt class="fee-total">合计支出</dt>
          <dd class="fee-total up">{{ fmtMoney(activeTotal) }}</dd>
        </template>
      </dl>

      <button class="btn trade-btn" :class="side" :disabled="activeDisabled" @click="submit(side)">
        {{ side === 'buy' ? '买入' : '卖出' }}
      </button>
      <div v-if="activeReason" class="reason">{{ activeReason }}</div>
      <div v-if="notWholeLot" class="lot-warn">委托数量须为 100 的整数倍</div>
    </div>

    <!-- 限价挂单（2026-12-05）：当日有效，收盘未成交自动作废 -->
    <div class="order-ticket">
      <div class="order-head">
        <span class="order-title">
          <SvgIcon name="note" class="trade-ic" />限价挂单
        </span>
        <span class="order-hint">当日有效 · 触价即成交</span>
      </div>

      <div class="order-row">
        <label class="order-label">限价</label>
        <el-input-number
          v-model="limitPrice"
          :min="0"
          :step="digits === 3 ? 0.001 : 0.01"
          :precision="digits"
          :controls="false"
          size="large"
          class="order-input"
          placeholder="限价"
        />
      </div>
      <div class="order-row">
        <label class="order-label">数量</label>
        <el-input-number
          v-model="orderQty"
          :min="0"
          :step="100"
          :controls="false"
          size="large"
          class="order-input"
          placeholder="股数"
        />
      </div>

      <div v-if="orderReason" class="reason">{{ orderReason }}</div>
      <button class="btn order-btn" :class="side" :disabled="orderDisabled" @click="submitOrder">
        {{ side === 'buy' ? '挂买单' : '挂卖单' }}
      </button>
    </div>

    <!-- 当日挂单：全部股票，可撤单 -->
    <div v-if="orders.length" class="order-list">
      <div class="order-list-head">当日挂单 {{ orders.length }} 笔</div>
      <div v-for="o in orders" :key="o.id" class="order-item">
        <div class="order-main">
          <span class="order-side" :class="o.side === 'BUY' ? 'buy' : 'sell'">
            {{ o.side === 'BUY' ? '买' : '卖' }}
          </span>
          <span class="order-name">{{ o.stockName }}</span>
          <span class="num order-price">¥{{ fmtPrice(o.limitPrice, digits) }}</span>
        </div>
        <div class="order-sub">
          <span class="num">{{ o.filledShares }}/{{ o.shares }} 股</span>
          <button class="order-cancel" :disabled="orderBusy" @click="onCancel(o)">撤单</button>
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

const props = defineProps({
  stockId: { type: Number, required: true },
  price: { type: Number, default: 0 }, // 现价（quotes store，WS 快照驱动实时跳动）
  changePct: { type: Number, default: 0 }, // 已是百分数
  isOpen: { type: Boolean, default: false }, // 可交易时段
  balance: { type: Number, default: 0 }, // 可用资金（user.assets.cash）
  holdingShares: { type: Number, default: 0 }, // 当前股可卖股数（T+1：available_shares）
  holdingCost: { type: Number, default: 0 }, // 持仓成本价（avg_cost）
  holdingValue: { type: Number, default: 0 }, // 持仓市值（现价 × 持股数）
  // 本局涨跌停价（服务端按模式算好；0 = 无涨跌停，ETF 就是这一类）
  limitUp: { type: Number, default: 0 },
  limitDown: { type: Number, default: 0 }
})

const emit = defineEmits(['traded'])
const quotes = useQuotesStore()
// 现价位数：ETF 0.001、股票 0.01
const digits = computed(() => priceDigits(quotes.defOf(props.stockId)))

const qty = ref(0)
const side = ref('buy')
const loading = ref(false)

// 现价跳动闪烁：现价变化时背景闪一次红/绿（与行情表同款动效）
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
// 红涨绿跌（现价块按当日涨跌幅着色，闪烁按逐跳方向）


function setQty(v) {
  qty.value = v
}
// 买入全仓：按可用资金估算可买整手数（floor 到 100 股）
function maxBuyShares() {
  if (!props.price || props.price <= 0 || props.balance <= 0) return 0
  return Math.floor(props.balance / props.price / 100) * 100
}
function setBuyAll() {
  setQty(maxBuyShares())
}
function setBuyHalf() {
  setQty(Math.floor(maxBuyShares() / 2 / 100) * 100)
}
// 卖出全仓/半仓：按持仓股数（floor 到 100 股）
function setSellAll() {
  setQty(Math.floor(props.holdingShares / 100) * 100)
}
function setSellHalf() {
  setQty(Math.floor(props.holdingShares / 2 / 100) * 100)
}

// 数量合法性：>0 且为 100 整数倍
const validQty = computed(() => qty.value > 0 && qty.value % 100 === 0)
const notWholeLot = computed(() => qty.value > 0 && qty.value % 100 !== 0)

// 禁用原因（按优先级逐条）
const closedReason = computed(() => (props.isOpen ? '' : '休市中，无法下单'))
// 涨跌停只看服务端下发的价位：0 表示这只标的没有涨跌停（ETF）。
// 原来写死 ±9.8% 的做法在快速模式（±20%）下会把 +10% 的 ETF 误判成封死，已经废弃。
const buyReason = computed(() => {
  if (closedReason.value) return ''
  if (props.limitUp > 0 && props.price >= props.limitUp - 1e-9) return '涨停封死，买单排不上'
  return ''
})
const sellReason = computed(() => {
  if (closedReason.value) return ''
  if (props.limitDown > 0 && props.price <= props.limitDown + 1e-9) return '跌停封死，卖不出去'
  return ''
})
const buyDisabled = computed(() => !!closedReason.value || !!buyReason.value || !validQty.value)
const sellDisabled = computed(() => !!closedReason.value || !!sellReason.value || !validQty.value)

// 费用预估口径：佣金万3 最低5元，卖出印花税千1（与后端 GameConstants.COMMISSION_RATE=0.0003 一致）
function commissionOf(amount) {
  return Math.max(amount * 0.0003, 5)
}
const buyAmount = computed(() => +(qty.value * props.price).toFixed(2))
const buyCommission = computed(() => +commissionOf(buyAmount.value).toFixed(2))
const buyTotal = computed(() => +(buyAmount.value + buyCommission.value).toFixed(2))

const sellAmount = computed(() => +(qty.value * props.price).toFixed(2))
const sellCommission = computed(() => +commissionOf(sellAmount.value).toFixed(2))
const sellTax = computed(() => +(sellAmount.value * 0.001).toFixed(2))
const sellTotal = computed(() => +(sellAmount.value - sellCommission.value - sellTax.value).toFixed(2))

// 单张下单台：当前买/卖方向的费用与禁用原因只算一份
const activeAmount = computed(() => (side.value === 'buy' ? buyAmount.value : sellAmount.value))
const activeCommission = computed(() => (side.value === 'buy' ? buyCommission.value : sellCommission.value))
const activeTax = computed(() => (side.value === 'buy' ? 0 : sellTax.value))
const activeTotal = computed(() => (side.value === 'buy' ? buyTotal.value : sellTotal.value))
const activeDisabled = computed(() => (side.value === 'buy' ? buyDisabled.value : sellDisabled.value))
const activeReason = computed(() => (side.value === 'buy' ? buyReason.value : sellReason.value))

async function submit(side) {
  // 非整手前端拦截（理论上按钮已禁用，二次保险）
  if (!validQty.value) {
    ElMessage.warning('委托数量须为 100 的整数倍')
    return
  }
  if (loading.value) return
  loading.value = true
  try {
    const api = side === 'buy' ? buy : sell
    // 调用后端：失败 Error(msg) 透传（如涨停封死/休市中/非整手/资金不足）
    const dto = await api(props.stockId, qty.value)
    // 成功：TradeResultDTO {stockId,shares,price,amount,commission,tax,balance}
    const p = dto.price != null ? dto.price : props.price
    ElMessage.success(
      `${side === 'buy' ? '买入' : '卖出'}成交 ${qty.value} 股 ｜ 成交价 ${fmtMoney(p)} ｜ 金额 ${fmtMoney(dto.amount)} ｜ 佣金 ${fmtMoney(dto.commission)}`
    )
    qty.value = 0
    emit('traded') // 通知父页刷新持仓与资产
  } catch (err) {
    // 业务失败文案直接透传（后端 msg）
    ElMessage.error({ message: err && err.message ? err.message : '委托失败', grouping: true })
  } finally {
    loading.value = false
  }
}

// ---------------- 限价挂单（2026-12-05） ----------------

const limitPrice = ref(0)
const orderQty = ref(0)
const orderBusy = ref(false)
const orders = ref([])

const validOrderQty = computed(() => orderQty.value > 0 && orderQty.value % 100 === 0)

// 挂单禁用原因（按优先级逐条；服务端还会再校验一遍，这里只是别让玩家白点）
const orderReason = computed(() => {
  if (closedReason.value) return closedReason.value
  if (!(limitPrice.value > 0)) return '先填限价'
  if (!validOrderQty.value) return '委托数量须为 100 的整数倍'
  if (props.limitUp > 0 && limitPrice.value > props.limitUp + 1e-9) return '限价高于今日涨停价'
  if (props.limitDown > 0 && limitPrice.value < props.limitDown - 1e-9) return '限价低于今日跌停价'
  return ''
})
const orderDisabled = computed(() => !!orderReason.value || orderBusy.value)

async function submitOrder() {
  if (orderDisabled.value) return
  orderBusy.value = true
  try {
    const dto = await placeOrder(props.stockId, side.value === 'buy' ? 'BUY' : 'SELL',
      limitPrice.value, orderQty.value)
    ElMessage.success(`已挂单：${dto.stockName} ${dto.side === 'BUY' ? '买' : '卖'} ${dto.shares} 股 @ ¥${dto.limitPrice}`)
    orderQty.value = 0
    await loadOrders()
    emit('traded')
  } catch (err) {
    ElMessage.error({ message: err && err.message ? err.message : '挂单失败', grouping: true })
  } finally {
    orderBusy.value = false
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
    orders.value = [] // 拉不到就当没有，不打断下单台
  }
}

// 挂单成交只走消息推送、面板本身收不到事件，所以开盘期间定时拉一次；
// 休市时挂单已全部作废，没有轮询必要。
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
/* 资金口径用一条紧凑键值表，不再四个带框小卡 */
.trade-kv {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 2px var(--sp-3);
  font-size: var(--fs-sm);
}
.trade-kv dt { color: var(--ink-2); }
.trade-kv dd { margin: 0; text-align: right; font-weight: 700; }

/* 休市横幅 */
.trade-banner {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  background: var(--yellow-soft);
  border: var(--border);
  border-radius: var(--radius-sm);
  padding: 6px var(--sp-3);
  font-weight: 700;
  font-size: var(--fs-base);
  margin-bottom: var(--sp-3);
}
.banner-ic { width: 1.1em; height: 1.1em; color: var(--orange); }

/* 单张下单台：买卖切换后，数量、费用与主按钮只有一份 */
.trade-ticket {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.side-tabs {
  display: grid;
  grid-template-columns: 1fr 1fr;
  border: 1.5px solid var(--ink);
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
  transition: 0.08s;
}
.side-tab + .side-tab { border-left: 1.5px solid var(--ink); }
.side-tab.buy.on { background: var(--up); color: var(--on-brand); }
.side-tab.sell.on { background: var(--down); color: var(--on-brand); }
.col-ic { width: 0.9em; height: 0.9em; }

.qty-input { width: 100%; }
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
  transition: 0.08s;
}
.quick:hover { background: var(--hover); color: var(--ink); border-color: var(--ink); }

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

/* 现价跳动闪烁（0.6s，尊重 prefers-reduced-motion） */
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
}
.lot-warn {
  margin-top: var(--sp-2);
  color: var(--orange);
  font-size: var(--fs-sm);
  font-weight: 700;
  text-align: center;
}

/* ---------- 限价挂单 ---------- */
.order-ticket {
  margin-top: var(--sp-4);
  padding-top: var(--sp-3);
  border-top: 1px dashed var(--dash);
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.order-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: var(--sp-2);
}
.order-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-base);
  font-weight: 800;
}
.order-hint {
  font-size: var(--fs-xs);
  color: var(--ink-2);
}
.order-row {
  display: grid;
  grid-template-columns: 44px 1fr;
  align-items: center;
  gap: var(--sp-2);
}
.order-label {
  font-size: var(--fs-sm);
  color: var(--ink-2);
}
.order-input { width: 100%; }
.order-btn {
  width: 100%;
  justify-content: center;
  color: var(--on-brand);
  font-size: var(--fs-md);
  padding: 8px 18px;
}
.order-btn.buy { background: var(--up); }
.order-btn.sell { background: var(--down); }
.order-btn:disabled { color: var(--ink); }

.order-list {
  margin-top: var(--sp-3);
  padding-top: var(--sp-2);
  border-top: 1px dashed var(--dash);
}
.order-list-head {
  font-size: var(--fs-xs);
  color: var(--ink-2);
  margin-bottom: 4px;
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
.order-price { font-weight: 700; }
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

@media (max-width: 760px) {
  .trade-head { gap: var(--sp-1); }
  .trade-kv { font-size: var(--fs-xs); }
  .trade-btn { font-size: var(--fs-md); }
}
</style>
