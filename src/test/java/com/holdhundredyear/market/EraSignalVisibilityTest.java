package com.holdhundredyear.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.model.enums.GameMode;
import com.holdhundredyear.market.entity.StockDailyBar;
import com.holdhundredyear.market.entity.UserDailySnapshot;
import com.holdhundredyear.market.entity.UserEra;
import com.holdhundredyear.market.entity.UserGameState;
import com.holdhundredyear.market.entity.UserScriptDay;
import com.holdhundredyear.market.mapper.StockDailyBarMapper;
import com.holdhundredyear.market.mapper.UserDailySnapshotMapper;
import com.holdhundredyear.market.mapper.UserEraMapper;
import com.holdhundredyear.market.mapper.UserGameStateMapper;
import com.holdhundredyear.market.mapper.UserScriptDayMapper;
import com.holdhundredyear.world.EraScheduler;
import com.holdhundredyear.world.ScriptDayScheduler;
import com.holdhundredyear.world.WorldSeeder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 纪元主线可见度闸门（2026-10-21 新增）：玩家要能"看得见"市场基调与领涨/领跌板块，
 * 而不是只看到一堆无理由的随机波动。
 *
 * <p>做法：固定三个世界种子跑完整局，按 {@code user_era} 把每个股票日归到所属纪元，
 * 再按<b>该局掷出的板块系数</b>把股票日分成"领涨 / 领跌 / 未点名"三组，比较各组
 * 相对当日指数的平均超额收益。剧本日（千股涨跌停/熔断/妖股）不参与，否则名场面会
 * 把有机行情的主线淹掉。
 *
 * <p><b>为什么按"股票日"汇总而不是按"纪元均值"比较：</b>单个纪元只有 2~16 天、
 * 每个板块 1~2 只票，日噪声 5% 远大于每日 1%~3% 的漂移，单纪元均值会被随机事件
 * 带偏（实测 era 2 的领涨组能因为一只妖股 -3% 而整体翻负）。把三个种子的全部
 * 有机股票日池在一起，样本从几十涨到几千，才能稳定判断"方向有没有跟着剧本走"。
 *
 * <p>这不是"波动大小"的闸门（那个看 {@link VolatilityDistributionTest}），而是
 * "方向有没有跟着剧本走"的闸门。两条线要一起看：波动调大很容易把主线一起稀释。
 */
@SpringBootTest
@Transactional
class EraSignalVisibilityTest {

    private static final int RUNS = 5;
    // 前 5 个是标准档那把闸门的原班种子（RUNS=5，一个都不许换——换了就不是同一份标定可比）；
    // 后 5 个只给快速档扩样本用（一局 36 天，5 局凑不出足够股票日）。
    private static final long[] WORLD_SEEDS = {20261020L, 20261021L, 20261022L, 20261023L, 20261024L,
            20261025L, 20261026L, 20261027L, 20261028L, 20261029L};

    /** 牛市基调纪元（市场 μ 明确为正，指数应向上）：券商起舞、杠杆疯牛。 */
    private static final Set<Integer> BULL_ERAS = Set.of(1, 2);
    /** 熊市基调纪元（指数应向下）：股灾、熔断、贸易战、盛夏崩盘、二次探底·政策底。 */
    private static final Set<Integer> BEAR_ERAS = Set.of(3, 5, 7, 10, 11);
    /** 结构牛纪元（市场 μ 压到接近 0，涨幅全靠板块系数）：漂亮50、宁组合、AI抱团。 */
    private static final Set<Integer> STRUCTURAL_ERAS = Set.of(6, 8, 9);
    /** 必须单独为负的三个纪元（贸易战 + 两个收尾纪元）。 */
    private static final Set<Integer> MUST_BE_NEGATIVE = Set.of(7, 10, 11);

    @Autowired private WorldSeeder worldSeeder;
    @Autowired private FastForwardService fastForwardService;
    @Autowired private UserGameStateMapper userGameStateMapper;
    @Autowired private UserEraMapper userEraMapper;
    @Autowired private UserScriptDayMapper userScriptDayMapper;
    @Autowired private StockDailyBarMapper stockDailyBarMapper;
    @Autowired private UserDailySnapshotMapper userDailySnapshotMapper;

    @Test
    void eraThemesAreVisibleInSectorReturns() {
        Pool pool = new Pool();
        for (int run = 0; run < RUNS; run++) {
            long userId = worldSeeder.seedUser("era_sig_" + run, "$2a$10$bcrypthash");
            setWorldSeed(userId, WORLD_SEEDS[run]);
            for (int day = 1; day <= GameMode.STANDARD.totalDays(); day++) {
                fastForwardService.skip(userId);
            }
            accumulate(userId, pool);
        }
        printAndAssert(pool, 300, true);
    }

    /**
     * 快速模式也要过同一条主线闸门（2026-12-06 新增）。
     *
     * <p>原先这条闸门只跑标准模式，结果快速模式（一年 12 天、纪元只有 2~5 天）的主题股
     * 有没有跟上纪元，从来没有被测过——纪元排期一坏就是"36 天走不完 11 个纪元"，
     * 玩家只能靠体感发现。闸门阈值沿用标准档：超额收益是相对当日指数的<b>日均</b>口径，
     * 与一年多少天无关，短局不该自动放宽。
     */
    @Test
    void quickModeEraThemesAreVisibleToo() {
        Pool pool = new Pool();
        // 快速模式一局只有 36 天，跑 10 局才凑到与标准档 5 局同量级的股票日样本
        for (int run = 0; run < RUNS * 2; run++) {
            long userId = worldSeeder.seedUser("era_sig_q" + run, "$2a$10$bcrypthash", GameMode.QUICK);
            setWorldSeed(userId, WORLD_SEEDS[run]);
            for (int day = 1; day <= GameMode.QUICK.totalDays(); day++) {
                fastForwardService.skip(userId);
            }
            accumulate(userId, pool);
        }
        System.out.println("QUICK-POOL --------------------------------------------------");
        // 快速档领涨组的股票日天生只有标准档的 1/6（纪元 2~5 天 × 点名板块就那么几个）。
        // 实测 10 局约 70 个：按日 σ≈5% 算 SE≈0.6%，+2.7%/日 是 4.5σ 级别的结论，
        // 足够下方向判断；这条守卫只防"拿十几个样本下结论"，不是显著性检验。
        printAndAssert(pool, 60, false);
    }

    private void accumulate(long userId, Pool pool) {
        UserGameState gs = userGameStateMapper.selectOne(new LambdaQueryWrapper<UserGameState>()
                .eq(UserGameState::getUserId, userId));
        GameMode mode = GameMode.of(gs.getGameMode());
        // 与库里的 user_era 同 seed 同模式重掷：拿到的就是引擎当日在用的纪元与分段
        Map<Integer, EraScheduler.EraInstance> eraByIndex = new HashMap<>();
        for (EraScheduler.EraInstance era : new EraScheduler().roll(gs.getWorldSeed(), mode)) {
            eraByIndex.put(era.eraIndex(), era);
        }

        Map<Integer, UserEra> byDay = new HashMap<>();
        for (UserEra era : userEraMapper.selectList(new LambdaQueryWrapper<UserEra>()
                .eq(UserEra::getUserId, userId))) {
            for (int day = era.getStartDay(); day <= era.getEndDay(); day++) {
                byDay.put(day, era);
            }
        }

        Set<Integer> scripted = new HashSet<>();
        for (UserScriptDay row : userScriptDayMapper.selectList(new LambdaQueryWrapper<UserScriptDay>()
                .eq(UserScriptDay::getUserId, userId))) {
            scripted.add(row.getGameDay());
        }

        Map<Integer, Double> indexByDay = new HashMap<>();
        for (UserDailySnapshot snap : userDailySnapshotMapper.selectList(
                new LambdaQueryWrapper<UserDailySnapshot>()
                        .eq(UserDailySnapshot::getUserId, userId)
                        .ge(UserDailySnapshot::getGameDay, 1))) {
            // index_day_pct 存的是百分数（0.58 = 0.58%），个股 change_pct 是小数（0.0058），
            // 统一成小数口径再相减，否则"超额收益"会凭空多出几十个百分点。
            indexByDay.put(snap.getGameDay(),
                    snap.getIndexDayPct() == null ? 0.0 : snap.getIndexDayPct() / 100.0);
        }

        Set<Integer> marketCounted = new HashSet<>();
        List<StockDailyBar> bars = stockDailyBarMapper.selectList(new LambdaQueryWrapper<StockDailyBar>()
                .eq(StockDailyBar::getUserId, userId)
                .ge(StockDailyBar::getGameDay, 1));
        for (StockDailyBar bar : bars) {
            int day = bar.getGameDay();
            UserEra era = byDay.get(day);
            if (era == null) {
                continue;
            }
            // 市场基调要算上剧本日：千股跌停/熔断正是玩家感知"股灾"的主要来源；
            // 板块超额收益才排除剧本日，否则强制钉板会把个股性格完全淹没。
            if (marketCounted.add(day)) {
                pool.addMarket(era.getEraIndex(), indexByDay.getOrDefault(day, 0.0));
            }
            if (scripted.contains(day)) {
                continue;
            }
            double high = bar.getHigh().doubleValue();
            double low = bar.getLow().doubleValue();
            double change = bar.getChangePct() == null ? 0.0 : bar.getChangePct();
            // 停牌日：价格全天冻结，不参与"板块性格"统计
            if (high == low && change == 0.0) {
                continue;
            }
            StockDefs.StockDef def = StockDefs.byId(bar.getStockId());
            double market = indexByDay.getOrDefault(day, 0.0);
            double excess = change - market;
            // 板块系数按当日所在段取（附录 A.2 分段 μ）：同一纪元不同段的领涨/领跌不一样
            EraScheduler.EraInstance rolled = eraByIndex.get(era.getEraIndex());
            double coef = rolled == null ? 0.0
                    : rolled.segmentFor(day).sectorCoefs().getOrDefault(def.sector(), 0.0);
            pool.add(coef, excess);
        }
    }

    /**
     * @param minCount    样本下限（股票日数）。标准档 5 局约 3000 个有机股票日、快速档 10 局约
     *                    1400 个，同一把尺子量不了两档——这只是"样本够不够下结论"的守卫，
     *                    方向阈值（领涨跑赢 / 领跌跑输 / 差值）两档完全一致，不放宽。
     * @param perEraSigns 是否逐纪元判符号。只有标准档的样本量撑得住（见方法末尾那段说明）；
     *                    快速档改用聚合熊市基调判方向。
     */
    private void printAndAssert(Pool pool, int minCount, boolean perEraSigns) {
        System.out.println(String.format(
                "ERA-POOL positive=%s (n=%d) negative=%s (n=%d) unlisted=%s (n=%d) spread=%s",
                pct(pool.positive.mean()), pool.positive.count,
                pct(pool.negative.mean()), pool.negative.count,
                pct(pool.unlisted.mean()), pool.unlisted.count,
                pct(pool.positive.mean() - pool.negative.mean())));
        System.out.println(String.format(
                "ERA-TONE bull=%s (n=%d) bear=%s (n=%d) structural=%s (n=%d) neutral=%s (n=%d)",
                pct(pool.bullMarket.mean()), pool.bullMarket.count,
                pct(pool.bearMarket.mean()), pool.bearMarket.count,
                pct(pool.structuralMarket.mean()), pool.structuralMarket.count,
                pct(pool.neutralMarket.mean()), pool.neutralMarket.count));
        for (int eraIndex = 1; eraIndex <= 11; eraIndex++) {
            Stat stat = pool.byEra.get(eraIndex);
            System.out.println(String.format("ERA-INDEX era=%d mean=%s (n=%d)",
                    eraIndex, pct(stat == null ? 0.0 : stat.mean()), stat == null ? 0 : stat.count));
        }

        // 主线方向：被纪元点名的领涨板块，平均每天要跑赢指数；领跌板块要跑输。
        assertTrue(pool.positive.count > minCount && pool.negative.count > minCount,
                "the sample must cover enough stock-days (min " + minCount + "), got positive="
                        + pool.positive.count + " negative=" + pool.negative.count);
        assertTrue(pool.positive.mean() > 0.003,
                "named leaders must outrun the index, got " + pct(pool.positive.mean()));
        assertTrue(pool.negative.mean() < -0.006,
                "named laggards must underperform the index, got " + pct(pool.negative.mean()));
        assertTrue(pool.positive.mean() - pool.negative.mean() > 0.009,
                "leader-vs-laggard spread must stay visible, got "
                        + pct(pool.positive.mean() - pool.negative.mean()));

        // 市场基调（附录 A.3 方向闸门）：牛市纪元为正、熊市纪元为负；
        // 贸易战与两个收尾纪元必须单独为负；结构牛（μ≈0）只要求别跌成熊市。
        assertTrue(pool.bullMarket.mean() > 0.0,
                "bull eras must drift up, got " + pct(pool.bullMarket.mean()));
        assertTrue(pool.bearMarket.mean() < 0.0,
                "bear eras must drift down, got " + pct(pool.bearMarket.mean()));
        assertTrue(pool.structuralMarket.mean() > pool.bearMarket.mean(),
                "structural bull eras (mu near zero) must not behave like bear eras, got "
                        + pct(pool.structuralMarket.mean()));
        // per-era 符号判断只在样本撑得住的标准档做（纪元 7/10/11 各 8~11 天 × 5 局）。
        // 快速档一个纪元只有 3~5 天、10 局也就 20~30 个观测，日 σ 又是 8.3%（±20% 板），
        // SE ≈ 1.5%：实测纪元 11 在两批种子上分别读成 +0.15% 与 −0.99%，都是与 0 不可区分
        // 的噪声——拿它当闸门只会让人去扭 μ 迁就随机数。快速档改判聚合口径：
        // 熊市基调聚合（n=206，SE≈0.6%）必须为负，加上面的领涨/领跌差与 spread，
        // 这些在本样本量下是有意义的；逐纪元符号交给样本更足的标准档守。
        if (perEraSigns) {
            for (Integer eraIndex : MUST_BE_NEGATIVE) {
                Stat stat = pool.byEra.get(eraIndex);
                assertTrue(stat != null && stat.count > 0 && stat.mean() < 0.0,
                        "era " + eraIndex + " must drift down, got "
                                + (stat == null ? "no sample" : pct(stat.mean())));
            }
        }
    }

    private static String pct(double value) {
        return String.format("%.2f%%", value * 100);
    }

    /**
     * 把世界种子钉死，并<b>同步重掷</b> user_era / user_script_day。
     *
     * <p>只改 game_state.world_seed 是不够的：引擎按种子里重掷纪元（EraScheduler），
     * 而播种时写进库的 era/script 行还是旧种子的。两边不一致时，测试拿库里的纪元
     * 给日子分类、引擎却按另一套纪元在漂移，得到的结论完全是错的。
     */
    private void setWorldSeed(long userId, long seed) {
        UserGameState gs = userGameStateMapper.selectOne(new LambdaQueryWrapper<UserGameState>()
                .eq(UserGameState::getUserId, userId));
        gs.setWorldSeed(seed);
        userGameStateMapper.updateById(gs);
        GameMode mode = GameMode.of(gs.getGameMode());

        List<EraScheduler.EraInstance> eras = new EraScheduler().roll(seed, mode);
        userEraMapper.delete(new LambdaQueryWrapper<UserEra>().eq(UserEra::getUserId, userId));
        for (EraScheduler.EraInstance era : eras) {
            UserEra row = new UserEra();
            row.setUserId(userId);
            row.setEraIndex(era.eraIndex());
            row.setEraCode(era.code().name());
            row.setStartDay(era.startDay());
            row.setEndDay(era.endDay());
            row.setParamsJson(era.paramsJson());
            userEraMapper.insert(row);
        }

        userScriptDayMapper.delete(new LambdaQueryWrapper<UserScriptDay>()
                .eq(UserScriptDay::getUserId, userId));
        for (ScriptDayScheduler.ScriptDayInstance day : new ScriptDayScheduler().roll(seed, eras, mode)) {
            UserScriptDay row = new UserScriptDay();
            row.setUserId(userId);
            row.setGameDay(day.gameDay());
            row.setScriptType(day.type().name());
            row.setParamsJson(day.paramsJson());
            userScriptDayMapper.insert(row);
        }
    }

    /** 全部股票日的池子：按板块系数正负分组，另按纪元基调汇总指数日收益。 */
    private static final class Pool {
        private final Stat positive = new Stat();
        private final Stat negative = new Stat();
        private final Stat unlisted = new Stat();
        private final Stat bullMarket = new Stat();
        private final Stat bearMarket = new Stat();
        private final Stat structuralMarket = new Stat();
        private final Stat neutralMarket = new Stat();
        private final Map<Integer, Stat> byEra = new LinkedHashMap<>();

        void add(double coef, double excess) {
            if (coef > 0) {
                positive.add(excess);
            } else if (coef < 0) {
                negative.add(excess);
            } else {
                unlisted.add(excess);
            }
        }

        void addMarket(int eraIndex, double market) {
            byEra.computeIfAbsent(eraIndex, k -> new Stat()).add(market);
            if (BULL_ERAS.contains(eraIndex)) {
                bullMarket.add(market);
            } else if (BEAR_ERAS.contains(eraIndex)) {
                bearMarket.add(market);
            } else if (STRUCTURAL_ERAS.contains(eraIndex)) {
                structuralMarket.add(market);
            } else {
                neutralMarket.add(market);
            }
        }
    }

    private static final class Stat {
        private double sum;
        private int count;

        void add(double value) {
            sum += value;
            count++;
        }

        double mean() {
            return count == 0 ? 0.0 : sum / count;
        }
    }
}
