// 涨跌配色与金额/百分比展示：跨页面共用的唯一口径（红涨绿跌，spec §12）
// 命名约定：默认版空值显示 0（表格里的"平"），*Dash 版空值显示 "--"（数据未到时不假装是 0）
// 两版只差"空值占位符"，格式化逻辑共用一处，别再各抄一份。

// 红涨绿跌：涨红 / 跌绿 / 平墨色（配合 tokens.css 的 .up/.down/.flat）
export function priceCls(v) {
  if (v > 0) return 'up'
  if (v < 0) return 'down'
  return 'flat'
}

// 价格：缺值给全角破折号；股票两位小数、ETF 三位（0.001 报价）
export function fmtPrice(v, digits = 2) {
  return v == null ? '—' : Number(v).toFixed(digits)
}

// 按标的取价格位数：ETF 3 位，股票 2 位
export function priceDigits(obj) {
  return obj && obj.etf ? 3 : 2
}

// 百分比（带符号）：NaN 与 0 都显示 "0.00%"
function pct(n, blank) {
  if (!isFinite(n)) return blank
  if (!n) return '0.00%'
  return (n > 0 ? '+' : '') + n.toFixed(2) + '%'
}

export function fmtPct(v) {
  return pct(+v, '0.00%')
}

// 仅缺值显示 "--"，真实 0 仍显示 "0.00%"
export function fmtPctDash(v) {
  return pct(+v, '--')
}

// 千分位金额（两位小数）
function money(n, blank) {
  if (!isFinite(n)) return blank
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

export function fmtMoney(v) {
  return money(+v, '0.00')
}

export function fmtMoneyDash(v) {
  return money(+v, '--')
}
