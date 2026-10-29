package com.holdhundredyear.market;

import com.holdhundredyear.event.HaltService;
import com.holdhundredyear.event.NotifyPublisher;
import com.holdhundredyear.game.constants.GameConstants;
import com.holdhundredyear.game.constants.StockDefs;
import com.holdhundredyear.game.constants.StockDefs.StockDef;
import com.holdhundredyear.game.model.enums.ScriptType;
import com.holdhundredyear.game.model.enums.SealState;
import com.holdhundredyear.market.engine.IndexCalculator;
import com.holdhundredyear.market.engine.PriceShock;
import com.holdhundredyear.market.engine.SealMachine;
import com.holdhundredyear.market.entity.UserScriptDay;
import com.holdhundredyear.market.entity.UserStockState;
import com.holdhundredyear.market.mapper.UserStockStateMapper;
import com.holdhundredyear.market.quote.Quote;
import com.holdhundredyear.market.quote.QuoteBoard;
import com.holdhundredyear.world.WorldRandom;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 开盘落地：把一个交易日开盘前该发生的价格变动全部作用到行情板与 {@code user_stock_state}。
 *
 * <p>顺序由 {@code MarketStateService.openDay} 决定，本类只负责执行：
 * 隔夜跳空 → 停牌复牌补跌 → 剧本日强制行为（含熔断补强、停牌潮、钉板）→ 统一重算开盘指数。
 *
 * <p>所有掷点都走 {@link WorldRandom} 的固定盐（"gap"/"resume"/"script"/"rescue"/"circuit"/
 * "halt"+day），所以同种子同结果；方法本身不持状态，可安全在用户世界锁内调用。
 */
@Component
class DayOpenApplier {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 黑7月崩盘（spec §4.4）：钉跌停的科技板块。 */
    private static final Set<String> CRASH_DOWN_SECTORS = Set.of("半导体", "算力", "通信");

    /** 黑7月崩盘：钉涨停的防御板块。 */
    private static final Set<String> CRASH_UP_SECTORS = Set.of("银行", "煤炭");

    private static final Map<Long, String> SECTOR_BY_STOCK_ID = StockDefs.ALL.stream()
            .collect(Collectors.toUnmodifiableMap(StockDef::id, StockDef::sector));

    private final UserStockStateMapper userStockStateMapper;
    private final HaltService haltService;
    private final NotifyPublisher notifyPublisher;
    private final SealMachine sealMachine = new SealMachine();
    private final IndexCalculator indexCalculator = new IndexCalculator();

    DayOpenApplier(UserStockStateMapper userStockStateMapper,
                   HaltService haltService,
                   NotifyPublisher notifyPublisher) {
        this.userStockStateMapper = userStockStateMapper;
        this.haltService = haltService;
        this.notifyPublisher = notifyPublisher;
    }

    /** 隔夜跳空落地：每股按 user_stock_state.gap_pct 经 SealMachine.applyOpenGap 写入行情板，
     *  并把 open/high/low/current 回写 stock_state、gap_pct 清零；停牌股价格冻结、gap 保留。 */
    void applyOvernightGaps(long userId, QuoteBoard board, int newDay, long worldSeed) {
        Random rng = WorldRandom.of(worldSeed, "gap" + newDay);
        List<UserStockState> states = userStockStateMapper.selectList(
                new LambdaQueryWrapper<UserStockState>()
                        .eq(UserStockState::getUserId, userId)
                        .orderByAsc(UserStockState::getStockId));
        for (UserStockState state : states) {
            if (Boolean.TRUE.equals(state.getHalted())) {
                continue;
            }
            Quote quote = board.quote(state.getStockId());
            double gapPct = state.getGapPct() != null ? state.getGapPct() : 0.0;
            sealMachine.applyOpenGap(quote, gapPct, rng);
            state.setOpenPrice(BigDecimal.valueOf(quote.getOpen()));
            state.setHighPrice(BigDecimal.valueOf(quote.getHigh()));
            state.setLowPrice(BigDecimal.valueOf(quote.getLow()));
            state.setCurrentPrice(BigDecimal.valueOf(quote.getCurrent()));
            state.setGapPct(0.0);
            userStockStateMapper.updateById(state);
        }
    }

    /** 停牌复牌补跌（spec §4.4）：halt_until_day 到期的停牌股当日复牌，rng salt "resume"+day，
     *  每股（stockId 升序）先掷路径 double——<0.15 妖股出关（+10% 一字涨停），否则补跌
     *  −(5%+5%·u)——再经 SealMachine.applyOpenGap 落地（妖股路径额外消费封板时长 int）。
     *  halted=false、halt_until_day=null、limit_up_streak=0、陈旧 gap_pct 一并清零
     *  （UpdateWrapper 显式 set null，updateById 会忽略 null 字段）。
     *  未到期或无限期停牌股保持冻结：无跳空、无复牌、价格不动。 */
    void resumeHaltedStocks(long userId, QuoteBoard board, int newDay, long worldSeed) {
        Random rng = WorldRandom.of(worldSeed, "resume" + newDay);
        List<UserStockState> states = userStockStateMapper.selectList(
                new LambdaQueryWrapper<UserStockState>()
                        .eq(UserStockState::getUserId, userId)
                        .orderByAsc(UserStockState::getStockId));
        for (UserStockState state : states) {
            if (!Boolean.TRUE.equals(state.getHalted())
                    || state.getHaltUntilDay() == null || state.getHaltUntilDay() > newDay) {
                continue;
            }
            Quote quote = board.quote(state.getStockId());
            quote.setHalted(false);
            quote.setLimitUpStreak(0);
            double roll = rng.nextDouble();
            double resumeGap = roll < 0.15 ? 0.10 : -(0.05 + 0.05 * rng.nextDouble());
            sealMachine.applyOpenGap(quote, resumeGap, rng);
            userStockStateMapper.update(null, new UpdateWrapper<UserStockState>()
                    .eq("user_id", userId)
                    .eq("stock_id", state.getStockId())
                    .set("halted", false)
                    .set("halt_until_day", null)
                    .set("open_price", BigDecimal.valueOf(quote.getOpen()))
                    .set("high_price", BigDecimal.valueOf(quote.getHigh()))
                    .set("low_price", BigDecimal.valueOf(quote.getLow()))
                    .set("current_price", BigDecimal.valueOf(quote.getCurrent()))
                    .set("limit_up_streak", 0)
                    .set("gap_pct", 0.0));
        }
    }

    /** 剧本日强制行为（spec §4.4）：千股涨停/跌停按 sealRatio 洗牌选股钉板（rng salt
     *  "script"+day，停牌股排除）；救市日全市场 +2%~4% ONCE 冲击入队（salt "rescue"+day）；
     *  制裁闪崩把 params.targetStockId 钉死跌停；黑7月按板块钉板（半导体/算力/通信 跌停、
     *  银行/煤炭 涨停）；妖股连板把 params.stockIds 钉涨停；停牌潮（前置阶段，早于钉板）
     *  冻结那几只票并通知；一字断魂刀把 params.targetStockId 钉死跌停并通知；
     *  熔断/IPO 开盘无行为。强制钉板覆盖跳空落地的价格，
     *  current_price 回写 stock_state 保持库内一致。 */
    void applyScriptDayBehaviors(long userId, QuoteBoard board, List<UserScriptDay> scriptDays,
                                 int newDay, long worldSeed) {
        if (scriptDays.isEmpty()) {
            return;
        }
        // 前置：停牌潮要先落地。它和"千股跌停"排在同一天，若按声明顺序让跌停先钉板，
        // 这批连板妖股会被一起钉成跌停板，"停牌躲股灾、复牌再补跌"那一幕就演不成了。
        for (UserScriptDay scriptDay : scriptDays) {
            if (ScriptType.HALT_SWARM.name().equals(scriptDay.getScriptType())) {
                haltHotSwarm(userId, board, MAPPER.readTree(scriptDay.getParamsJson()), newDay);
            }
        }
        Random shuffleRng = WorldRandom.of(worldSeed, "script" + newDay);
        for (UserScriptDay scriptDay : scriptDays) {
            ScriptType type = ScriptType.valueOf(scriptDay.getScriptType());
            JsonNode params = MAPPER.readTree(scriptDay.getParamsJson());
            switch (type) {
                case LIMIT_UP_ALL -> sealAllDirection(userId, board,
                        params.get("sealRatio").asDouble(), SealState.UP, shuffleRng);
                case LIMIT_DOWN_ALL -> sealAllDirection(userId, board,
                        params.get("sealRatio").asDouble(), SealState.DOWN, shuffleRng);
                case RESCUE -> board.getShocks().enqueue(new PriceShock(0L, true,
                        0.02 + 0.02 * WorldRandom.of(worldSeed, "rescue" + newDay).nextDouble(),
                        1, PriceShock.Decay.ONCE));
                case SANCTION -> {
                    long ts = params.get("targetStockId").asLong();
                    forceSealStock(userId, board, ts, SealState.DOWN);
                    // 制裁闪崩 → 当日在跌停封死并停牌 1~3 天 → 复牌补跌（盐 "halt"+day 单个 int 确定性）
                    int days = 1 + WorldRandom.of(worldSeed, "halt" + newDay).nextInt(3);
                    haltService.haltForDays(userId, board, ts, newDay, days);
                }
                case CRASH_WEEK -> sealCrashSectors(userId, board);
                case CIRCUIT_BREAKER -> applyCircuitBreakerOpen(userId, board, newDay, worldSeed);
                case HOT_STREAK -> {
                    // 连板：名单里的票钉在涨停价（停牌中的由 forceSealStock 自己跳过）
                    for (JsonNode id : params.get("stockIds")) {
                        forceSealStock(userId, board, id.asLong(), SealState.UP);
                    }
                }
                case HALT_SWARM -> {
                    // 已在上面的前置阶段落地（顺序要求，不看声明次序）
                }
                case HUN_DAO -> {
                    long daoStockId = params.get("targetStockId").asLong();
                    forceSealStock(userId, board, daoStockId, SealState.DOWN);
                    notifyPublisher.system(userId, newDay, "一字断魂刀",
                            StockDefs.byId(daoStockId).name() + " 开盘即跌停、全天封死，救市后的第一刀砍在它身上。",
                            daoStockId);
                }
                case IPO -> {
                    // IPO 由打新流程处理（Phase 9.2）。
                }
            }
        }
    }

    /** 熔断日开盘补强（spec §4.4 上午开盘指数即重挫）：除 circuitBreakerDay 标记外，
     *  对每只非停牌且未封板的股票再落地开盘跳空 −(0.06+0.02·u)（rng 盐 "circuit"+day
     *  每股一个 double，覆盖原隔夜跳空落地的价格，clamp 到跌停价）并回写 stock_state。
     *  指数不在此处更新——由 openDay 尾部的 {@link #recalculateOpeningIndex} 统一重算，
     *  避免跳空均值 −7% 恰为熔断阈值的口径被双计。 */
    private void applyCircuitBreakerOpen(long userId, QuoteBoard board, int newDay, long worldSeed) {
        Random rng = WorldRandom.of(worldSeed, "circuit" + newDay);
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted() || quote.getSealed() != SealState.NONE
                    || StockDefs.isEtf(quote.getStockId())) {
                continue;
            }
            double gap = -(0.06 + 0.02 * rng.nextDouble());
            sealMachine.applyOpenGap(quote, gap, rng);
            userStockStateMapper.update(null, new UpdateWrapper<UserStockState>()
                    .eq("user_id", userId)
                    .eq("stock_id", quote.getStockId())
                    .set("open_price", BigDecimal.valueOf(quote.getOpen()))
                    .set("high_price", BigDecimal.valueOf(quote.getHigh()))
                    .set("low_price", BigDecimal.valueOf(quote.getLow()))
                    .set("current_price", BigDecimal.valueOf(quote.getCurrent())));
        }
    }

    /** 统一重算开盘指数：昨收 × (1 + 未停牌股等权平均开盘收益)，开盘收益 =
     *  (开盘价 − prevClose)/prevClose（钉板股用钉板价、停牌股剔除），复用
     *  IndexCalculator。纯计算、不消费随机数，不破坏同 seed 同结果确定性——
     *  隔夜跳空/复牌补跌/剧本钉板/熔断补强等所有开盘期价格变动都在此一次性入指数。 */
    void recalculateOpeningIndex(QuoteBoard board) {
        Map<Long, Double> openReturns = new HashMap<>();
        for (Quote quote : board.getQuotes().values()) {
            if (quote.isHalted()) {
                continue;
            }
            double prevClose = quote.getPrevClose();
            openReturns.put(quote.getStockId(),
                    prevClose > 0 ? (quote.getCurrent() - prevClose) / prevClose : 0.0);
        }
        List<StockDef> active = board.getQuotes().values().stream()
                .filter(q -> !q.isHalted() && !StockDefs.isEtf(q.getStockId()))
                .map(q -> StockDefs.byId(q.getStockId()))
                .toList();
        board.setIndexValue(indexCalculator.nextIndex(board.getPrevIndex(), active, openReturns));
    }

    /**
     * 停牌潮（spec §4.4）：把连板妖股在股灾这天集体冻住——躲过当日跌停，{@code haltDays}
     * 天后由既有"复牌补跌"接管（−5%~−10%，15% 概率"妖股出关"）。停牌时价不动（HaltService
     * 语义）。必须发通知：玩家次日点这几只票会买不到，得知道是停牌而不是坏了。
     */
    private void haltHotSwarm(long userId, QuoteBoard board, JsonNode params, int newDay) {
        List<Long> stockIds = new ArrayList<>();
        for (JsonNode id : params.get("stockIds")) {
            stockIds.add(id.asLong());
        }
        int haltDays = params.get("haltDays").asInt();
        for (Long stockId : stockIds) {
            haltService.haltForDays(userId, board, stockId, newDay, haltDays);
        }
        String names = stockIds.stream().map(id -> StockDefs.byId(id).name()).collect(Collectors.joining("、"));
        notifyPublisher.alert(userId, newDay, "停牌潮：" + stockIds.size() + " 只连板股集体停牌",
                names + " 今日起停牌 " + haltDays + " 天，躲过了今天的千股跌停——复牌那天要还的，一分都不会少。", null);
    }

    /** 千股涨停/跌停：非停牌股洗牌后取前 round(24×sealRatio) 只钉板；ETF 不钉板（它跟指数走）。 */
    private void sealAllDirection(long userId, QuoteBoard board, double sealRatio,
                                  SealState direction, Random rng) {
        List<Long> candidates = new ArrayList<>();
        for (Quote quote : board.getQuotes().values()) {
            if (!quote.isHalted() && !StockDefs.isEtf(quote.getStockId())) {
                candidates.add(quote.getStockId());
            }
        }
        Collections.shuffle(candidates, rng);
        // 配额按"股票全集（含停牌）"算：ETF 不是股票、不参与千股涨跌停，也不能把分母撑大
        long stockCount = board.getQuotes().values().stream()
                .filter(q -> !StockDefs.isEtf(q.getStockId())).count();
        int target = (int) Math.round(stockCount * sealRatio);
        int sealedCount = 0;
        for (Long stockId : candidates) {
            if (sealedCount >= target) {
                break;
            }
            forceSealStock(userId, board, stockId, direction);
            sealedCount++;
        }
    }

    /** 黑7月崩盘：半导体/算力/通信全部钉跌停，银行/煤炭全部钉涨停（停牌股与 ETF 除外）。 */
    private void sealCrashSectors(long userId, QuoteBoard board) {
        for (Quote quote : board.getQuotes().values()) {
            // ETF 不在板块映射里（get 返回 null，而 Set.of.contains(null) 会 NPE），先跳过
            if (StockDefs.isEtf(quote.getStockId())) {
                continue;
            }
            String sector = SECTOR_BY_STOCK_ID.get(quote.getStockId());
            if (CRASH_DOWN_SECTORS.contains(sector)) {
                forceSealStock(userId, board, quote.getStockId(), SealState.DOWN);
            } else if (CRASH_UP_SECTORS.contains(sector)) {
                forceSealStock(userId, board, quote.getStockId(), SealState.UP);
            }
        }
    }

    /** 强制钉板：sealed=direction、current=对应涨跌停价、sealTicksLeft=TOTAL_TICKS（封至收盘），
     *  并回写 stock_state.current_price；停牌股冻结跳过。 */
    private void forceSealStock(long userId, QuoteBoard board, long stockId, SealState direction) {
        Quote quote = board.quote(stockId);
        if (quote.isHalted()) {
            return;
        }
        quote.setSealed(direction);
        quote.setCurrent(direction == SealState.UP ? quote.limitUpPrice() : quote.limitDownPrice());
        quote.setSealTicksLeft(GameConstants.TOTAL_TICKS);
        userStockStateMapper.update(null, new UpdateWrapper<UserStockState>()
                .eq("user_id", userId)
                .eq("stock_id", stockId)
                .set("current_price", BigDecimal.valueOf(quote.getCurrent())));
    }
}
