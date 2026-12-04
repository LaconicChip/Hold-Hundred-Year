import { token } from '@/styles/theme'

export function buildCurveView(rawPoints, totalDays = 72) {
  const points = (rawPoints || [])
    .filter((p) => p && Number.isFinite(Number(p.netAsset)) && Number.isFinite(Number(p.indexValue)))
    .slice()
    .sort((a, b) => Number(a.gameDay) - Number(b.gameDay))

  if (!points.length) {
    return {
      points: [],
      days: [],
      net: [],
      idx: [],
      baseNet: 1,
      baseIndex: 1,
      lastNet: 0,
      lastIndex: 0,
      tradingDays: totalDays,
      summary: { netReturnPct: 0, indexReturnPct: 0, excessPct: 0, maxDrawdownPct: 0, beatDays: 0 }
    }
  }

  const baseNet = Number(points[0].netAsset)
  const baseIndex = Number(points[0].indexValue)
  const lastNet = Number(points[points.length - 1].netAsset)
  const lastIndex = Number(points[points.length - 1].indexValue)
  const days = points.map((p) => p.gameDay)
  const net = points.map((p) => +((Number(p.netAsset) / baseNet) * 100).toFixed(2))
  const idx = points.map((p) => +((Number(p.indexValue) / baseIndex) * 100).toFixed(2))

  let peak = baseNet
  let maxDrawdown = 0
  let beatDays = 0
  for (let i = 1; i < points.length; i++) {
    const prev = points[i - 1]
    const cur = points[i]
    const n = Number(cur.netAsset)
    const m = Number(cur.indexValue)
    peak = Math.max(peak, n)
    maxDrawdown = Math.min(maxDrawdown, (n / peak - 1) * 100)
    const netDay = n / Number(prev.netAsset) - 1
    const idxDay = m / Number(prev.indexValue) - 1
    if (netDay > idxDay) beatDays++
  }

  const netReturnPct = (lastNet / baseNet - 1) * 100
  const indexReturnPct = (lastIndex / baseIndex - 1) * 100
  return {
    points,
    days,
    net,
    idx,
    baseNet,
    baseIndex,
    lastNet,
    lastIndex,
    tradingDays: points.length - 1,
    summary: {
      netReturnPct,
      indexReturnPct,
      excessPct: netReturnPct - indexReturnPct,
      maxDrawdownPct: maxDrawdown,
      beatDays
    }
  }
}

export function buildCurveOption(view) {
  if (!view || !view.days.length) return {}
  const cBrand = token('--brand')
  const cInk2 = token('--ink-2')
  const cInk = token('--ink')
  const cCard = token('--card')
  const cDash = token('--dash')

  return {
    color: [cBrand, cInk2],
    grid: { left: 48, right: 18, top: 28, bottom: 30 },
    tooltip: {
      trigger: 'axis',
      backgroundColor: cCard,
      borderColor: cInk,
      borderWidth: 2,
      padding: [6, 10],
      textStyle: { color: cInk, fontSize: 12 },
      formatter(params) {
        const netPoint = params.find((p) => p.seriesName === '你的资产')
        const idxPoint = params.find((p) => p.seriesName === '百年指数')
        if (!netPoint || !idxPoint) return ''
        const n = Number(netPoint.value)
        const i = Number(idxPoint.value)
        const dayLabel = Number(netPoint.axisValue) === 0 ? '开局' : `第 ${netPoint.axisValue} 天`
        return [
          dayLabel,
          `你的资产 ${n.toFixed(2)}（${(n - 100).toFixed(2)}%）`,
          `百年指数 ${i.toFixed(2)}（${(i - 100).toFixed(2)}%）`,
          `超额 ${(n - i).toFixed(2)}%`
        ].join('<br/>')
      }
    },
    legend: {
      data: ['你的资产', '百年指数'],
      top: 0,
      right: 0,
      itemWidth: 18,
      itemHeight: 8,
      textStyle: { color: cInk, fontSize: 12, fontWeight: 700 }
    },
    xAxis: {
      type: 'category',
      data: view.days,
      boundaryGap: false,
      axisLine: { lineStyle: { color: cInk, width: 1.5 } },
      axisTick: { show: false },
      axisLabel: { color: cInk2, fontSize: 11 }
    },
    yAxis: {
      type: 'value',
      name: '开局 = 100',
      nameTextStyle: { color: cInk2, fontSize: 11 },
      scale: true,
      axisLabel: { color: cInk2, fontSize: 11 },
      splitLine: { lineStyle: { color: cDash, type: 'dashed' } }
    },
    series: [
      {
        name: '你的资产',
        type: 'line',
        data: view.net,
        smooth: false,
        showSymbol: false,
        lineStyle: { width: 2.6, color: cBrand },
        areaStyle: { color: cBrand, opacity: 0.08 },
        markLine: {
          silent: true,
          symbol: 'none',
          lineStyle: { color: cDash, type: 'dashed', width: 1 },
          data: [{ yAxis: 100 }]
        }
      },
      {
        name: '百年指数',
        type: 'line',
        data: view.idx,
        smooth: false,
        showSymbol: false,
        lineStyle: { width: 2, color: cInk2, type: 'dashed' }
      }
    ]
  }
}
