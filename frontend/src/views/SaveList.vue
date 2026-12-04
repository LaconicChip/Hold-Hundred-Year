<template>
  <div class="saves-page">
    <div class="card saves-scene">
      <div class="bank-art">
        <img :src="bankDoor" class="bank-art-img" alt="百年证券营业部大门" />
      </div>
      <h1 class="title">百年证券营业部</h1>
      <p class="slogan">“你持有一百年看看”—— 李小霄</p>

      <div class="rack-head">
        <span class="rack-kicker">存档架</span>
        <span class="rack-count" v-if="saves.length">{{ saves.length }} 份存档</span>
      </div>

      <div v-if="loading" class="rack-empty">正在翻存档…</div>

      <div v-else-if="!saves.length" class="rack-empty">
        <p class="empty-title">当前还没有存档哦</p>
        <p class="empty-desc">新建一份存档，领 10 万本金，开始你的第一百年。</p>
      </div>

      <div v-else class="save-list">
        <article v-for="s in saves" :key="s.id" class="save-card">
          <div class="save-top">
            <b class="save-name">{{ s.name }}</b>
            <span class="save-mode">{{ s.modeLabel }}</span>
          </div>
          <div class="save-meta">
            <span class="num">第 {{ s.day }} / {{ s.totalDays }} 日</span>
            <span class="num">净资产 ¥{{ fmtMoney(s.netAsset) }}</span>
          </div>
          <div class="save-bottom">
            <span class="save-state" :class="{ gone: s.finished }">{{ stateText(s) }}</span>
            <span class="save-actions">
              <button class="btn btn-primary btn-sm" :disabled="busy" @click="onOpen(s)">
                <SvgIcon name="play" class="btn-ic" />{{ s.finished ? '看结算' : '继续' }}
              </button>
              <button class="btn btn-sm danger" :disabled="busy" @click="onDelete(s)">
                <SvgIcon name="close" class="btn-ic" />删除
              </button>
            </span>
          </div>
        </article>
      </div>

      <p v-if="errText" class="err-text">
        <SvgIcon name="alert" class="err-ic" />{{ errText }}
      </p>

      <button
        v-if="errText && !loading"
        type="button"
        class="btn btn-lg retry-btn"
        @click="load"
      >再试一次</button>

      <button
        type="button"
        class="btn btn-primary btn-lg new-btn"
        :class="{ 'new-btn-empty': !saves.length }"
        :disabled="busy"
        @click="onNew"
      >
        <SvgIcon name="plus" class="btn-ic" />{{ busyAction === 'new' ? '播种中…' : '新建存档' }}
      </button>

      <p class="rack-note">新建不会覆盖旧存档；删除会连同这一局的全部数据一起清掉。</p>

      <!-- 手机一起玩：地址由后端按本机内网网卡算出来，便携版与 mvnw 版共用 -->
      <div v-if="lanUrls.length" class="lan-card">
        <div class="lan-head">
          <SvgIcon name="info" class="lan-ic" />手机一起玩
        </div>
        <p class="lan-desc">手机和电脑连同一个 Wi-Fi，在手机浏览器里输入：</p>
        <div class="lan-urls">
          <button
            v-for="url in lanUrls"
            :key="url"
            type="button"
            class="lan-url"
            title="点一下复制"
            @click="copyLanUrl(url)"
          >{{ url }}</button>
        </div>
        <p class="lan-hint">打开后看到的是同一张存档架。打不开时，先确认 Windows 防火墙放行了 {{ runtimeInfo?.port || 8080 }} 端口。</p>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { useUserStore } from '@/stores/user'
import { fetchSaves, deleteSave } from '@/api/saves'
import { fetchRuntimeInfo } from '@/api/runtime'
import { fmtMoney } from '@/utils/format'
import SvgIcon from '@/components/SvgIcon.vue'
import bankDoor from '@/assets/img/bank-door.png'

const router = useRouter()
const user = useUserStore()

const saves = ref([])
const loading = ref(true)
const errText = ref('')
const busy = ref(false)
const busyAction = ref('')
const runtimeInfo = ref(null)
const lanUrls = computed(() => (runtimeInfo.value?.lanUrls || []).slice(0, 1))

onMounted(async () => {
  showCarriedNotice()
  loadRuntimeInfo()
  await load()
})

// 拿不到就安静不显示：存档架本身不依赖这条提示
async function loadRuntimeInfo() {
  try {
    runtimeInfo.value = await fetchRuntimeInfo()
  } catch {
    runtimeInfo.value = null
  }
}

async function copyLanUrl(url) {
  try {
    await navigator.clipboard.writeText(url)
    ElMessage.success({ message: '地址已复制，发到手机浏览器打开', grouping: true })
  } catch {
    ElMessage.info({ message: '请手动输入上面的地址', grouping: true })
  }
}

// 令牌失效时 http.js 会留一句话再跳过来；这里只播一次，不叠加。
function showCarriedNotice() {
  const notice = sessionStorage.getItem('hhy-auth-notice')
  if (!notice) return
  sessionStorage.removeItem('hhy-auth-notice')
  ElMessage.warning({ message: notice, grouping: true })
}

async function load() {
  loading.value = true
  errText.value = ''
  try {
    saves.value = await fetchSaves()
  } catch (e) {
    errText.value = e?.message || '存档架打不开，稍后再试'
  } finally {
    loading.value = false
  }
}

function stateText(s) {
  if (s.finished) return s.marketState === 'BANKRUPT' ? '已爆仓' : '已通关'
  if (s.marketState === 'NOT_STARTED') return '尚未开盘'
  if (s.marketState === 'CLOSED') return '已收盘'
  return '进行中'
}

async function onOpen(s) {
  if (busy.value) return
  errText.value = ''
  busy.value = true
  busyAction.value = 'open'
  try {
    await user.openSaveById(s.id)
    router.push(s.finished ? '/result' : '/market')
  } catch (e) {
    reportError(e)
  } finally {
    busy.value = false
    busyAction.value = ''
  }
}

async function onNew() {
  if (busy.value) return
  errText.value = ''
  busy.value = true
  busyAction.value = 'new'
  try {
    await user.createNewSave()
    router.push('/market')
  } catch (e) {
    reportError(e)
  } finally {
    busy.value = false
    busyAction.value = ''
  }
}

async function onDelete(s) {
  if (busy.value) return
  const tip = `${s.name}：第 ${s.day} / ${s.totalDays} 个交易日，净资产 ¥${fmtMoney(s.netAsset)}。`
    + '删除会连同持仓、成交、消息、日K一起清掉，无法恢复。'
  try {
    await ElMessageBox.confirm(tip, '删除这份存档？', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '留着'
    })
  } catch {
    return
  }
  busy.value = true
  busyAction.value = 'delete'
  try {
    await deleteSave(s.id)
    // 删的正是当前进入的那份：令牌已失效，顺手清掉本地会话
    if (user.userId === s.id) user.logout()
    ElMessage.success({ message: `已删除 ${s.name}`, grouping: true })
    await load()
  } catch (e) {
    reportError(e)
  } finally {
    busy.value = false
    busyAction.value = ''
  }
}

function reportError(e) {
  const msg = e && e.message ? e.message : '操作失败，请稍后再试'
  errText.value = msg
  ElMessage.error({ message: msg, grouping: true })
}
</script>

<style scoped>
.saves-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-6);
  position: relative;
  overflow: hidden;
}

.saves-scene {
  max-width: 480px;
  width: 100%;
  text-align: center;
  background: var(--paper-warm);
  border-top: 5px solid var(--brand);
  position: relative;
  overflow: hidden;
  padding: var(--sp-7) var(--sp-6);
}
/* 宽屏把存档架摊成两列：入口不再像一张居中的手机截图，19 份存档也不用一直滚 */
@media (min-width: 900px) {
  .saves-scene { max-width: 820px; }
  .save-list {
    grid-template-columns: 1fr 1fr;
    max-height: 52vh;
  }
  /* 空架时不要把提示框和新建按钮拉成 820px 宽的一条 */
  .rack-empty { max-width: 430px; margin-left: auto; margin-right: auto; }
  .new-btn-empty { display: flex; max-width: 430px; margin-left: auto; margin-right: auto; }
  /* 只有一份存档时让它独占整行，避免旁边留半列空白 */
  .save-list .save-card:only-child { grid-column: 1 / -1; }
}

.bank-art { margin: 4px auto var(--sp-3); }
.bank-art-img {
  width: 168px;
  display: block;
  margin: 0 auto;
  border: var(--border);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow);
}

.title {
  font-family: var(--font-fun);
  font-size: var(--fs-2xl);
  text-align: center;
  margin-bottom: 6px;
}
.slogan {
  color: var(--ink-2);
  font-size: var(--fs-sm);
  margin-bottom: var(--sp-4);
}

.rack-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  margin-bottom: var(--sp-3);
  padding: 0 4px;
}
.rack-kicker {
  font-family: var(--font-fun);
  font-size: var(--fs-lg);
}
.rack-count {
  color: var(--ink-2);
  font-size: var(--fs-sm);
}

.rack-empty {
  border: var(--border);
  border-radius: var(--radius-md);
  background: var(--card);
  box-shadow: var(--shadow-sm);
  padding: var(--sp-5) var(--sp-4);
  margin-bottom: var(--sp-4);
  color: var(--ink-2);
  font-size: var(--fs-sm);
}
.empty-title {
  color: var(--ink);
  font-weight: 700;
  font-size: var(--fs-md);
  margin-bottom: 4px;
}
.empty-desc { margin: 0; }

.save-list {
  display: grid;
  gap: var(--sp-3);
  max-height: 46vh;
  overflow-y: auto;
  padding: 2px 4px 6px;
  margin-bottom: var(--sp-4);
  text-align: left;
}

/* 存档架是一张主纸：每份存档只留 1px 行线，不再各自套描边卡 */
.save-card {
  border: 0;
  border-bottom: 1px solid var(--line);
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  padding: var(--sp-3) var(--sp-1);
  display: grid;
  gap: 8px;
  transition: background 0.1s;
}
.save-card:last-child { border-bottom: 0; }
.save-card:hover { background: var(--hover); }

.save-top {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: var(--sp-2);
}
.save-name {
  font-family: var(--font-fun);
  font-size: var(--fs-lg);
}
.save-mode {
  font-size: var(--fs-xs);
  color: var(--ink-2);
  border: 1px solid var(--ink-2);
  border-radius: var(--radius-pill);
  padding: 1px 8px;
  white-space: nowrap;
}

.save-meta {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--ink-2);
}

.save-bottom {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--sp-2);
}
.save-state {
  font-size: var(--fs-xs);
  color: var(--down);
  font-weight: 700;
}
.save-state.gone { color: var(--ink-2); }
.save-actions {
  display: inline-flex;
  gap: 6px;
}
.btn-ic {
  width: 1em;
  height: 1em;
  margin-right: 2px;
}
.btn.danger {
  color: var(--up);
  border-color: var(--up);
}

.retry-btn {
  width: 100%;
  justify-content: center;
  margin-bottom: var(--sp-3);
}
.new-btn {
  width: 100%;
  justify-content: center;
}

.rack-note {
  color: var(--ink-2);
  font-size: var(--fs-xs);
  margin: 6px 0 0;
}

/* 手机一起玩：像贴在存档架上的一张便签 */
.lan-card {
  margin-top: var(--sp-4);
  padding: var(--sp-3) var(--sp-4);
  text-align: left;
  border: var(--border);
  border-radius: var(--radius-md);
  background: var(--yellow-soft);
  box-shadow: var(--shadow-sm);
}
.lan-head {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-family: var(--font-fun);
  font-size: var(--fs-lg);
}
.lan-ic { width: 1.1em; height: 1.1em; color: var(--orange); }
.lan-desc { margin-top: 2px; font-size: var(--fs-sm); color: var(--ink-2); }
.lan-urls {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: var(--sp-2);
}
.lan-url {
  font-family: var(--font-body);
  font-weight: 700;
  font-size: var(--fs-sm);
  padding: 3px 10px;
  border: var(--border-thin);
  border-radius: var(--radius-pill);
  background: var(--card);
  color: var(--ink);
  cursor: pointer;
}
.lan-url:hover { background: var(--hover); }
.lan-hint { margin-top: var(--sp-2); font-size: var(--fs-xs); color: var(--ink-2); line-height: 1.5; }

.err-text {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  color: var(--up);
  font-size: var(--fs-sm);
  font-weight: 700;
  margin: 0 0 var(--sp-3);
}
.err-ic { width: 1em; height: 1em; flex: none; }

@media (max-width: 700px) {
  .saves-scene { padding: var(--sp-5) var(--sp-4); }
  .save-list { max-height: 42vh; }
}
</style>
