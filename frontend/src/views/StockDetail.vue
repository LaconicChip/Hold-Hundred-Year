<template>
  <div class="page">
    <!-- 页头：返回 + 名称/代码/板块 + 现价/涨跌额/涨跌幅 -->
    <header class="page-head card">
      <button class="back-btn" @click="goBack">
        <SvgIcon name="chevron-left" class="back-ic" />返回大盘
      </button>

      <div class="head-main">
        <div class="name-row">
          <span class="stock-name">{{ stock.name }}</span>
          <span v-if="row.st" class="sticker st-st st-inline">ST</span>
          <span v-if="row.halted" class="sticker st-halt st-inline">
            <SvgIcon name="door" class="st-ic" />停牌
          </span>
          <span class="stock-code num">{{ stock.code }}</span>
          <StickerTag type="plain" :text="stock.sector" />
        </div>
      </div>

      <div class="price-box" :class="priceCls(quote.changePct)">
        <SvgIcon
          :name="quote.changePct > 0 ? 'arrow-up' : quote.changePct < 0 ? 'arrow-down' : 'minus'"
          class="price-arrow"
        />
        <span class="cur-price num">
          <UiNumber v-if="quote.current" :value="quote.current" :digits="digits" />
          <template v-else>—</template>
        </span>
        <span class="cur-chg num">{{ fmtSigned(chgAmount) }}</span>
        <span class="cur-pct num">{{ fmtPct(quote.changePct) }}</span>
      </div>
    </header>

    <!-- 行情信息卡：开/昨收/高/低/涨停/跌停 + 连板/封板/停牌/ST -->
    <div class="card info-card">
      <div class="info-grid">
        <div class="kv-item"><span class="lab">今开</span><b class="num" :class="priceCls(infoOpen - dayPrevClose)">{{ fmtPrice(infoOpen, digits) }}</b></div>
        <div class="kv-item"><span class="lab">昨收</span><b class="num">{{ fmtPrice(dayPrevClose, digits) }}</b></div>
        <div class="kv-item"><span class="lab">最高</span><b class="num" :class="priceCls(infoHigh - dayPrevClose)">{{ fmtPrice(infoHigh, digits) }}</b></div>
        <div class="kv-item"><span class="lab">最低</span><b class="num" :class="priceCls(infoLow - dayPrevClose)">{{ fmtPrice(infoLow, digits) }}</b></div>
        <div class="kv-item"><span class="lab">涨停价</span><b class="num up">{{ limitUpPrice > 0 ? fmtPrice(limitUpPrice, digits) : '无涨跌停' }}</b></div>
        <div class="kv-item"><span class="lab">跌停价</span><b class="num down">{{ limitDownPrice > 0 ? fmtPrice(limitDownPrice, digits) : '无涨跌停' }}</b></div>
      </div>
      <div class="info-badges">
        <span v-if="row.limitUpStreak > 0" class="streak-badge">
          <SvgIcon v-for="n in Math.min(row.limitUpStreak, 5)" :key="n" name="flame" class="flame-ico" />
          <b class="num">{{ row.limitUpStreak }}</b>连板
        </span>
        <SealStamp v-if="row.sealed === 'UP'" text="封板" />
        <span v-else-if="row.sealed === 'DOWN'" class="limit-down">跌停封死</span>
        <span v-if="row.halted" class="sticker st-halt">停牌核查</span>
        <span v-if="row.st" class="sticker st-st">ST · 涨跌停 ±5%</span>
      </div>
    </div>

    <!-- 桌面两列：左图表与持仓，右粘性下单台；手机端下单台紧随图表 -->
    <div class="detail-grid">
      <div class="detail-main">
        <!-- 分时 / 日K / 股吧：股吧放在显眼的标签位，别再被买卖面板挤到首屏之外 -->
        <div ref="chartArea" class="chart-tabs">
          <div class="seg">
            <button :class="{ on: tab === 'intraday' }" @click="tab = 'intraday'">分时</button>
            <button :class="{ on: tab === 'kline' }" @click="switchToKline">日K</button>
            <button :class="{ on: tab === 'forum' }" @click="tab = 'forum'">
              股吧<span v-if="forumCount" class="tab-count">{{ forumCount }}</span>
            </button>
          </div>
        </div>

        <StockChart
          v-if="tab === 'intraday'"
          :points="stockPoints"
          :prev-close="dayPrevClose"
          :limit-up="limitUpPrice"
          :limit-down="limitDownPrice"
          :closed="isClosed"
          :danmu="forumPosts"
          :trades="todayTrades"
          :digits="digits"
        />
        <KlineChart v-else-if="tab === 'kline'" :kline="kline" :danmu="forumPosts" :trades="trades" :digits="digits" />
        <StockForum v-else :stock-id="stock.id" :stock-name="stock.name" />

        <!-- 成交点小条：弹幕飘过时可能盖住图上的 B/S，这里再给一份一眼能读的清单 -->
        <div v-if="tab !== 'forum' && visibleTradeMarks.length" class="trade-marks card">
          <span class="tm-title">成交点</span>
          <span v-for="t in visibleTradeMarks" :key="t.id" class="tm-item">
            <b class="tm-bs" :class="t.side === 'BUY' ? 'tm-b' : 'tm-s'">{{ t.side === 'BUY' ? 'B' : 'S' }}</b>
            <span class="num">{{ fmtPrice(t.price, digits) }}</span>
            <span class="tm-shares">×{{ t.shares }}</span>
          </span>
        </div>
        <!-- 我的持仓卡片 -->
        <div class="pos-card card">
          <div class="pos-head">
            <span class="pos-title">
              <SvgIcon name="wallet" class="pos-ic" />我的持仓
            </span>
            <span v-if="position" class="tag">持有 {{ position.shares }} 股</span>
          </div>

          <div v-if="!position" class="empty pos-empty">
            <SvgIcon name="bull" class="pos-mascot" />
            <span class="empty-title">尚未持有该股</span>
            <span class="empty-desc">在上面下个买单，就能在这儿看到浮盈浮亏</span>
          </div>

          <div v-else class="scroll-x">
            <table class="tbl pos-table">
              <thead>
                <tr>
                  <th>股数</th>
                  <th>可用</th>
                  <th>成本价</th>
                  <th>现价</th>
                  <th>市值</th>
                  <th>浮盈浮亏</th>
                  <th>盈亏率</th>
                </tr>
              </thead>
              <tbody>
                <tr>
                  <td class="num">{{ position.shares }}</td>
                  <td class="num">{{ position.availableShares }}</td>
                  <td class="num">{{ fmtPrice(position.costPrice, digits) }}</td>
                  <td class="num" :class="priceCls(position.current - position.costPrice)">
                    {{ fmtPrice(position.current, digits) }}
                  </td>
                  <td class="num">{{ position.marketValue.toFixed(2) }}</td>
                  <td class="num" :class="priceCls(position.profit)">{{ fmtMoney(position.profit) }}</td>
                  <td class="num" :class="priceCls(position.profit)">{{ fmtPct(position.profitPct) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <!-- 该股消息流：跟行情同栏，读完图就能看消息 -->
        <StockMsgList :stock-id="stock.id" />
      </div>

      <aside class="detail-side" :class="{ open: tradeOpen }">
        <!-- 抽屉顶部价格条：窄屏下抽屉占掉下半屏，玩家靠这条看实时价挂单 -->
        <div class="drawer-price">
          <span class="dp-name">{{ stock.name }}</span>
          <b class="dp-cur num" :class="priceCls(quote.changePct)">
            <UiNumber v-if="quote.current" :value="quote.current" :digits="digits" />
            <template v-else>—</template>
          </b>
          <span class="dp-pct num" :class="priceCls(quote.changePct)">{{ fmtPct(quote.changePct) }}</span>
          <button class="dp-close" @click="tradeOpen = false">收起</button>
        </div>
        <StockTradePanel
          :stock-id="stock.id"
          :price="quote.current"
          :change-pct="quote.changePct"
          :is-open="market.isOpen"
          :balance="balance"
          :holding-shares="position ? position.availableShares : 0"
          :holding-cost="position ? position.costPrice : 0"
          :holding-value="position ? position.marketValue : 0"
          :limit-up="limitUpPrice"
          :limit-down="limitDownPrice"
          :next-limit-up="nextLimitUpPrice"
          :next-limit-down="nextLimitDownPrice"
          @traded="onTraded"
        />
      </aside>
    </div>

    <!-- 窄屏交易入口（2026-12-05）：原先侧栏在窄屏下落到页面最底下，
         看行情时根本点不到交易。改成悬浮按钮 + 自下而上的抽屉，抽屉只占 72vh，
         顶上的 K 线/分时仍然看得见，边看价边挂单。 -->
    <button class="trade-fab" @click="openTrade">
      <SvgIcon name="banknote" class="fab-ic" />交易
    </button>
    <div v-if="tradeOpen" class="trade-mask" @click="tradeOpen = false" />

    <!-- 该股消息流卡片 -->

  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useQuotesStore } from '@/stores/quotes'
import { useMarketStore } from '@/stores/market'
import { useUserStore } from '@/stores/user'
import { useMessagesStore } from '@/stores/messages'
import { fetchStockList, fetchStockQuotes, fetchStockKline, fetchStockDanmu, fetchStockTrades } from '@/api/stocks'
import StockChart from '@/components/StockChart.vue'
import KlineChart from '@/components/KlineChart.vue'
import StockForum from '@/components/StockForum.vue'
import StockTradePanel from '@/components/StockTradePanel.vue'
import StockMsgList from '@/components/StockMsgList.vue'
import StickerTag from '@/components/StickerTag.vue'
import SealStamp from '@/components/SealStamp.vue'
import SvgIcon from '@/components/SvgIcon.vue'
import UiNumber from '@/components/ui/UiNumber.vue'
import { priceCls, fmtPct, fmtPrice, fmtMoney } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const quotes = useQuotesStore()
const market = useMarketStore()
const user = useUserStore()
const messages = useMessagesStore()

// 路由参数：stockId（1..24）
const stockId = computed(() => {
  const id = parseInt(route.params.id, 10)
  return isNaN(id) ? 0 : id
})
const stock = computed(
  () => quotes.defOf(stockId.value) || { id: 0, name: '未知', code: '', sector: '', basePrice: 0, etf: false }
)
// 价格位数：ETF 按 0.001 展示，股票两位
const digits = computed(() => (stock.value.etf ? 3 : 2))

// 实时行情：quotes store rows[stockId]（WS 快照 + REST 全量兜底）
const quote = computed(() => {
  const r = quotes.rows[stockId.value]
  if (r) return { current: r.current, changePct: r.changePct, prevCurrent: r.prevCurrent }
  return { current: stock.value.basePrice, changePct: 0, prevCurrent: stock.value.basePrice }
})

// REST 全量行情行（开高低/昨收/连板/停牌/ST/封板）：quoteList 中取当前股
const row = computed(() => {
  const found = quotes.quoteList.find((q) => q.stockId === stockId.value)
  return found || {
    open: null, high: null, low: null,
    prevClose: stock.value.basePrice, limitUpStreak: 0,
    halted: false, st: false, sealed: 'NONE'
  }
})

// 当日行情口径（开/昨收/高/低）：盘中与收盘态都由 /api/stocks 下发——后端在收盘态
// 已用落库日K bar 还原当日 OHLC 与昨收（结算会把 prev_close/OHL 重置为收盘价）
const dayPrevClose = computed(() => row.value.prevClose || stock.value.basePrice)
const infoOpen = computed(() => row.value.open)
const infoHigh = computed(() => row.value.high)
const infoLow = computed(() => row.value.low)

// 涨跌停价由后端按本局模式算好下发（标准 ±10% / 快速 ±20%，ST 取一半）。
// 前端不再自己乘系数：写死 1.10 曾让快速模式的虚线停在 10% 的位置。
const tradeOpen = ref(false)
const chartArea = ref(null)

/** 打开交易抽屉：顺手把图表滚到视口顶部——抽屉占下半屏，
 *  图必须在上面那半屏里，否则玩家又变成"看不到实时价格"。 */
function openTrade() {
  tradeOpen.value = true
  requestAnimationFrame(() => {
    chartArea.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  })
}
const limitUpPrice = computed(() => row.value.limitUp || 0)
const limitDownPrice = computed(() => row.value.limitDown || 0)
// 隔夜委托（收盘后挂单）用的预测明日涨跌停：今收 × ±幅度，今日的板到明天就失效了
const nextLimitUpPrice = computed(() => row.value.nextLimitUp || 0)
const nextLimitDownPrice = computed(() => row.value.nextLimitDown || 0)
// 涨跌额（现价 - 昨收，元）
const chgAmount = computed(() => quote.value.current - dayPrevClose.value)

// 收盘/结算/终局态：图上挂"已收盘"角标
const isClosed = computed(() =>
  ['CLOSED', 'SETTLING', 'BANKRUPT', 'FINISHED'].includes(market.marketState)
)

// 可用资金：取 user store 资产看板的 cash（与买卖面板同源）
const balance = computed(() => (user.assets ? user.assets.cash : 0))

// 持仓：复用 user store 的持仓列表（行情表高亮同一份，成交后统一刷新）
const position = computed(() => user.positions.find((p) => p.stockId === stockId.value) || null)
const forumPosts = computed(() => messages.forumPosts(stockId.value))
// 股吧标签上的条数只做“有动静”提示，真正的列表在 StockForum 里
const forumCount = computed(() => forumPosts.value.length)
function loadPosition() {
  return user.fetchPositions()
}

// 分时数据（固定 90 槽，一跳一拉：轮询间隔取本局模式的 tickMs）
const stockPoints = ref([])
// 本票成交标记：日K按 gameDay、分时按 tickIndex 画 B/S
const trades = ref([])
// 分时图只画今天的成交；日K图画全部历史成交
const todayTrades = computed(() => trades.value.filter((t) => t.gameDay === market.currentDay))
// 图上标记之外再列最近几笔，弹幕盖住时也能确认 B/S
const visibleTradeMarks = computed(() =>
  (tab.value === 'intraday' ? todayTrades.value : trades.value).slice(-8)
)
async function loadTrades() {
  try {
    trades.value = await fetchStockTrades(stockId.value)
  } catch {
    trades.value = []
  }
}
async function loadChartData() {
  try {
    stockPoints.value = await fetchStockQuotes(stockId.value)
  } catch {
    stockPoints.value = []
  }
}

// 日K数据：切到日K tab 时拉取（结算日落库的 OHLC 蜡烛）
const tab = ref('intraday')
const kline = ref([])
async function loadKline() {
  try {
    // 一次要满整局 + 开局前历史（标准 72+20、快速 36+20），服务端按档案夹逼；
    // 这里给足上限，别写死刚好够的数——前史根数一改就悄悄截断最老那几根
    kline.value = await fetchStockKline(stockId.value, 200)
  } catch {
    kline.value = []
  }
}
function switchToKline() {
  tab.value = 'kline'
  loadKline()
}

function onTraded() {
  // 成交后刷新持仓、资产与 B/S 标记
  user.fetchPositions()
  user.fetchAssets().catch(() => {})
  loadTrades()
}

function goBack() {
  if (window.history.length > 1) router.back()
  else router.push('/market')
}

// 红涨绿跌：涨红 / 跌绿 / 平墨色
function fmtSigned(v) {
  const n = +v
  if (!n) return Number(0).toFixed(digits.value)
  return (n > 0 ? '+' : '') + Number(n || 0).toFixed(digits.value)
}

// 进入页面：向服务端要"这只票的历史消息"（带 stockId 过滤）。
// 之前是拉全局最新 100 条再在前端挑，一天产 3~6 条消息，十几天前的个股新闻就再也翻不到了。
async function loadMessages() {
  try {
    // includeSector：本票专属 + 本票所属板块的新闻一起要（板块级消息没有 stockId）
    await messages.fetchMessages({ stockId: stockId.value, includeSector: true, size: 60 })
  } catch {
    // 消息接口失败不阻塞个股详情
  }
}

// 股吧历史：这只票最近在聊什么（弹幕只在盘中实时推，一次性拉一段回来，页面才有内容）
async function loadForum() {
  try {
    const posts = await fetchStockDanmu(stockId.value, 80)
    messages.setDanmuHistory(stockId.value, posts)
  } catch {
    // 股吧拉不到不阻塞个股详情（标签页会显示"还没人聊这只票"）
  }
}

// 市场状态轮询（2 秒一次：午休↔下午盘切换时交易面板与倒计时随动）
let statePoll = null
// 分时轮询：一跳一拉，间隔与引擎跳速对齐（收盘态拉到完整 90 点，开销可忽略）
let intradayPoll = null

onMounted(async () => {
  // 全量行情兜底：收盘/WS 未推时展示最新落库价而非基准价（与 Market.vue 同款），
  // 顺带补齐静态档案——直接刷新进本页时 store 里可能一条都没有
  try {
    quotes.applyStockList(await fetchStockList())
  } catch {
    // 行情接口失败时保留基准价初始化
  }
  // 刷新市场状态：交易面板的可交易判定依赖 market.isOpen，缺省会导致盘中误显"休市中"
  market.fetchState().catch(() => {})
  statePoll = setInterval(() => {
    market.fetchState().catch(() => {})
    // 封板/停牌/连板/ST 只在 REST 全量行情里（WS 快照不下发），2 秒随状态一起校正
    fetchStockList()
      .then((list) => quotes.applyStockList(list))
      .catch(() => {})
  }, 2000)
  await loadChartData()
  await loadTrades()
  intradayPoll = setInterval(() => {
    loadChartData()
  }, market.tickMs)
  await loadPosition()
  await user.fetchAssets().catch(() => {})
  await loadMessages()
  await loadForum()
})

onUnmounted(() => {
  if (statePoll) clearInterval(statePoll)
  if (intradayPoll) clearInterval(intradayPoll)
})

// 路由切换股票时重新加载数据
watch(stockId, async () => {
  stockPoints.value = []
  kline.value = []
  trades.value = []
  await loadChartData()
  await loadTrades()
  await loadPosition()
  await loadMessages()
  await loadForum()
})
</script>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
}

/* 图表与下单台：桌面右栏粘性，手机端单列且下单台紧随图表 */
.detail-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 360px;
  gap: var(--sp-4);
  align-items: start;
}
.detail-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
}
.detail-side {
  position: sticky;
  top: var(--sp-6);
  min-width: 0;
}
@media (max-width: 1100px) {
  .detail-grid { grid-template-columns: minmax(0, 1fr); }
  .detail-side { position: static; }
}

/* ---------- 窄屏交易抽屉 ---------- */
.trade-fab {
  display: none;
  position: fixed;
  left: 50%;
  bottom: calc(64px + env(safe-area-inset-bottom, 0px));
  transform: translateX(-50%);
  z-index: 880;
  align-items: center;
  gap: 6px;
  border: var(--border);
  border-radius: var(--radius-pill);
  background: var(--brand);
  color: var(--on-brand);
  font-family: var(--font-body);
  font-size: var(--fs-md);
  font-weight: 800;
  padding: 10px 26px;
  box-shadow: var(--shadow);
  cursor: pointer;
}
.fab-ic { width: 1.1em; height: 1.1em; }
/* 抽屉顶部价格条 */
.drawer-price {
  display: none;
  align-items: baseline;
  gap: var(--sp-2);
  padding-bottom: var(--sp-2);
  margin-bottom: var(--sp-2);
  border-bottom: var(--border-thin);
}
.dp-name {
  font-family: var(--font-fun);
  font-size: var(--fs-base);
  font-weight: 800;
}
.dp-cur { font-size: var(--fs-xl); }
.dp-pct { font-size: var(--fs-sm); font-weight: 700; }
.dp-close {
  margin-left: auto;
  border: var(--border-thin);
  background: var(--card);
  color: var(--ink-2);
  border-radius: var(--radius-pill);
  padding: 2px 12px;
  font-size: var(--fs-xs);
  font-weight: 700;
  cursor: pointer;
  font-family: var(--font-body);
}
.trade-mask {
  position: fixed;
  inset: 0;
  z-index: 890;
  background: rgba(43, 38, 32, 0.35);
}
@media (max-width: 1100px) {
  /* 侧栏变抽屉：只动 transform（合成器线程），不触发重排 */
  .detail-side {
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    top: auto;
    z-index: 900;
    max-height: 46vh;
    overflow-y: auto;
    background: var(--paper);
    border-top: var(--border);
    border-radius: var(--radius) var(--radius) 0 0;
    padding: var(--sp-3);
    transform: translateY(105%);
    transition: transform var(--dur-4) var(--ease-out);
  }
  .detail-side.open { transform: translateY(0); }
  .trade-fab { display: inline-flex; }
  .drawer-price { display: flex; }
}
@media (prefers-reduced-motion: reduce) {
  .detail-side { transition: none; }
}

/* ---------- 页头 ---------- */
.page-head {
  display: flex;
  align-items: center;
  gap: var(--sp-4);
  padding: var(--sp-3) var(--sp-4);
  margin-bottom: 0;
}
.back-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  font-family: var(--font-fun);
  font-size: var(--fs-md);
  border: var(--border);
  background: var(--card);
  border-radius: var(--radius-pill);
  padding: 6px var(--sp-4);
  box-shadow: var(--shadow-sm);
  cursor: pointer;
  white-space: nowrap;
  transition: 0.08s;
}
.back-btn:hover { transform: translate(-1px, -1px); box-shadow: var(--shadow); background: var(--hover); }
.back-btn:active { transform: translate(2px, 2px); box-shadow: var(--shadow-press); }
.back-ic { width: 15px; height: 15px; }

.head-main { flex: 1; min-width: 0; }
.name-row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.stock-name {
  font-family: var(--font-fun);
  font-size: var(--fs-3xl);
  line-height: 1.1;
}
.stock-code {
  color: var(--ink-2);
  font-size: var(--fs-md);
}
/* 名称行内贴纸：不旋转，避免破坏基线 */
.st-inline { transform: none; box-shadow: none; }
.st-ic { width: 12px; height: 12px; }

/* 现价块：涨红跌绿整体着色，含涨跌额 */
.price-box {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
  flex: none;
  padding: var(--sp-1) var(--sp-3);
  border: var(--border);
  border-radius: var(--radius-md);
  background: var(--paper-warm);
  box-shadow: var(--shadow-sm);
}
.price-arrow { width: 1em; height: 1em; align-self: center; }
.cur-price { font-size: var(--fs-2xl); }
.cur-chg { font-size: var(--fs-lg); }
.cur-pct { font-size: var(--fs-lg); }

/* ---------- 行情信息卡 ---------- */
.info-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-4);
  flex-wrap: wrap;
  padding: var(--sp-3) var(--sp-4);
}
.info-grid {
  display: grid;
  grid-template-columns: repeat(6, auto);
  gap: var(--sp-2) var(--sp-5);
}
.kv-item { display: flex; flex-direction: column; gap: 0; }
.kv-item .lab { font-size: var(--fs-xs); color: var(--ink-2); }
.kv-item b { font-size: var(--fs-md); font-weight: 700; }
.info-badges {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.streak-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-family: var(--font-fun);
  font-size: var(--fs-base);
  color: var(--orange);
}

/* ---------- 图表 tab ---------- */
.chart-tabs { display: flex; }
.chart-tabs .seg { box-shadow: var(--shadow-sm); }
.tab-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  margin-left: 4px;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--brand);
  color: var(--on-brand);
  font-size: var(--fs-xs);
  line-height: 1;
}

/* ---------- 持仓 ---------- */
.pos-card { padding: var(--sp-3) var(--sp-4); }
.pos-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-2);
}
.pos-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-family: var(--font-body);
  font-size: var(--fs-lg);
  font-weight: 800;
}
.pos-ic { width: 1em; height: 1em; color: var(--brand); }
.pos-empty { padding: var(--sp-6) var(--sp-4); }
.pos-mascot { width: 44px; height: 44px; opacity: 0.8; }

.trade-marks {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
}
.tm-title {
  font-family: var(--font-fun);
  color: var(--ink-2);
}
.tm-item { display: inline-flex; align-items: center; gap: 3px; }
.tm-bs {
  width: 14px;
  height: 14px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1.2px solid var(--ink);
  color: var(--on-brand);
  font-size: 9px;
  opacity: 0.8;
}
.tm-b { background: var(--up); }
.tm-s { background: var(--down); }
.tm-shares { color: var(--ink-2); font-size: var(--fs-xs); }

@media (max-width: 760px) {
  .page-head { flex-wrap: wrap; }
  .stock-name { font-size: var(--fs-2xl); }
  .price-box { width: 100%; justify-content: flex-start; }
  .info-grid { grid-template-columns: repeat(3, auto); }
}
</style>
