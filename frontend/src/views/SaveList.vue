<template>
  <div class="saves-page">
    <div class="card saves-scene">
      <div class="bank-art">
        <img :src="bankDoor" class="bank-art-img" alt="百年证券营业部大门" />
      </div>
      <h1 class="title">百年证券营业部</h1>
      <p class="slogan">“你持有一百年看看”—— 李小霄</p>

      <div v-if="loading" class="rack-empty">
        <UiSkeleton variant="text" width="10em" />
      </div>

      <template v-else>
        <!-- 主区只留两个大入口：继续最近一份 / 新建一份 -->
        <div class="entries">
          <button
            type="button"
            class="entry entry-continue"
            :disabled="!latest || busy"
            @click="onOpen(latest)"
          >
            <span class="entry-kicker">
              <SvgIcon name="play" class="entry-ic" />继续游戏
            </span>
            <b class="entry-name">{{ latest ? latest.name : '还没有存档' }}</b>
            <span v-if="latest" class="entry-meta num">
              第 {{ latest.day }} / {{ latest.totalDays }} 日 · 净资产 ¥{{ fmtMoney(latest.netAsset) }}
            </span>
            <span v-if="latest" class="entry-state" :class="{ gone: latest.finished }">
              {{ stateText(latest) }}
            </span>
            <span v-else class="entry-meta">先新建一份存档吧</span>
          </button>

          <button
            type="button"
            class="entry entry-new"
            :disabled="busy"
            @click="onNew"
          >
            <span class="entry-kicker">
              <SvgIcon name="plus" class="entry-ic" />新游戏
            </span>
            <b class="entry-name">{{ busyAction === 'new' ? '播种中…' : '新建存档' }}</b>
            <span class="entry-meta">领 10 万本金，从第 1 天开始</span>
          </button>
        </div>

        <!-- 存档架收进折叠角标：展开后逐份进入 / 重命名 / 删除 -->
        <div v-if="saves.length" class="rack-fold">
          <button type="button" class="fold-toggle" @click="expanded = !expanded">
            <SvgIcon :name="expanded ? 'arrow-up' : 'arrow-down'" class="fold-ic" />
            <span class="rack-kicker">存档架</span>
            <span class="rack-count">{{ saves.length }} 份存档</span>
          </button>

          <div v-if="expanded && emptySaves.length" class="purge-row">
            <span class="purge-tip">{{ emptySaves.length }} 份存档还没开盘（零数据）</span>
            <button class="btn btn-sm" :disabled="busy" @click="onPurgeEmpty">
              <SvgIcon name="close" class="btn-ic" />清理未开盘存档
            </button>
          </div>

          <div v-if="expanded" class="save-list">
            <article v-for="s in saves" :key="s.id" class="save-card">
              <div class="save-top">
                <b class="save-name">{{ s.name }}</b>
                <span class="save-mode">{{ s.modeLabel }}</span>
              </div>

              <!-- 行内改名：回车保存、Esc 取消 -->
              <div v-if="editingId === s.id" class="rename-row">
                <input
                  v-model="draftName"
                  class="rename-input"
                  type="text"
                  maxlength="24"
                  placeholder="存档名（1~24 个字）"
                  @keyup.enter="submitRename(s)"
                  @keyup.esc="cancelRename"
                />
                <button class="btn btn-sm btn-primary" :disabled="busy" @click="submitRename(s)">
                  <SvgIcon name="check" class="btn-ic" />保存
                </button>
                <button class="btn btn-sm" :disabled="busy" @click="cancelRename">
                  <SvgIcon name="close" class="btn-ic" />取消
                </button>
              </div>

              <div class="save-meta">
                <span class="num">第 {{ s.day }} / {{ s.totalDays }} 日</span>
                <span class="num">净资产 ¥{{ fmtMoney(s.netAsset) }}</span>
              </div>
              <div class="save-bottom">
                <span class="save-state" :class="{ gone: s.finished }">{{ stateText(s) }}</span>
                <span class="save-actions">
                  <button class="btn btn-primary btn-sm" :disabled="busy" @click="onOpen(s)">
                    <SvgIcon name="play" class="btn-ic" />{{ s.finished ? '看结算' : '进入' }}
                  </button>
                  <button class="btn btn-sm" :disabled="busy" @click="startRename(s)">
                    <SvgIcon name="note" class="btn-ic" />重命名
                  </button>
                  <button class="btn btn-sm danger" :disabled="busy" @click="onDelete(s)">
                    <SvgIcon name="close" class="btn-ic" />删除
                  </button>
                </span>
              </div>
            </article>
          </div>
        </div>
      </template>

      <p v-if="errText" class="err-text">
        <SvgIcon name="alert" class="err-ic" />{{ errText }}
      </p>

      <button
        v-if="errText && !loading"
        type="button"
        class="btn btn-lg retry-btn"
        @click="load"
      >再试一次</button>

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
import { fetchSaves, deleteSave, renameSave } from '@/api/saves'
import { fetchRuntimeInfo } from '@/api/runtime'
import { fmtMoney } from '@/utils/format'
import SvgIcon from '@/components/SvgIcon.vue'
import bankDoor from '@/assets/img/bank-door.png'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'

const router = useRouter()
const user = useUserStore()

const saves = ref([])
const loading = ref(true)
const errText = ref('')
const busy = ref(false)
const busyAction = ref('')
const runtimeInfo = ref(null)
const lanUrls = computed(() => (runtimeInfo.value?.lanUrls || []).slice(0, 1))

// 存档架折叠角标：默认收起，主区只留"继续游戏 / 新游戏"两个入口
const expanded = ref(false)
// 行内改名：正在改的那一份 id + 输入框里的草稿
const editingId = ref(0)
const draftName = ref('')

// 最近玩过的那一份（后端已按 lastPlayedAt 倒序）
const latest = computed(() => saves.value[0] || null)

// 还没开盘的零数据存档：换模式时新建一份、把旧的那份原样留在架上就是这种。
// 不自动删（玩家可能只是先建着看看），只在存档架里给一个一键清理入口。
const emptySaves = computed(() =>
  saves.value.filter((s) => !s.finished && s.marketState === 'NOT_STARTED')
)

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
  if (busy.value || !s) return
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
  // 已有进行中的存档（未通关、未爆仓）时先问一句：新建不会覆盖旧档，但玩家可能是手滑，
  // 而新档会把"继续游戏"的入口从旧档切走。已通关/已爆仓的存档不算进行中，不打扰。
  const running = saves.value.filter((s) => !s.finished)
  if (running.length > 0) {
    const newest = running.reduce((a, b) => (a.day >= b.day ? a : b))
    try {
      await ElMessageBox.confirm(
        `你还有 ${running.length} 份存档没打完，最新的一份是「${newest.name}」第 ${newest.day} 天。\n\n`
        + '新建存档不会覆盖它，但「继续游戏」会指向新档——想回旧档得从下面的存档架里点进去。',
        '要新建一份存档吗？',
        {
          confirmButtonText: '新建存档',
          cancelButtonText: '算了',
          type: 'warning',
          customClass: 'new-save-confirm'
        }
      )
    } catch {
      return // 取消：什么都不做
    }
  }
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

function startRename(s) {
  editingId.value = s.id
  draftName.value = s.name
}

function cancelRename() {
  editingId.value = 0
  draftName.value = ''
}

async function submitRename(s) {
  if (busy.value) return
  const name = (draftName.value || '').trim()
  if (!name || name.length > 24) {
    ElMessage.warning({ message: '存档名要 1~24 个字', grouping: true })
    return
  }
  busy.value = true
  busyAction.value = 'rename'
  try {
    await renameSave(s.id, name)
    ElMessage.success({ message: `已改名为 ${name}`, grouping: true })
    cancelRename()
    await load()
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
    if (editingId.value === s.id) cancelRename()
    ElMessage.success({ message: `已删除 ${s.name}`, grouping: true })
    await load()
  } catch (e) {
    reportError(e)
  } finally {
    busy.value = false
    busyAction.value = ''
  }
}

// 一键清理未开盘存档：逐份走 deleteSave（后端 purgeSave 清全部按 user_id 分表的数据），
// 删到当前进入的那份就顺手清本地会话。逐份串行、中途失败即停并如实报错，不吞异常。
async function onPurgeEmpty() {
  if (busy.value || !emptySaves.value.length) return
  const list = emptySaves.value
  const tip = `共 ${list.length} 份：${list.map((s) => s.name).join('、')}。`
    + '这些存档还没开盘，没有持仓、成交与日K，删掉不会丢任何进度。'
  try {
    await ElMessageBox.confirm(tip, '清理未开盘的存档？', {
      type: 'warning',
      confirmButtonText: '清理',
      cancelButtonText: '留着'
    })
  } catch {
    return
  }
  busy.value = true
  busyAction.value = 'purge'
  let done = 0
  try {
    for (const s of list) {
      await deleteSave(s.id)
      if (user.userId === s.id) user.logout()
      if (editingId.value === s.id) cancelRename()
      done++
    }
    ElMessage.success({ message: `已清理 ${done} 份未开盘存档`, grouping: true })
    await load()
  } catch (e) {
    reportError(e)
    if (done > 0) await load()
  } finally {
    busy.value = false
    busyAction.value = ''
  }
}

function reportError(e) {  const msg = e && e.message ? e.message : '操作失败，请稍后再试'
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
/* 宽屏把两个入口摊成两列，折叠角标里的存档架也摊成两列 */
@media (min-width: 900px) {
  .saves-scene { max-width: 820px; }
  .entries { grid-template-columns: 1fr 1fr; }
  .save-list {
    grid-template-columns: 1fr 1fr;
    max-height: 52vh;
  }
  /* 空架时不要把提示框拉成 820px 宽的一条 */
  .rack-empty { max-width: 430px; margin-left: auto; margin-right: auto; }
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

/* ---------- 主区：两个大入口 ---------- */
.entries {
  display: grid;
  gap: var(--sp-3);
  margin-bottom: var(--sp-4);
}
.entry {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  text-align: left;
  padding: var(--sp-4) var(--sp-5);
  border: var(--border);
  border-radius: var(--radius);
  background: var(--card);
  box-shadow: var(--shadow);
  cursor: pointer;
  transition: 0.08s;
  font-family: var(--font-body);
  color: var(--ink);
}
.entry:hover:not(:disabled) {
  transform: translate(-1px, -1px);
  box-shadow: var(--shadow-lg);
}
.entry:active:not(:disabled) {
  transform: translate(2px, 2px);
  box-shadow: var(--shadow-press);
}
.entry:disabled {
  opacity: 0.5;
  cursor: not-allowed;
  box-shadow: var(--shadow-sm);
}
.entry-new { background: var(--brand); color: #fff; }
.entry-kicker {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-family: var(--font-fun);
  font-size: var(--fs-sm);
  opacity: 0.85;
}
.entry-ic { width: 1em; height: 1em; }
.entry-name {
  font-family: var(--font-fun);
  font-size: var(--fs-xl);
  line-height: 1.2;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.entry-meta {
  font-size: var(--fs-sm);
  opacity: 0.85;
}
.entry-state {
  font-size: var(--fs-xs);
  font-weight: 700;
}
.entry-continue .entry-state { color: var(--down); }
.entry-continue .entry-state.gone { color: var(--ink-2); }

/* ---------- 折叠角标 ---------- */
.rack-fold {
  margin-bottom: var(--sp-4);
  text-align: left;
}
.fold-toggle {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  width: 100%;
  padding: 6px 4px;
  background: transparent;
  border: 0;
  border-bottom: 1px dashed var(--dash);
  cursor: pointer;
  color: var(--ink);
  font-family: var(--font-body);
}
.fold-toggle:hover { background: var(--hover); }
.fold-ic {
  width: 12px;
  height: 12px;
  align-self: center;
  color: var(--ink-2);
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

.save-list {
  display: grid;
  gap: var(--sp-3);
  max-height: 46vh;
  overflow-y: auto;
  padding: 2px 4px 6px;
  margin-top: var(--sp-2);
  text-align: left;
}

/* 未开盘存档的清理行：贴在存档架顶上一条，不抢主入口的注意力 */
.purge-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--sp-2);
  padding: 6px 4px 0;
  margin-top: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--ink-2);
}
.purge-tip { min-width: 0; }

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
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.save-mode {
  font-size: var(--fs-xs);
  color: var(--ink-2);
  border: 1px solid var(--ink-2);
  border-radius: var(--radius-pill);
  padding: 1px 8px;
  white-space: nowrap;
}

/* 行内改名：输入框吃掉整行，保存/取消贴在右边 */
.rename-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.rename-input {
  flex: 1;
  min-width: 0;
  font-family: var(--font-body);
  font-size: var(--fs-base);
  color: var(--ink);
  background: var(--card);
  border: var(--border-thin);
  border-radius: var(--radius-sm);
  padding: 5px 8px;
}
.rename-input:focus { outline: 2px solid var(--brand); outline-offset: 1px; }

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
  flex-wrap: wrap;
  justify-content: flex-end;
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
