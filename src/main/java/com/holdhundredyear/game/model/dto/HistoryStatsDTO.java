package com.holdhundredyear.game.model.dto;

import lombok.Data;

/**
 * 跨存档历史战绩（spec 附录 A.6，GET /api/leaderboard/history）。
 *
 * <p>只给四个数，<b>不</b>下发别的存档的完整曲线：历史最佳（最高超额收益）、平均超额、
 * 胜率（跑赢百年指数的存档占比）、最大回撤。数据源是各存档的 user_daily_snapshot 序列。
 */
@Data
public class HistoryStatsDTO {

    /** 历史最佳：所有存档里最高的"相对百年指数超额收益"（%）。 */
    private double bestExcessPct;

    /** 平均超额：各存档超额收益的算术平均（%）。 */
    private double avgExcessPct;

    /** 胜率：超额收益 &gt; 0（跑赢指数）的存档占比（%）。 */
    private double winRatePct;

    /** 最大回撤：各存档净资产"自峰值回撤"里最深的那一个（%，正数表示回撤幅度）。 */
    private double maxDrawdownPct;
}
