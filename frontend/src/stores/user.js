// 用户 store（当前存档 / 资产 / WS 接线）
import { defineStore } from 'pinia'
import { fetchMe, fetchAssets, fetchPositions } from '@/api/me'
import { createSave, openSave } from '@/api/saves'
import { setToken, getToken } from '@/api/http'
import { ws } from '@/api/ws'
import { useQuotesStore } from './quotes'
import { useMessagesStore } from './messages'
import { useMarketStore } from './market'

// 把 WS 四通道接到各 store 的推送方法（绑定一次即可，重连后无需重复）
function bindWsToStores() {
  const quotes = useQuotesStore()
  const messages = useMessagesStore()
  ws.on('quotes', (snap) => quotes.applySnapshot(snap))
  ws.on('messages', (dto) => messages.pushMessage(dto))
  ws.on('notifications', (obj) => messages.pushNotification(obj))
  ws.on('danmu', (text) => messages.pushDanmu(text))
}

export const useUserStore = defineStore('user', {
  state: () => ({
    token: getToken(),
    userId: 0,
    username: '',
    assets: null, // 资产看板（GET /api/me/assets：现金/市值/负债/净资产/担保比例）
    positions: [] // 持仓列表（GET /api/me/positions）：行情表持仓高亮与个股页共用
  }),

  getters: {
    // 持仓索引：stockId -> { shares, availableShares, costPrice }，供行情表一眼找出持仓股
    heldMap(state) {
      const map = {}
      for (const p of state.positions) {
        if (p && p.stockId != null) map[p.stockId] = p
      }
      return map
    }
  },

  actions: {
    // 进入一份存档：拿到会话令牌后拉身份与资产、连接 WS
    async openSaveById(id) {
      const data = await openSave(id)
      this._applyAuth(data)
      await this._afterOpen()
      return data
    },

    // 新建一份存档：不覆盖旧存档，直接进入新世界（mode 可选：STANDARD / QUICK，缺省标准模式）
    async createNewSave(mode) {
      const data = await createSave(mode)
      this._applyAuth(data)
      await this._afterOpen()
      return data
    },

    // 写入鉴权信息（token 持久化）
    _applyAuth(data) {
      if (data.token) {
        setToken(data.token)
        this.token = data.token
      }
      if (data.userId != null) this.userId = data.userId
      if (data.username) this.username = data.username
    },

    // 进入存档后的补充动作
    async _afterOpen() {
      try {
        const me = await fetchMe()
        if (me.userId != null) this.userId = me.userId
        if (me.username) this.username = me.username
      } catch {
        // /api/me 失败不阻塞主流程
      }
      await this.fetchAssets()
      // 连接 WS 并接线
      if (this.token) {
        bindWsToStores()
        ws.connect(this.token)
      }
    },

    // 拉取资产看板（侧栏与个股面板共用的可用资金口径）
    async fetchAssets() {
      try {
        this.assets = await fetchAssets()
      } catch {
        this.assets = null
      }
    },

    // 拉取持仓（成交后调用可让行情表高亮与个股页持仓卡同步刷新）
    async fetchPositions() {
      try {
        const list = await fetchPositions()
        this.positions = Array.isArray(list) ? list : list.records || []
      } catch {
        this.positions = []
      }
      return this.positions
    },

    // 已进入存档时确保 WS 在线（页面刷新后 token 从 localStorage 恢复，但连接不会
    // 自行建立——开盘推进依赖调度器只服务 WS 在线用户，必须补连）
    ensureWsConnected() {
      if (!this.token || (ws.client && ws.connected)) return
      bindWsToStores()
      ws.connect(this.token)
    },

    // 离开当前存档：清 token、断 WS、重置所有 store
    logout() {
      setToken('')
      this.token = ''
      this.userId = 0
      this.username = ''
      this.assets = null
      this.positions = []
      ws.disconnect()

      // 重置其它 store
      try {
        useQuotesStore().$reset()
      } catch {}
      try {
        useMessagesStore().$reset()
      } catch {}
      try {
        useMarketStore().$reset()
      } catch {}
    }
  }
})
