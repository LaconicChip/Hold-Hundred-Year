<template>
  <section class="card leverage-card">
    <div class="sec-head leverage-head">
      <div class="lever-tabs">
        <button class="lever-tab" :class="{ on: leverageTab === 'loan' }" @click="leverageTab = 'loan'">
          <SvgIcon name="banknote" class="title-ic-sm" />融资
        </button>
        <button class="lever-tab" :class="{ on: leverageTab === 'shark' }" @click="leverageTab = 'shark'">
          <SvgIcon name="alert" class="title-ic-sm shark-ic" />高利贷
          <span class="tag shark-flag">高风险</span>
        </button>
      </div>
      <span class="stat stat-inline">
        <span class="lab">{{ leverageTab === 'loan' ? '可用融资额度' : '还能借' }}</span>
        <span class="val">{{ fmtMoney(leverageTab === 'loan' ? loanBorrowable : sharkRoom) }}</span>
      </span>
    </div>

    <template v-if="leverageTab === 'loan'">
      <p class="loan-note muted-2">
        融资额度按净资产 1 倍单独计算；高利贷余额不会直接占用它（利息与亏损仍会通过净资产影响额度）。
      </p>
      <dl v-if="loanInfo" class="kv loan-extra">
        <dt>借款余额</dt>
        <dd>{{ fmtMoney(loanInfo.debt) }}</dd>
        <dt>账户余额</dt>
        <dd>{{ fmtMoney(loanInfo.balance) }}</dd>
      </dl>
      <p v-else class="loan-note muted-2">
        点下面的比例就能把金额填好，也能自己改；能不能借以服务端算出的额度为准。
      </p>

      <div class="loan-form">
        <el-input-number v-model="loanAmount" :min="0" :step="1000" :controls="true" class="loan-input" />
        <button class="btn btn-primary" :disabled="loanLoading" @click="doBorrow">
          <SvgIcon name="banknote" class="btn-ic" />借款
        </button>
        <button class="btn" :disabled="loanLoading" @click="doRepay">
          <SvgIcon name="check" class="btn-ic" />还款
        </button>
      </div>
      <div class="quick-row">
        <span class="quick-lab muted-2">借可借额度的</span>
        <button class="quick" :disabled="loanLoading" @click="setLoanPart(0.25)">1/4</button>
        <button class="quick" :disabled="loanLoading" @click="setLoanPart(1 / 3)">1/3</button>
        <button class="quick" :disabled="loanLoading" @click="setLoanPart(0.5)">1/2</button>
        <button class="quick" :disabled="loanLoading" @click="setLoanPart(1)">全部</button>
        <span class="quick-lab muted-2">还负债的</span>
        <button class="quick" :disabled="loanLoading" @click="setLoanPayPart(0.5)">一半</button>
        <button class="quick" :disabled="loanLoading" @click="setLoanPayPart(1)">还清</button>
      </div>
      <div v-if="loanErr" class="loan-err">{{ loanErr }}</div>
    </template>

    <template v-else>
      <ul class="shark-warn">
        <li v-for="line in shark.warnings || []" :key="line">{{ line }}</li>
      </ul>

      <dl class="kv shark-kv">
        <dt>未清余额</dt>
        <dd>{{ fmtMoney(shark.balance || 0) }}</dd>
        <dt>今日利息</dt>
        <dd class="up">{{ fmtMoney(shark.todayInterest || 0) }}</dd>
        <dt>今天按几倍利息</dt>
        <dd>{{ annualText }}</dd>
        <dt>最早到期</dt>
        <dd :class="dueClass">{{ dueText }}</dd>
      </dl>

      <div class="loan-form">
        <el-input-number v-model="sharkAmount" :min="0" :step="1000" :controls="true" class="loan-input" />
        <button class="btn btn-warn" :disabled="sharkLoading" @click="doSharkBorrow">
          <SvgIcon name="alert" class="btn-ic" />借高利贷
        </button>
        <button class="btn" :disabled="sharkLoading" @click="doSharkRepay">
          <SvgIcon name="check" class="btn-ic" />还款
        </button>
      </div>
      <div class="quick-row">
        <span class="quick-lab muted-2">借可借额度的</span>
        <button class="quick" :disabled="sharkLoading" @click="setSharkPart(0.25)">1/4</button>
        <button class="quick" :disabled="sharkLoading" @click="setSharkPart(1 / 3)">1/3</button>
        <button class="quick" :disabled="sharkLoading" @click="setSharkPart(0.5)">1/2</button>
        <button class="quick" :disabled="sharkLoading" @click="setSharkPart(1)">全部</button>
        <span class="quick-lab muted-2">还余额的</span>
        <button class="quick" :disabled="sharkLoading" @click="setSharkPayPart(0.5)">一半</button>
        <button class="quick" :disabled="sharkLoading" @click="setSharkPayPart(1)">还清</button>
      </div>
      <div v-if="sharkErr" class="loan-err">{{ sharkErr }}</div>

      <div v-if="shark.tranches && shark.tranches.length" class="scroll-x shark-ledger">
        <table class="tbl">
          <thead>
            <tr>
              <th>本金</th>
              <th>未清</th>
              <th>起算</th>
              <th>到期</th>
              <th>状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in shark.tranches" :key="row.id">
              <td class="num">{{ fmtMoney(row.principal) }}</td>
              <td class="num up">{{ fmtMoney(row.balance) }}</td>
              <td class="num">第 {{ row.startDay }} 天</td>
              <td class="num">第 {{ row.dueDay }} 天</td>
              <td><span class="tag" :class="trancheCls(row.status)">{{ trancheLabel(row.status) }}</span></td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElInputNumber } from 'element-plus/es/components/input-number/index.mjs'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import 'element-plus/es/components/input-number/style/css'
import SvgIcon from '@/components/SvgIcon.vue'
import { borrow, repay, fetchShark, sharkBorrow, sharkRepay } from '@/api/loan'
import { useMarketStore } from '@/stores/market'
import { fmtMoney } from '@/utils/format'

const props = defineProps({
  assets: { type: Object, default: null }
})
const emit = defineEmits(['changed'])

const market = useMarketStore()

// 杠杆面板：融资与高利贷共用一个 Tab 容器
const leverageTab = ref('loan')

// 融资面板
const loanInfo = ref(null)
const loanAmount = ref(1000)
const loanLoading = ref(false)
const loanErr = ref('')

// 高利贷面板（spec §6.6）：视图对象始终是对象，模板里不必到处判空
const shark = ref({})
const sharkAmount = ref(1000)
const sharkLoading = ref(false)
const sharkErr = ref('')

// 可用融资额度：服务端下发优先，前端不再自己估
const loanBorrowable = computed(() => {
  if (props.assets && props.assets.borrowable != null) return props.assets.borrowable
  if (loanInfo.value) return loanInfo.value.borrowable
  if (props.assets) return Math.max(props.assets.netAsset - props.assets.debt, 0)
  return 0
})

const sharkRoom = computed(() => Number(shark.value?.borrowable || 0))

function pctText(v) {
  return ((Number(v) || 0) * 100).toFixed(1) + '%'
}

const annualText = computed(() => {
  const s = shark.value || {}
  if (!Number(s.balance || 0)) return pctText(s.baseAnnual) + '（还没借）'
  return (
    pctText(s.annualRate) +
    '（起始 ' + pctText(s.baseAnnual) + '，每 ' + s.stepDays + ' 天 +' + pctText(s.stepAnnual) +
    '，封顶 ' + pctText(s.maxAnnual) + '）'
  )
})

const dueText = computed(() => {
  const s = shark.value || {}
  if (!s.dueDay) return '—'
  const left = Number(s.daysToDue || 0)
  if (left > 0) return '第 ' + s.dueDay + ' 天（还剩 ' + left + ' 天）'
  if (left === 0) return '第 ' + s.dueDay + ' 天（今天到期）'
  return '第 ' + s.dueDay + ' 天（已逾期 ' + -left + ' 天）'
})

const dueClass = computed(() => {
  const s = shark.value || {}
  if (!s.dueDay) return ''
  return Number(s.daysToDue || 0) <= 2 ? 'up' : ''
})

const TRANCHE_LABEL = { OPEN: '在借', OVERDUE: '逾期', REPAID: '已结清' }
const TRANCHE_CLS = { OPEN: 'loan-borrow', OVERDUE: 'loan-shark', REPAID: 'tag-flat' }

function trancheLabel(s) {
  return TRANCHE_LABEL[s] || s
}

function trancheCls(s) {
  return TRANCHE_CLS[s] || 'tag-flat'
}

// ---- 融资动作 ----
async function doBorrow() {
  if (loanLoading.value || !loanAmount.value) return
  loanLoading.value = true
  loanErr.value = ''
  try {
    loanInfo.value = await borrow(loanAmount.value)
    emit('changed')
    ElMessage.success('借款成功')
  } catch (e) {
    loanErr.value = e.message || '借款失败'
  } finally {
    loanLoading.value = false
  }
}

async function doRepay() {
  if (loanLoading.value || !loanAmount.value) return
  loanLoading.value = true
  loanErr.value = ''
  try {
    loanInfo.value = await repay(loanAmount.value)
    emit('changed')
    ElMessage.success('还款成功')
  } catch (e) {
    loanErr.value = e.message || '还款失败'
  } finally {
    loanLoading.value = false
  }
}

// ---- 金额快捷填充：比例的对象是「还能借多少」与「还欠多少」，向下取整到 100 元 ----
function setLoanPart(f) {
  loanAmount.value = Math.floor((Number(loanBorrowable.value) * f) / 100) * 100
}

function setLoanPayPart(f) {
  const debt = Number(props.assets?.debt ?? loanInfo.value?.debt ?? 0)
  loanAmount.value = f >= 1 ? Number(debt.toFixed(2)) : Math.floor((debt * f) / 100) * 100
}

function setSharkPart(f) {
  sharkAmount.value = Math.floor((Number(sharkRoom.value) * f) / 100) * 100
}

function setSharkPayPart(f) {
  const bal = Number(shark.value?.balance || 0)
  sharkAmount.value = f >= 1 ? Number(bal.toFixed(2)) : Math.floor((bal * f) / 100) * 100
}

// ---- 高利贷动作 ----
async function doSharkBorrow() {
  if (sharkLoading.value || !sharkAmount.value) return
  const amount = Number(sharkAmount.value)
  const s = shark.value || {}
  const dueDay = (market.currentDay || 1) + (s.termDays || 0)
  const firstInterest = (amount * (s.baseAnnual || 0)) / (s.daysPerYear || 1)
  try {
    await ElMessageBox.confirm(
      '借 ' + fmtMoney(amount) + ' 元高利贷：到期日第 ' + dueDay + ' 个交易日，第一天利息约 ' +
        fmtMoney(firstInterest) + ' 元，之后每 ' + s.stepDays + ' 天涨一档（封顶年化 ' + pctText(s.maxAnnual) + '）。' +
        '到期还不上，营业部会按市值替你卖出持仓，跌停封死卖不掉的接着滚利息。确定要借？',
      '高利贷风险提示',
      { type: 'warning', confirmButtonText: '我看懂了，借', cancelButtonText: '再想想' }
    )
  } catch {
    return
  }
  sharkLoading.value = true
  sharkErr.value = ''
  try {
    shark.value = await sharkBorrow(amount)
    emit('changed')
    ElMessage.success('高利贷已到账')
  } catch (e) {
    sharkErr.value = e.message || '借款失败'
  } finally {
    sharkLoading.value = false
  }
}

async function doSharkRepay() {
  if (sharkLoading.value || !sharkAmount.value) return
  sharkLoading.value = true
  sharkErr.value = ''
  try {
    shark.value = await sharkRepay(Number(sharkAmount.value))
    emit('changed')
    ElMessage.success('已还款')
  } catch (e) {
    sharkErr.value = e.message || '还款失败'
  } finally {
    sharkLoading.value = false
  }
}

async function loadShark() {
  shark.value = await fetchShark().catch(() => ({}))
}

onMounted(loadShark)
</script>

<style scoped>
.stat-inline {
  flex-direction: row;
  align-items: baseline;
  gap: var(--sp-2);
  padding: 2px var(--sp-3);
}
.stat-inline .val { font-size: var(--fs-lg); }

.leverage-head { align-items: flex-start; }
.lever-tabs {
  display: inline-flex;
  align-items: center;
  border: 1px solid var(--line);
  border-radius: var(--radius-pill);
  overflow: hidden;
  background: var(--paper-warm);
}
.lever-tab {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-body);
  font-size: var(--fs-sm);
  font-weight: 700;
  padding: 6px 14px;
  cursor: pointer;
  white-space: nowrap;
}
.lever-tab + .lever-tab { border-left: 1px solid var(--line); }
.lever-tab.on {
  background: var(--card);
  color: var(--ink);
  box-shadow: inset 0 -2px 0 var(--brand);
}
.lever-tab .tag { margin-left: 2px; }
.leverage-card .shark-warn { margin-top: 0; }

.loan-extra { margin-bottom: var(--sp-2); font-size: var(--fs-sm); }
.loan-note { font-size: var(--fs-xs); line-height: 1.5; margin-bottom: var(--sp-2); }
.loan-form {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-3);
}
.loan-input { width: 200px; }
.btn-ic { width: 1em; height: 1em; }
.loan-err {
  margin-top: var(--sp-2);
  color: var(--up);
  font-size: var(--fs-sm);
  font-weight: 700;
}

.quick-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: var(--sp-2);
}
.quick-lab { font-size: var(--fs-xs); }
.quick {
  flex: 1;
  min-width: 46px;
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
.quick:disabled { opacity: 0.5; cursor: not-allowed; }

.shark-ic { color: var(--seal); }
.shark-flag { color: var(--seal); border-color: var(--seal); }
.shark-warn {
  margin: 0 0 var(--sp-3);
  padding-left: 1.2em;
  font-size: var(--fs-xs);
  line-height: 1.7;
  color: var(--ink-2);
}
.shark-warn li { list-style: disc; }
.shark-kv { margin-bottom: var(--sp-2); font-size: var(--fs-sm); }
.shark-ledger { margin-top: var(--sp-3); }
.loan-shark { color: var(--seal); border-color: var(--seal); }
.loan-borrow { color: var(--orange); border-color: var(--orange); }
.loan-repay { color: var(--blue); border-color: var(--blue); }
.loan-interest { color: var(--ink-2); border-color: var(--dash); }
.loan-liquidate { color: var(--seal); border-color: var(--seal); }
.tag-flat { color: var(--ink-2); border-color: var(--dash); }

@media (max-width: 700px) {
  .lever-tabs { width: 100%; }
  .lever-tab { flex: 1; justify-content: center; }
}
</style>
