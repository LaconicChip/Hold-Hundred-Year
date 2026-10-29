package com.holdhundredyear.market;

import com.holdhundredyear.game.constants.PreHistoryDefs;
import com.holdhundredyear.game.model.dto.KlinePointDTO;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.market.entity.StockDailyBar;
import com.holdhundredyear.market.mapper.StockDailyBarMapper;
import com.holdhundredyear.market.quote.Quote;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 日K序列的取数与前复权还原。
 *
 * <p>复权口径（券商软件的"前复权"）：以最新一根收盘价为锚，沿 {@code change_pct} 往回链式还原
 * 连续价格序列，再用「还原价 ÷ 原始收盘」作因子同乘该根的 open/high/low/close。
 *
 * <p>为什么不直接画库里的原始价：10转10 与现金分红只改写<b>除权日之后</b>的基准，之前那几根
 * 存的是当日真实成交价（历史价不该被后来的公司行动改写，这也是 stock_daily_bar 里没有复权列
 * 的原因）。直接画原始价会在除权日凭空跌掉一半，看上去是"腰斩"，而 tooltip 显示的涨跌幅是按
 * 除权后基准算的真实日内涨跌——同一个问题两个答案。{@code change_pct} 是收益率、天然对拆股
 * 免疫，所以它能当唯一的还原依据。
 *
 * <p>边界：最新一根锚定原值（因子恒为 1，图右下角仍是玩家认得的当前价）；收盘价为 0 或涨跌幅
 * 异常（{@code 1 + pct <= 0}）时该根因子退回 1，绝不拿异常值往前外推。价格 HALF_UP 保留 2 位，
 * 与落库口径一致；{@code change_pct} 原样透传（复权不改收益率）。
 */
@Component
class KlineAssembler {

    private final StockDailyBarMapper stockDailyBarMapper;

    KlineAssembler(StockDailyBarMapper stockDailyBarMapper) {
        this.stockDailyBarMapper = stockDailyBarMapper;
    }

    /**
     * 个股日K序列：stock_daily_bar 按 game_day 升序、limit 截取最近 N 根
     * （1..本局 totalDays + 开局前历史根数夹逼，历史在 game_day &lt;= 0，见
     * {@code WorldSeeder#buildPreHistoryBars}）。
     */
    List<KlinePointDTO> kline(long userId, long stockId, int limit, GameMode mode) {
        int capped = Math.max(1, Math.min(limit, mode.totalDays() + PreHistoryDefs.BARS));
        List<StockDailyBar> bars = stockDailyBarMapper.selectList(
                new LambdaQueryWrapper<StockDailyBar>()
                        .eq(StockDailyBar::getUserId, userId)
                        .eq(StockDailyBar::getStockId, stockId)
                        .orderByDesc(StockDailyBar::getGameDay)
                        .last("LIMIT " + capped));
        Collections.reverse(bars);
        return forwardAdjusted(bars);
    }

    /** 前复权（口径见类注释）：因子从最新一根往前递推，再同乘 OHLC。 */
    private static List<KlinePointDTO> forwardAdjusted(List<StockDailyBar> bars) {
        int n = bars.size();
        double[] factor = new double[n];
        if (n > 0) {
            factor[n - 1] = 1.0;
            double adjusted = rawClose(bars.get(n - 1));
            for (int i = n - 2; i >= 0; i--) {
                double rawClose = rawClose(bars.get(i));
                double base = 1.0 + rawChangePct(bars.get(i + 1));
                adjusted = base > 0 ? adjusted / base : rawClose;
                factor[i] = rawClose > 0 ? adjusted / rawClose : 1.0;
            }
        }
        List<KlinePointDTO> points = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            StockDailyBar bar = bars.get(i);
            double f = factor[i];
            points.add(new KlinePointDTO(bar.getGameDay(),
                    Quote.round2(bar.getOpen().doubleValue() * f),
                    Quote.round2(bar.getHigh().doubleValue() * f),
                    Quote.round2(bar.getLow().doubleValue() * f),
                    Quote.round2(rawClose(bar) * f),
                    rawChangePct(bar)));
        }
        return points;
    }

    /** 原始收盘（schema 非空，判空只是防御历史脏行）。 */
    private static double rawClose(StockDailyBar bar) {
        return bar.getClose() == null ? 0.0 : bar.getClose().doubleValue();
    }

    /** 当日涨跌幅（比率），缺失按 0 处理。 */
    private static double rawChangePct(StockDailyBar bar) {
        return bar.getChangePct() == null ? 0.0 : bar.getChangePct();
    }
}
