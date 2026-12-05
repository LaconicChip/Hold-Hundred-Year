// 限价挂单接口（2026-12-05）：当日有效，收盘未成交自动作废。
import http from './http'

// 挂单：POST /api/orders body {stockId, side, limitPrice, shares} -> PendingOrderDTO
// side 只认 'BUY' / 'SELL'；服务端校验整手、涨跌停区间与资金/可卖股数，并即时冻结。
export function placeOrder(stockId, side, limitPrice, shares) {
  return http.post('/api/orders', { stockId, side, limitPrice, shares })
}

// 撤单：DELETE /api/orders/{id}，退回尚未成交部分的冻结。已成交/已作废的单子撤不掉。
export function cancelOrder(orderId) {
  return http.delete(`/api/orders/${orderId}`)
}

// 当日仍挂着的单子（全部股票，不限当前页这只）
export function fetchOrders() {
  return http.get('/api/orders')
}
