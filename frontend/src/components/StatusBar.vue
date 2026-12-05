<template>
  <!-- 营业厅看板：左边「今天第几天」+ 中间「百年指数」+ 右边「阶段/倒计时/操作」 -->
  <div class="statusbar">
    <!-- 左：交易日 / 纪元 / 段位 -->
    <div class="sb-left">
      <div class="day-block">
        <span class="lab">交易日</span>
        <b class="day-num num">{{ market.currentDay || 0 }}</b>
        <span class="day-sub">第 {{ market.year || 0 }} 年 · 年内第 {{ market.dayInYear || 0 }} 天</span>
      </div>
      <span class="era-flag" :class="eraCls">
        <SvgIcon :name="eraIcon" class="era-ic" />
        {{ market.eraName || '平稳年代' }}
      </span>
      <TierBadge :tier="tier" />
    </div>

    <!-- 中：百年指数（看板主数据） -->
    <div class="sb-index" :class="indexChgCls">
      <span class="lab">
        <SvgIcon name="chart" class="lab-ic" />
        百年指数
      </span>
      <span class="val num">
        <UiNumber v-if="indexNum" :value="indexNum" :digits="2" />
        <template v-else>—</template>
      </span>
      <span class="sub-val num">
        <template v-if="indexChg !== 0">{{ indexChgText }}</template>
        <template v-else>平盘</template>
      </span>
    </div>

    <!-- 右：阶段 + 倒计时 + 操作 -->
    <div class="sb-right">
      <div class="phase-block">
        <span class="phase-tag" :class="market.paused ? 'is-paused' : market.isOpen ? 'is-open' : ''">
          <span class="dot" :class="market.isOpen && !market.paused ? 'r' : ''"></span>
          {{ market.paused ? '行情已暂停' : phaseLabel }}
        </span>
        <span v-if="market.isOpen" class="countdown num" :class="{ 'is-paused': market.paused }">
          <SvgIcon name="clock" class="cd-ic" />{{ market.paused ? '已暂停 · ' : '' }}{{ countdownText }}
        </span>
        <span v-else-if="market.marketState === 'LUNCH_BREAK'" class="phase-note">午休中 · 不可交易</span>
      </div>

      <div class="ops">
        <!-- 开局前选模式：注册不绑模式，每一局自己挑 -->
        <ModePicker v-if="showModePicker" v-model="pickedMode" compact />
        <!-- 正常收盘不会自动跳晚报，这里给一个显眼的入口，避免玩家错过当日结算 -->
        <button v-if="showSummary" class="btn btn-sm" @click="onSummary">
          <SvgIcon name="newspaper" />
          看今日晚报
        </button>
        <button
          v-if="showStart"
          class="btn btn-primary btn-action"
          :disabled="market.loading"
          @click="onStart"
        >
          <SvgIcon name="play" />
          {{ startText }}
        </button>

        <button
          v-if="showSkip"
          class="btn btn-sm skip-btn"
          :disabled="market.loading"
          title="直接跳到今日收盘，不逐跳看盘"
          @click="onSkip"
        >
          <SvgIcon name="skip" />
          {{ skipText }}
        </button>

        <button
          v-if="market.isEnded"
          class="btn btn-primary btn-action"
          @click="onViewResult"
        >
          <SvgIcon name="cert" />
          查看终局结算
        </button>

        <!-- 铃铛：未读数角标 -->
        <span class="bell-wrap" title="消息中心" @click="onBell">
          <SvgIcon name="bell" class="bell-ic" />
          <span v-if="unread > 0" class="cnt">{{ unread > 99 ? '99+' : unread }}</span>
        </span>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, watch, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { useMarketStore } from '@/stores/market'

import { useQuotesStore } from '@/stores/quotes'
import { useMessagesStore } from '@/stores/messages'
import { useUserStore } from '@/stores/user'
import SvgIcon from './SvgIcon.vue'
import TierBadge from './TierBadge.vue'
import ModePicker from './ModePicker.vue'
import UiNumber from './ui/UiNumber.vue'

const emit = defineEmits(['skipped'])
const router = useRouter()
const market = useMarketStore()
const quotes = useQuotesStore()
const messages = useMessagesStore()
const user = useUserStore()

// 阶段中文映射
const PHASE_MAP = {
  NOT_STARTED: '未开盘',
  MORNING_OPEN: '上午盘',
  LUNCH_BREAK: '午休',
  AFTERNOON_OPEN: '下午盘',
  SETTLING: '结算中',
  CLOSED: '已收盘',
  BANKRUPT: '爆仓',
  FINISHED: '已通关'
}
const phaseLabel = computed(() => PHASE_MAP[market.marketState] || market.marketState)

// 纪元旗标：market.eraTone getter -> bull/bear/shock
const ERA_TONE = {
  bull: { cls: 'era-bull', icon: 'bull' },
  bear: { cls: 'era-bear', icon: 'bear' },
  shock: { cls: 'era-shock', icon: 'alert' }
}
const eraCls = computed(() => (ERA_TONE[market.eraTone] || ERA_TONE.shock).cls)
const eraIcon = computed(() => (ERA_TONE[market.eraTone] || ERA_TONE.shock).icon)

const tier = computed(() => market.tier || 'RETAIL')

// 指数展示：点位优先取 WS 实时值，收盘/未推时回退 REST 状态值；
// 当日涨跌幅 = 实时点位 / 昨收基准（market.prevIndex，来自前日快照），
// 无实时值时用 market.indexDayPct 兜底
const indexText = computed(() => {
  const v = quotes.indexValue || market.indexValue
  return v ? v.toFixed(2) : '—'
})
// 数字滚动（2026-12-05，spec 附录 A.7）：指数点位交给 UiNumber 滚，
// 没有点位时（未开盘）仍显示破折号，不滚一个假的 0。
const indexNum = computed(() => quotes.indexValue || market.indexValue || 0)
const indexChg = computed(() => {
  const live = quotes.indexValue
  if (live && market.prevIndex) return +(((live - market.prevIndex) / market.prevIndex) * 100).toFixed(2)
  return market.indexDayPct || 0
})
const indexChgCls = computed(() => (indexChg.value > 0 ? 'up' : indexChg.value < 0 ? 'down' : 'flat'))
const indexChgText = computed(() => {
  const v = indexChg.value
  if (!v) return ''
  return (v > 0 ? '+' : '') + v.toFixed(2) + '%'
})

// 未读角标
const unread = computed(() => messages.unreadCount)

// 开始按钮（未开盘 / 已收盘）
const showStart = computed(() => market.marketState === 'NOT_STARTED' || market.marketState === 'CLOSED')
// 收盘后当日晚报已生成，但正常结算不会自动跳转；给一个比"开始下一交易日"更靠前的入口
const showSummary = computed(() => market.marketState === 'CLOSED')
// 跳过只对"今天还没收盘"的日子开放。收盘后再给一个"跳过下一交易日"，等于把玩家从没看过的
// 一整天凭空过掉（25 号收盘 → 直接 26 号已收盘 → 27 号开始），这一天毫无参与感。
// 要连续快进：先"开始下一交易日"，再在盘中"跳过当日"——每一天都被明确地跳过一次。
const DURING_DAY = ['MORNING_OPEN', 'LUNCH_BREAK', 'AFTERNOON_OPEN']
const showSkip = computed(() => !market.isEnded && DURING_DAY.includes(market.marketState))
const startText = computed(() =>
  market.marketState === 'NOT_STARTED' ? '开始第 1 天' : '开始下一交易日'
)
// 模式选择器只在"还没开局"时出现（第 1 天 NOT_STARTED）；开局后本局模式就定了
const pickedMode = ref(market.mode || 'STANDARD')
const showModePicker = computed(() => market.marketState === 'NOT_STARTED')
watch(() => market.mode, (m) => { if (m) pickedMode.value = m })

// 跳过按钮只在盘中/午休出现，文案恒为"跳过当日"
const skipText = computed(() => '跳过当日')

// ---- 倒计时 ----
// 用"截止时间戳"而不是本地每秒 -1：快速模式每跳 0.5 秒，倒计时本来就是小数，
// 靠 -1 递减会跨过 0 变成 -0.5，显示成负时间；这里每次刷新对齐到目标时刻，
// 之后按真实流逝时间反推，永远不会为负。
const deadline = ref(0)
// 必须有一个"会自己动"的响应式时钟：computed 里直接写 Date.now() 不是响应式的，
// 那样倒计时算一次就冻住，只有切页重新挂载才更新（就是刚踩的那个坑）。
const nowTick = ref(Date.now())
let timer = null
function fmt(s) {
  const whole = Math.max(0, Math.floor(s))
  const m = Math.floor(whole / 60)
  const sec = whole % 60
  return String(m).padStart(2, '0') + ':' + String(sec).padStart(2, '0')
}
const remaining = computed(() => Math.max(0, (deadline.value - nowTick.value) / 1000))

// 暂停时把倒计时冻在暂停那一刻（2026-10-25）：以前服务端停了、这个本地时钟照走，
// 玩家盯着"还剩 00:32"一直掉，自然会觉得"行情根本没暂停"。
const frozenRemaining = ref(0)
const displayRemaining = computed(() => (market.paused ? frozenRemaining.value : remaining.value))
const countdownText = computed(() => fmt(displayRemaining.value))

function snapshotPausedRemaining() {
  if (market.paused) frozenRemaining.value = remaining.value
}

function recalibrate() {
  if (market.isOpen) {
    deadline.value = Date.now() + (market.countdownTicks || 0) * market.tickSeconds * 1000
    snapshotPausedRemaining()
  }
}
watch(() => market.countdownTicks, recalibrate)
watch(() => market.isOpen, recalibrate)
// 暂停/恢复切换：暂停即冻结剩余时间，恢复即按服务端倒计时重新对齐
watch(
  () => market.paused,
  (p) => {
    if (p) snapshotPausedRemaining()
    else recalibrate()
  },
  { immediate: true }
)

onMounted(() => {
  recalibrate()
  timer = setInterval(() => {
    // 只做两件事：推一下时钟让倒计时自己走，以及收盘后归零。
    // 真实校准来自状态轮询/WS 带回的 countdownTicks（watch 里 recalibrate）。
    nowTick.value = Date.now()
    if (!market.isOpen) deadline.value = 0
  }, 250)
})
onUnmounted(() => {
  if (timer) clearInterval(timer)
})

// ---- 操作 ----
async function onStart() {
  if (market.loading) return
  try {
    // 选的模式与本局不同：同档重开已经下线，换模式只能新建一份存档（这一份还没开盘、零数据）。
    // 旧存档不会被覆盖、也不会被自动删掉——它留在存档架上，玩家想清掉自己删。
    if (pickedMode.value && pickedMode.value !== market.mode) {
      const tip = '换模式要新建一份存档（这一份还没开盘、零成交）。'
        + '旧存档会原样留在存档架上，不会被覆盖。'
      try {
        await ElMessageBox.confirm(tip, '按新模式开一局？', {
          type: 'info',
          confirmButtonText: '新建并开始',
          cancelButtonText: '再想想'
        })
      } catch {
        return // 用户取消：模式选择器还在，可以改回去
      }
      await user.createNewSave(pickedMode.value)
      await market.fetchState()
    }
    await market.start()
  } catch (e) {
    ElMessage.error({ message: e?.message || '开始失败', grouping: true })
  }
}

async function onSkip() {
  if (market.loading) return
  try {
    await ElMessageBox.confirm('快进后直接收盘结算，期间无法交易，确定跳过？', '跳过确认', {
      type: 'warning',
      confirmButtonText: '确定跳过',
      cancelButtonText: '再想想'
    })
  } catch {
    return // 用户取消
  }
  try {
    const summary = await market.skip() // DailySummaryDTO
    emit('skipped', summary) // 由 Market.vue 跳转收盘晚报页
  } catch (e) {
    ElMessage.error({ message: e?.message || '跳过失败', grouping: true })
  }
}

function onSummary() {
  router.push('/summary')
}

function onBell() {
  router.push('/messages')
}

function onViewResult() {
  router.push('/result')
}
</script>

<style scoped>
.statusbar {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: end;
  gap: var(--sp-2) var(--sp-5);
  padding: var(--sp-3) 0 var(--sp-2);
  background: transparent;
  border: 0;
  border-top: 2px solid var(--ink);
  border-bottom: 1px solid var(--line);
  border-radius: 0;
}

/* ---------- 左：交易日 ---------- */
.sb-left {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.day-block {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 0 var(--sp-3) 0 0;
  border: 0;
  border-right: 1px solid var(--line);
  background: transparent;
}
.day-block .lab {
  font-size: 11px;
  letter-spacing: 0.5px;
  color: var(--ink-2);
}
.day-num {
  font-family: var(--font-fun);
  font-size: 30px;
  line-height: 1;
  color: var(--brand);
}
.day-sub {
  font-size: 11px;
  color: var(--ink-2);
  white-space: nowrap;
}
.sb-left :deep(.tier .badge) {
  border-width: 1px;
  box-shadow: none;
  padding: 3px 10px;
  font-size: var(--fs-sm);
}

/* ---------- 中：百年指数 ---------- */
.sb-index {
  justify-self: end;
  min-width: 180px;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  text-align: right;
}
.sb-index .lab {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  letter-spacing: 1px;
  color: var(--ink-2);
}
.lab-ic { width: 1em; height: 1em; }
.sb-index .val {
  font-family: var(--font-body);
  font-weight: 800;
  font-size: 34px;
  line-height: 1.1;
  letter-spacing: -0.5px;
}
.sb-index.up .val { color: var(--up); }
.sb-index.down .val { color: var(--down); }
/* 平盘不是"禁用"：主指数仍用墨色，只有涨跌幅用弱化灰 */
.sb-index.flat .val { color: var(--ink); }
.sb-index.up .sub-val { color: var(--up); }
.sb-index.down .sub-val { color: var(--down); }
.sb-index .sub-val {
  font-size: var(--fs-sm);
  color: var(--ink-3);
}

/* ---------- 右：阶段 + 操作 ---------- */
.sb-right {
  grid-column: 1 / -1;
  display: flex;
  align-items: center;
  gap: var(--sp-4);
  justify-content: space-between;
  flex-wrap: wrap;
  padding-top: var(--sp-2);
  border-top: 1px dashed var(--line);
}
.phase-block {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}
.phase-tag {
  display: inline-flex;
  align-items: center;
  font-family: var(--font-body);
  font-weight: 700;
  font-size: var(--fs-sm);
  color: var(--ink-2);
  white-space: nowrap;
}
.phase-tag.is-open { color: var(--up); }
/* 暂停态：只用一个暖色标签把"世界冻住了"说清楚，倒计时随之冻结 */
.phase-tag.is-paused { color: var(--brand); }
.countdown.is-paused { color: var(--brand); }
.countdown {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-lg);
  color: var(--ink);
}
.cd-ic { width: 1em; height: 1em; color: var(--ink-2); }
.phase-note { font-size: var(--fs-xs); color: var(--ink-3); }

.ops {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-2);
}
/* 跳过是次级操作，但必须一眼看得见：纸底 + 墨线描边，不抢主按钮的红色 */
.skip-btn {
  background: var(--paper-warm);
  border-color: var(--ink-2);
  color: var(--ink);
}
.skip-btn:hover {
  background: var(--hover);
  border-color: var(--ink);
}
.bell-wrap {
  cursor: pointer;
  margin-left: var(--sp-1);
}
.bell-ic { width: 22px; height: 22px; }

@media (max-width: 1100px) {
  .sb-index { min-width: 0; }
  .sb-index .val { font-size: 30px; }
}

@media (max-width: 700px) {
  .statusbar {
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 8px 12px;
    padding: 8px 0;
  }
  .sb-left { gap: var(--sp-2); }
  .sb-index { justify-self: end; align-items: flex-end; text-align: right; min-width: 0; }
  .sb-index .val { font-size: 28px; }
  .sb-left :deep(.tier) { display: none; }
  .day-block { border-right: 0; padding-right: 0; }
  .day-num { font-size: 26px; }
  .day-sub { font-size: 10px; }
  .sb-right { gap: var(--sp-2); }
  .phase-block { align-items: flex-start; }
  .ops { flex-wrap: wrap; justify-content: flex-end; gap: 6px; padding-right: 0; }
  .ops .btn-action { flex: 1 1 100%; justify-content: center; }
}
</style>
