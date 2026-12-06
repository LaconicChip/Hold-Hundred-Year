<template>
  <!-- ==================== 宽屏（PC / 平板横屏）：纵版下单台 ==================== -->
  <div v-if="!isNarrow" class="trade-card card trade-wide">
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

    <!-- 阶段横幅：午休说"下午撮合"，只有收盘后才说"隔夜"（午休不算隔夜） -->
    <div v-if="phaseNote" class="trade-banner">
      <SvgIcon name="alert" class="banner-ic" />{{ phaseNote }}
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

      <!-- 价格类型：市价即刻成交 / 限价排队（收盘后为隔夜有效） -->
      <div class="mode-tabs">
        <button class="mode-tab" :class="{ on: mode === 'market' }" @click="mode = 'market'">市价</button>
        <button class="mode-tab" :class="{ on: mode === 'limit' }" @click="mode = 'limit'">限价</button>
        <span class="mode-hint">{{ modeHint }}</span>
      </div>

      <!-- 本单适用的那块板：盘中与午休是今日的，收盘后是明日的预测板。
           只有「一键填」按钮而看不到数字，玩家就没法判断委托价离板多远。 -->
      <div class="lim-row">
        <template v-if="hasBoards">
          <span class="lim-chip up">{{ useNext ? '明日涨停' : '今日涨停' }}
            <b class="num" :class="{ 'no-val': !(effLimitUp > 0) }">{{ effLimitUp > 0 ? fmtPrice(effLimitUp, digits) : '—' }}</b>
          </span>
          <span class="lim-chip down">{{ useNext ? '明日跌停' : '今日跌停' }}
            <b class="num" :class="{ 'no-val': !(effLimitDown > 0) }">{{ effLimitDown > 0 ? fmtPrice(effLimitDown, digits) : '—' }}</b>
          </span>
        </template>
        <span v-else class="lim-note">本品种无涨跌停</span>
      </div>

      <!-- 委托价：右侧一键填涨停 / 现价 / 跌停（收盘后那两枚换成本局预测的明日板） -->
      <div v-if="mode === 'limit'" class="field">
        <label class="field-lab">委托价</label>
        <el-input-number
          v-model="limitPrice"
          :min="0"
          :step="priceStep"
          :precision="digits"
          :controls="false"
          size="large"
          class="field-input"
          placeholder="限价"
        />
        <span class="field-tip">
          <button class="tip-btn" :disabled="!(effLimitUp > 0)" @click="limitPrice = effLimitUp">
            {{ useNext ? '明日涨停' : '涨停' }}
          </button>
          <button class="tip-btn" @click="fillNow">{{ phase === 'closed' ? '今收' : '现价' }}</button>
          <button class="tip-btn" :disabled="!(effLimitDown > 0)" @click="limitPrice = effLimitDown">
            {{ useNext ? '明日跌停' : '跌停' }}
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
        <button class="quick" @click="setFraction(0.25)">1/4仓</button>
        <button class="quick" @click="setFraction(1/3)">1/3仓</button>
        <button class="quick" @click="setFraction(0.5)">1/2仓</button>
        <button class="quick" @click="setFraction(1)">全仓</button>
      </div>

      <!-- 费用明细：限价按委托价算，市价按现价算；卖出多一行印花税 -->
      <dl class="kv fee">
        <dt>{{ mode === 'limit' ? '委托金额' : '预估金额' }}</dt>
        <dd>{{ feeText(activeAmount) }}</dd>
        <dt>预估佣金</dt>
        <dd>{{ feeText(activeCommission) }}</dd>
        <template v-if="side === 'sell'">
          <dt>预估印花税</dt>
          <dd>{{ feeText(activeTax) }}</dd>
          <dt class="fee-total">预计到账</dt>
          <dd class="fee-total down">{{ feeText(activeTotal) }}</dd>
        </template>
        <template v-else>
          <dt class="fee-total">{{ mode === 'limit' ? '冻结资金' : '合计支出' }}</dt>
          <dd class="fee-total up">{{ feeText(activeTotal) }}</dd>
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

  <!-- ==================== 窄屏（手机竖屏）：抽屉版，照东方财富左右两栏 ==================== -->
  <div v-else class="trade-card trade-narrow">
    <!-- 一行：现价 / 涨跌 / 收起（可用资金在右栏，这里不重复） -->
    <div class="trade-top">
      <b class="tt-price num" :class="priceCls(changePct)">{{ fmtPrice(price, digits) }}</b>
      <span class="tt-pct num" :class="priceCls(changePct)">{{ fmtPct(changePct) }}</span>
      <button class="tt-close" @click="$emit('close')">收起</button>
    </div>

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

    <div class="trade-body">
      <div class="trade-left" :class="side">
        <div v-if="mode === 'limit'" class="field">
          <span class="field-lab">委托价</span>
          <button class="step" @click="stepPrice(-1)">−</button>
          <input v-model.number="limitPrice" class="field-input num" type="number"
                 :step="priceStep" :min="0" inputmode="decimal" />
          <button class="step" @click="stepPrice(1)">+</button>
        </div>

        <div class="field">
          <span class="field-lab">数量</span>
          <button class="step" @click="stepQty(-1)">−</button>
          <input v-model.number="qty" class="field-input num" type="number"
                 step="100" min="0" inputmode="numeric" placeholder="股数" />
          <button class="step" @click="stepQty(1)">+</button>
        </div>

        <div class="quick-row">
          <button class="quick" @click="setFraction(0.25)">1/4仓</button>
          <button class="quick" @click="setFraction(1/3)">1/3仓</button>
          <button class="quick" @click="setFraction(0.5)">1/2仓</button>
          <button class="quick" @click="setFraction(1)">全仓</button>
        </div>

        <button class="btn trade-btn" :class="side" :disabled="activeDisabled" @click="submit">
          {{ submitLabel }}
        </button>
      </div>

      <!-- 右栏：涨跌停两枚描边小片 + 可买可卖 / 可用 / 冻结或预计 -->
      <div class="trade-right">
        <!-- 标签跟着板走：盘中与午休是今日的板，收盘后挂的是隔夜单、那是明日的板。
             只写「涨停」会把明日的数说成今日的，玩家据此挂单会误判。 -->
        <template v-if="hasBoards">
          <span class="lim up">{{ useNext ? '明日涨停' : '今日涨停' }} <b class="num" :class="{ 'no-val': !(effLimitUp > 0) }">{{ effLimitUp > 0 ? fmtPrice(effLimitUp, digits) : '—' }}</b></span>
          <span class="lim down">{{ useNext ? '明日跌停' : '今日跌停' }} <b class="num" :class="{ 'no-val': !(effLimitDown > 0) }">{{ effLimitDown > 0 ? fmtPrice(effLimitDown, digits) : '—' }}</b></span>
        </template>
        <span v-else class="lim">本品种无涨跌停</span>
        <span class="lim">{{ side === 'buy' ? '可买' : '可卖' }} <b class="num">{{ side === 'buy' ? maxBuy : maxSell }}</b> 股</span>
        <span class="lim">可用 <b class="num">{{ fmtMoney(availCash) }}</b></span>
        <span class="lim">{{ mode === 'limit' ? (side === 'buy' ? '冻结' : '预计') : '合计' }}
          <b class="num">{{ hasQty ? fmtMoney(activeTotal) : '' }}</b></span>
      </div>
    </div>

    <div v-if="activeReason" class="reason">{{ activeReason }}</div>
    <div v-else-if="phaseNote" class="reason">{{ phaseNote }}</div>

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
</template>

<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { ElInputNumber } from 'element-plus/es/components/input-number/index.mjs'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import 'element-plus/es/components/input-number/style/css'
import { buy, sell } from '@/api/trade'
import { placeOrder, cancelOrder, fetchOrders } from '@/api/orders'
import SvgIcon from './SvgIcon.vue'
import { priceCls, fmtMoney, fmtPrice, fmtPct, priceDigits } from '@/utils/format'
import { useIsNarrow } from '@/utils/viewport'
import { useQuotesStore } from '@/stores/quotes'
import { useMarketStore } from '@/stores/market'

/**
 * 交易面板：一套下单逻辑，两种版式。
 *
 * <p>宽屏（PC / 平板横屏）走纵版下单台——现价/可用/可卖三行、休市或午休横幅、大号方向
 * 分段、市价/限价带右侧说明、委托价一键填涨停/现价/跌停、费用四行明细、整块下单按钮、
 * 底部独立「当前委托」区。窄屏（手机竖屏）走抽屉版——左右两栏：左操作（描边大框 − 数字 +、
 * 仓位快捷键、大按钮），右数据（涨跌停小片 + 可买/可用/冻结）。
 *
 * <p>两端 DOM 与样式都各自成套（`.trade-wide` / `.trade-narrow` 前缀隔离，互不覆写），
 * 断点由 utils/viewport.js 的 matchMedia 决定，与 StockDetail.vue 里抽屉的 @media 同值。
 * 改一端不会连带另一端，但**下单校验、阶段语义、挂单列表这些逻辑是同一份**，别复制。
 *
 * <p>限价委托：午休挂的今天下午撮合、收盘作废；收盘后挂的才是隔夜单，按明日涨跌停校验，
 * 列表里带「隔夜」角标。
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
  nextLimitDown: { type: Number, default: 0 },
  /** 市场态（MORNING_OPEN/LUNCH_BREAK/CLOSED/...）：用来区分「午休挂单」与「隔夜委托」 */
  marketState: { type: String, default: '' }
})

const emit = defineEmits(['traded', 'close'])
const quotes = useQuotesStore()
const market = useMarketStore()
const digits = computed(() => priceDigits(quotes.defOf(props.stockId)))
const isNarrow = useIsNarrow()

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

// 宽屏现价那一跳的闪底（窄屏抽屉顶部不需要，动画留给主角）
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

/**
 * 交易阶段：
 * open   = 盘中（含下午）— 今日的板、当日有效
 * lunch  = 午休 — 打的是今天下午的单，**不是隔夜**
 * closed = 收盘后/未开盘 — 隔夜委托，按明日涨跌停校验
 */
const phase = computed(() => {
  const s = props.marketState
  if (s === 'MORNING_OPEN' || s === 'AFTERNOON_OPEN') return 'open'
  if (s === 'LUNCH_BREAK') return 'lunch'
  return 'closed'
})
// 用哪套板：盘中与午休都用今天的；只有收盘后（真隔夜）才换明日的。
// 拿不到明日价时显示「—」而不回退成今天——回退会让玩家以为这就是明日的板。
const useNext = computed(() => phase.value === 'closed')
const effLimitUp = computed(() => (useNext.value ? props.nextLimitUp : props.limitUp))
const effLimitDown = computed(() => (useNext.value ? props.nextLimitDown : props.limitDown))
// ETF 无涨跌停（接口把 limitUp/limitDown 下发成 0）：两端都别摆两枚「—」，直接说明白
const hasBoards = computed(() => props.limitUp > 0 || props.nextLimitUp > 0)

// 市价/限价右侧那句说明（宽屏）：午休与盘中都说"收盘作废"，只有隔夜才说明日校验
const modeHint = computed(() => {
  if (mode.value === 'market') return '按现价立刻成交'
  return phase.value === 'closed' ? '隔夜委托 · 按明日涨跌停校验' : '触价才成交 · 收盘自动作废'
})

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

/**
 * 数量还没填（或填 0）时，费用几行一律留白。
 * 按 0 股算出来的数是"佣金最低 5 元"这条规则的副产物：买入显示冻结 5.00、
 * 卖出显示预计到账 -5.00，玩家会读成"单子还没下就先亏五块"。
 */
const hasQty = computed(() => Number(qty.value) > 0)
function feeText(v) {
  return hasQty.value ? fmtMoney(v) : ''
}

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
/** 一键填「现价 / 今收」：两者其实是同一个 props.price，叫法按阶段分开 */
function fillNow() {
  limitPrice.value = +Number(props.price || 0).toFixed(digits.value)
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
      return phase.value === 'closed' ? '委托价高于预测明日涨停价' : '委托价高于今日涨停价'
    }
    if (effLimitDown.value > 0 && limitPrice.value < effLimitDown.value - 1e-9) {
      return phase.value === 'closed' ? '委托价低于预测明日跌停价' : '委托价低于今日跌停价'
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
  // 只有收盘后挂的才叫隔夜；午休挂的是下午的单
  return phase.value === 'closed' ? `隔夜挂${verb}单` : `挂${verb}单`
})
/** 阶段提示：午休说清楚是"下午撮合"，收盘说清楚是"隔夜" */
const phaseNote = computed(() => {
  if (phase.value === 'lunch') return '午休中 · 挂单下午开盘后撮合，收盘未成交自动作废'
  if (phase.value === 'closed') return '休市 · 限价单为隔夜委托，按明日涨跌停校验'
  return ''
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
/* ======================================================================
   宽屏（PC / 平板横屏）：纵版下单台。全部规则都挂在 .trade-wide 上。
   ====================================================================== */
.trade-wide { padding: var(--sp-4); }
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
  /* 阶段那句说明（"休市 · 限价单为隔夜委托，按明日涨跌停校验"）在 360px 侧栏里
     用 fs-base 会把"校验"劈成两行，收到 12px 刚好一行放完 */
  font-size: var(--fs-sm);
  line-height: 1.4;
  text-align: center;
  margin-bottom: var(--sp-3);
}
.banner-ic { width: 1.1em; height: 1.1em; color: var(--orange); }

.trade-ticket { display: flex; flex-direction: column; gap: var(--sp-2); }
.trade-wide .side-tabs {
  display: grid;
  grid-template-columns: 1fr 1fr;
  border: var(--border);
  border-radius: var(--radius-pill);
  overflow: hidden;
  background: var(--card);
}
.trade-wide .side-tab {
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
.trade-wide .side-tab + .side-tab { border-left: var(--border); }
.trade-wide .side-tab.buy.on { background: var(--up); color: var(--on-brand); }
.trade-wide .side-tab.sell.on { background: var(--down); color: var(--on-brand); }
.col-ic { width: 0.9em; height: 0.9em; }

.trade-wide .mode-tabs {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.trade-wide .mode-tab {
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
.trade-wide .mode-tab.on {
  background: var(--ink);
  color: var(--paper);
  border-color: var(--ink);
}
.mode-hint {
  margin-left: auto;
  font-size: var(--fs-xs);
  color: var(--ink-2);
}

/* 本单适用的那块板的具体数字；无涨跌停的品种（ETF）改说一句说明，不摆两枚「—」 */
.trade-wide .lim-row { display: flex; align-items: center; gap: 6px; }
.trade-wide .lim-chip {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 2px 8px;
  font-size: var(--fs-xs);
  color: var(--ink-2);
}
.trade-wide .lim-chip b { font-size: var(--fs-base); font-weight: 700; }
.trade-wide .lim-chip.up b { color: var(--up); }
.trade-wide .lim-chip.down b { color: var(--down); }
.trade-wide .lim-chip b.no-val { color: var(--ink-3); }
.trade-wide .lim-note { font-size: var(--fs-xs); color: var(--ink-2); }

/* 字段行：标签 + 输入 + 提示，同一套栅格 */
.trade-wide .field {
  display: grid;
  grid-template-columns: 52px 1fr;
  align-items: center;
  gap: 4px var(--sp-2);
}
.trade-wide .field-lab {
  font-size: var(--fs-sm);
  color: var(--ink-2);
}
.trade-wide .field-input { width: 100%; }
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

.trade-wide .quick-row { display: flex; gap: 6px; }
.trade-wide .quick {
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
.trade-wide .quick:hover { background: var(--hover); color: var(--ink); }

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

.trade-wide .trade-btn {
  width: 100%;
  justify-content: center;
  color: var(--on-brand);
  font-size: var(--fs-lg);
  padding: 10px 18px;
}
.trade-wide .trade-btn.buy { background: var(--up); }
.trade-wide .trade-btn.sell { background: var(--down); }
.trade-wide .trade-btn:disabled { color: var(--ink); }

.trade-wide .reason {
  color: var(--orange);
  font-size: var(--fs-xs);
  font-weight: 700;
  text-align: center;
}

/* ---------- 当前委托（宽屏整块展开） ---------- */
.trade-wide .order-list {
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
.trade-wide .order-none {
  font-size: var(--fs-xs);
  color: var(--ink-2);
  padding: var(--sp-2) 0;
}
.trade-wide .order-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--sp-2);
  padding: 5px 0;
  border-bottom: 1px solid var(--line);
  font-size: var(--fs-sm);
}
.trade-wide .order-item:last-child { border-bottom: 0; }
.trade-wide .order-main,
.trade-wide .order-sub {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.trade-wide .order-side {
  font-weight: 800;
  font-size: var(--fs-xs);
  padding: 0 5px;
  border-radius: var(--radius-sm);
  color: var(--on-brand);
}
.trade-wide .order-side.buy { background: var(--up); }
.trade-wide .order-side.sell { background: var(--down); }
.trade-wide .order-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.trade-wide .order-overnight {
  font-size: var(--fs-xs);
  color: var(--ink-2);
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 0 4px;
}
.trade-wide .order-price { font-weight: 700; }
.trade-wide .order-fill { color: var(--ink-2); font-size: var(--fs-xs); }
.trade-wide .order-cancel {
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
.trade-wide .order-cancel:hover:not(:disabled) { background: var(--hover); color: var(--ink); }
.trade-wide .order-cancel:disabled { opacity: 0.5; cursor: not-allowed; }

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
  .trade-wide .side-tab,
  .trade-wide .mode-tab,
  .trade-wide .quick { transition: none; }
}

/* ======================================================================
   窄屏（手机竖屏）抽屉版：左操作 / 右数据两栏，照东方财富那张图。
   全部规则都挂在 .trade-narrow 上，与上面 .trade-wide 互不覆写。
   断点由 utils/viewport.js 决定（与 StockDetail.vue 抽屉的 @media 同值），
   所以这里不需要再写 @media。
   ====================================================================== */
/* iPad 竖屏（820/834）也走这套抽屉：不限宽的话左栏会被拉到 600 多 px，
   大框里的数字飘在中间很空。620 是量出来的：右栏按内容定宽后左栏约 380px。 */
.trade-narrow { padding: 0 var(--sp-1); max-width: 620px; margin: 0 auto; }
.trade-top { display: flex; align-items: baseline; gap: var(--sp-2); margin-bottom: 4px; }
.tt-price { font-size: var(--fs-lg); line-height: 1.1; }
.tt-pct { font-size: var(--fs-base); font-weight: 700; }
.tt-close {
  margin-left: auto;
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-pill);
  padding: 1px 10px;
  font-size: var(--fs-xs);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}

.row-top { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: 2px; }
.trade-narrow .side-tabs {
  flex: 1;
  display: grid;
  grid-template-columns: 1fr 1fr;
  border: var(--border);
  border-radius: var(--radius-pill);
  overflow: hidden;
  background: var(--card);
}
.trade-narrow .side-tab {
  border: 0;
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-body);
  font-size: var(--fs-md);
  font-weight: 800;
  padding: 7px 0;
  cursor: pointer;
}
.trade-narrow .side-tab + .side-tab { border-left: var(--border); }
.trade-narrow .side-tab.buy.on { background: var(--up); color: var(--on-brand); }
.trade-narrow .side-tab.sell.on { background: var(--down); color: var(--on-brand); }
.trade-narrow .mode-tabs { display: flex; gap: 2px; }
.trade-narrow .mode-tab {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 6px 12px;
  font-size: var(--fs-base);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.trade-narrow .mode-tab.on { background: var(--ink); color: var(--paper); border-color: var(--ink); }

/* 右栏按内容定宽（max-content），左栏吃掉剩下的全部宽度：
   固定 1fr 分栏在平板竖屏上会让右栏摊到 300 多 px、卡片右边一片空 */
.trade-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, max-content);
  gap: 10px;
  align-items: stretch;
}
.trade-left { display: flex; flex-direction: column; gap: 8px; min-width: 0; }

/* 委托价 / 数量：边框落在整框上，− 与 + 顶到两端，标签缩到框内左上角 */
.trade-narrow .field {
  position: relative;
  display: grid;
  grid-template-columns: 44px minmax(0, 1fr) 44px;
  gap: 0;
  align-items: center;
  min-width: 0;
  min-height: 48px;
  padding: 13px 2px 3px;
  border: var(--border-thin);
  border-radius: var(--radius);
  background: var(--card);
}
.trade-narrow .field-lab {
  position: absolute;
  left: 9px;
  top: 3px;
  font-size: 10px;
  line-height: 1.2;
  color: var(--ink-3);
}
.step {
  border: 0;
  background: transparent;
  color: var(--ink);
  border-radius: 0;
  font-size: 22px;
  font-weight: 800;
  line-height: 1;
  padding: 6px 0;
  cursor: pointer;
  font-family: var(--font-body);
}
.step:active { background: var(--paper-deep); }
.trade-left.buy .step { color: var(--up); }
.trade-left.sell .step { color: var(--down); }
.trade-narrow .field-input {
  width: 100%;
  max-width: 100%;
  min-width: 0;
  box-sizing: border-box;
  border: 0;
  background: transparent;
  text-align: center;
  font-family: var(--font-num);
  font-size: var(--fs-xl);
  font-weight: 700;
  color: var(--ink);
  padding: 0;
  -moz-appearance: textfield;
}
.trade-narrow .field-input::-webkit-inner-spin-button,
.trade-narrow .field-input::-webkit-outer-spin-button { -webkit-appearance: none; margin: 0; }

/* 仓位快捷键 */
.trade-narrow .quick-row { display: grid; grid-template-columns: repeat(4, 1fr); gap: 6px; }
.trade-narrow .quick {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 7px 0;
  font-size: var(--fs-base);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.trade-narrow .quick:active { background: var(--paper-deep); }

/* 那块大按钮 */
.trade-narrow .trade-btn {
  width: 100%;
  justify-content: center;
  color: var(--on-brand);
  font-size: var(--fs-lg);
  font-weight: 800;
  padding: 12px 18px;
}
.trade-narrow .trade-btn.buy { background: var(--up); }
.trade-narrow .trade-btn.sell { background: var(--down); }
.trade-narrow .trade-btn:disabled { color: var(--ink); }

/* 右栏：涨跌停是描边小片（标签墨灰、数字才涂红绿），其余几行是 标签 + 数字 */
.trade-right {
  display: flex;
  flex-direction: column;
  gap: 7px;
  font-size: var(--fs-xs);
  line-height: 1.3;
  padding-top: 2px;
  min-width: 0;
  /* 余额大到七位数时也别把左栏挤没了，多出来的位数在行内换行 */
  max-width: 240px;
}
.lim { color: var(--ink-2); white-space: normal; }
.lim b { color: var(--ink); font-size: var(--fs-base); }
.trade-right .lim.up,
.trade-right .lim.down {
  /* 标签顶左、数字顶右：卡片被拉到整栏宽时中间不会空一片 */
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 4px 7px;
}
.trade-right .lim.up b { color: var(--up); }
.trade-right .lim.down b { color: var(--down); }
/* 没值时的「—」是缺数据，不是涨也不是跌 */
.trade-right .lim.up b.no-val,
.trade-right .lim.down b.no-val { color: var(--ink-3); }

.trade-narrow .reason {
  color: var(--orange);
  font-size: var(--fs-xs);
  font-weight: 700;
  line-height: 1.4;
  text-align: center;
}

.orders-mini { border-top: 1px dashed var(--dash); padding-top: 2px; }
.orders-toggle {
  width: 100%;
  border: 0;
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-body);
  font-size: 10px;
  font-weight: 700;
  text-align: left;
  cursor: pointer;
  padding: 1px 0;
}
.chev { float: right; }
.trade-narrow .order-list { margin-top: 2px; }
.trade-narrow .order-none { font-size: 10px; color: var(--ink-2); }
.trade-narrow .order-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--sp-2);
  padding: 3px 0;
  border-bottom: 1px solid var(--line);
  font-size: 10px;
}
.trade-narrow .order-item:last-child { border-bottom: 0; }
.trade-narrow .order-main,
.trade-narrow .order-sub { display: inline-flex; align-items: center; gap: 5px; min-width: 0; }
.trade-narrow .order-side { font-weight: 800; padding: 0 3px; border-radius: var(--radius-sm); color: var(--on-brand); }
.trade-narrow .order-side.buy { background: var(--up); }
.trade-narrow .order-side.sell { background: var(--down); }
.trade-narrow .order-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trade-narrow .order-overnight { border: var(--border-thin); border-radius: var(--radius-sm); padding: 0 2px; }
.trade-narrow .order-price { font-weight: 700; }
.trade-narrow .order-fill { color: var(--ink-2); }
.trade-narrow .order-cancel {
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-sm);
  padding: 0 5px;
  font-size: 10px;
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.trade-narrow .order-cancel:disabled { opacity: 0.5; cursor: not-allowed; }
</style>
