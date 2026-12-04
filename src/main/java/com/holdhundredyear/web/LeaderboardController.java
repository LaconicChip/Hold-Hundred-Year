package com.holdhundredyear.web;

import com.holdhundredyear.common.R;
import com.holdhundredyear.game.model.dto.HistoryStatsDTO;
import com.holdhundredyear.market.MarketQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跨存档历史战绩接口（spec 附录 A.6）：排行榜页"历史战绩"卡片的数据源。
 *
 * <p>只读、跨存档聚合（历史最佳 / 平均超额 / 胜率 / 最大回撤），与按日营业部的
 * {@code GET /api/market/leaderboard} 是两件事。仍在 {@code /api/**} 的鉴权面内——
 * 页面在游戏壳里，进任一份存档后都能看。
 */
@RestController
@RequestMapping("/api/leaderboard")
public class LeaderboardController {

    private final MarketQueryService marketQueryService;

    public LeaderboardController(MarketQueryService marketQueryService) {
        this.marketQueryService = marketQueryService;
    }

    /** 跨存档历史战绩：四个数，没有别的存档曲线。 */
    @GetMapping("/history")
    public R<HistoryStatsDTO> history() {
        return R.ok(marketQueryService.history());
    }
}
